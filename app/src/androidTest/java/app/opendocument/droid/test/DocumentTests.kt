package app.opendocument.droid.test

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.annotation.StringRes
import androidx.core.content.FileProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.IdlingRegistry
import androidx.test.espresso.IdlingResource
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.ViewInteraction
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import app.opendocument.core.Html
import app.opendocument.core.HtmlConfig
import app.opendocument.droid.R
import app.opendocument.droid.document.CoreLoader
import app.opendocument.droid.files.UploadOnCloseProvider
import app.opendocument.droid.library.Checkpoint
import app.opendocument.droid.library.CheckpointStore
import app.opendocument.droid.library.Checkpoints
import app.opendocument.droid.library.OpenDocument
import app.opendocument.droid.library.OpenDocuments
import app.opendocument.droid.ui.OpenFileIdling
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.MainActivity
import app.opendocument.droid.ui.document.Autosave
import app.opendocument.droid.ui.document.EditActionModeCallback
import app.opendocument.droid.ui.widget.DocumentAction
import app.opendocument.droid.ui.widget.PageView
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.hamcrest.Matcher
import org.hamcrest.Matchers.anyOf
import org.hamcrest.Matchers.not
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule

/** What the tests of documents on screen share: the activity, the files and how to wait. */
abstract class DocumentTests {

    private var idlingResource: IdlingResource? = null

    // Launch activity manually to ensure complete restart between tests
    @get:Rule
    val mainActivityActivityTestRule = ActivityTestRule(MainActivity::class.java, false, false)

    @Before
    fun setUp() {
        Autosave.quietMs = 500
        Autosave.longestMs = 3_000
        forgetCheckpoints()

        val mainActivity = mainActivityActivityTestRule.launchActivity(null)

        val idlingResource = OpenFileIdling.idlingResource
        this.idlingResource = idlingResource
        IdlingRegistry.getInstance().register(idlingResource)

        // Close system dialogs which may cover our Activity.
        // Happens frequently on slow emulators.
        mainActivity.sendBroadcast(Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS))

        // before the wait below, which can fail: tearDown releases unconditionally, and
        // releasing what was never initialised would throw over that failure and skip the
        // rest of the cleanup
        Intents.init()

        // a recent colour is a second swatch of its colour
        InstrumentationRegistry.getInstrumentation()
            .targetContext
            .getSharedPreferences("editing_colors", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()

        // espresso picks its root by window focus and fails where it finds none, so wait for
        // focus here rather than in the first onView of a test
        Assert.assertTrue(
            "the activity never took window focus",
            waitForWindowFocus(mainActivity, WINDOW_FOCUS_TIMEOUT_MS),
        )
    }

    /** A test that ends with edits left leaves a question about them for the next start. */
    private fun forgetCheckpoints() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        // an activity hands in its last edits as it stops
        waitFor(EDIT_MODE_TIMEOUT_MS) {
            val left = AtomicReference(false)
            instrumentation.runOnMainSync {
                val monitor = ActivityLifecycleMonitorRegistry.getInstance()
                left.set(
                    (Stage.entries - Stage.DESTROYED).none { stage ->
                        monitor.getActivitiesInStage(stage).any { it is MainActivity }
                    }
                )
            }
            left.get()
        }
        val settled = CountDownLatch(1)
        instrumentation.runOnMainSync { Checkpoints.settle { settled.countDown() } }
        settled.await(EDIT_MODE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        checkpoints().clear()
        instrumentation.runOnMainSync {
            OpenDocuments.clear(instrumentation.targetContext)
        }
    }

    @After
    fun tearDown() {
        Autosave.quietMs = 5_000
        Autosave.longestMs = 30_000
        Intents.release()

        idlingResource?.let { IdlingRegistry.getInstance().unregister(it) }

        // a test that recreated the activity left one behind that the rule does not know
        // about, and it would still be around when the next test launches its own
        val resumed = resumedMainActivity()
        if (resumed != null && resumed !== mainActivityActivityTestRule.activity) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { resumed.finish() }
        }

        if (mainActivityActivityTestRule.activity != null) {
            mainActivityActivityTestRule.finishActivity()
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        }

        // the question would cover the first screen of the next test class
        forgetCheckpoints()
    }

    protected fun page(): PageView =
        requireNotNull(
            waitForDocumentFragment(mainActivityActivityTestRule.activity, 10000)?.pageView
        )

    /** Opens the formula sheet for editing and types 7 into A1; answers what A1 and A3 show. */
    protected fun typeSevenIntoA1(
        document: Uri = uriOf(requireTestFile("test-formula.ods")),
        grants: Int = Intent.FLAG_GRANT_READ_URI_PERMISSION,
    ): String {
        respondToOpenDocumentWith(document, grants)
        openDocumentThroughPicker()
        waitForDocumentActions()
        onView(withContentDescription(R.string.menu_edit)).perform(tapWithoutTouch())

        val page = page()
        Assert.assertTrue(
            "the sheet should turn editable",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(page, "document.readyState === 'complete' && odr.editing.isEnabled()")
            },
        )

        evaluateJavascript(
            page,
            "odr.sheet.cellAt(0, 0)" +
                ".dispatchEvent(new MouseEvent('dblclick', {bubbles: true}))",
        )
        Assert.assertTrue(
            "the cell should open its editor",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(page, "document.querySelector('.odr-sheet-editor') !== null")
            },
        )
        evaluateJavascript(
            page,
            "(function(){var e=document.querySelector('.odr-sheet-editor');e.value='7';" +
                "e.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));})()",
        )

        SystemClock.sleep(500)
        return evaluateJavascript(
                page,
                "[odr.sheet.cellAt(0, 0).textContent, odr.sheet.cellAt(0, 2).textContent].join('|')",
            )
            .orEmpty()
    }

    protected fun onMain(action: () -> Unit) =
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action)

    protected fun shows(pageView: PageView?, text: String): Boolean =
        pageView != null && pageAnswers(pageView, "document.body.textContent.includes('$text')")

    protected fun settleCheckpoints() {
        val settled = CountDownLatch(1)
        onMain { Checkpoints.settle { settled.countDown() } }
        Assert.assertTrue(settled.await(EDIT_MODE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
    }

    /** A copy of [name] for a test that writes to it. */
    protected fun copyOf(name: String, copy: String): File =
        requireTestFile(name)
            .copyTo(
                File(requireTestFile(name).parentFile, copy),
                overwrite = true,
            )

    protected fun openDocuments(): List<OpenDocument> {
        val documents = AtomicReference<List<OpenDocument>>(emptyList())
        onMain {
            documents.set(
                OpenDocuments.all(InstrumentationRegistry.getInstrumentation().targetContext)
            )
        }

        return documents.get()
    }

    protected fun documentFragment() = fragmentWithTag("document_fragment")

    protected fun fragmentWithTag(tag: String): DocumentFragment? =
        resumedMainActivity()?.supportFragmentManager?.findFragmentByTag(tag) as DocumentFragment?

    /** Opens [name] while another document is on screen. */
    protected fun openNext(name: String) {
        // what was just typed reaches the page with its next frame, and a reader is no faster
        documentFragment()?.let { shown ->
            if (shown.isEditing()) waitFor(1000) { shown.hasUnsavedEdits() }
        }
        onMain { mainActivityActivityTestRule.activity.loadUri(uriOf(requireTestFile(name))) }
        Assert.assertTrue(
            "$name should open",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                documentFragment()?.lastDocument?.file?.filename == name
            },
        )
    }

    protected fun checkpoints() =
        CheckpointStore.of(InstrumentationRegistry.getInstrumentation().targetContext)

    protected fun awaitCheckpoint(timeoutMs: Long = EDIT_MODE_TIMEOUT_MS): Checkpoint {
        Assert.assertTrue(
            "the edits should be kept by themselves",
            waitFor(timeoutMs) { checkpoints().list().isNotEmpty() },
        )

        return checkpoints().list().first()
    }

    protected fun placeCaret(pageView: PageView) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        fun takesText(): Boolean {
            val connection = AtomicReference<InputConnection?>()
            instrumentation.runOnMainSync {
                connection.set(pageView.onCreateInputConnection(EditorInfo()))
            }

            return connection.get() != null
        }

        // the renderer tells of its caret a while after it has one, and not without the focus
        repeat(10) {
            instrumentation.runOnMainSync { pageView.requestFocus() }
            pageAnswers(pageView, CARET_IN_FIRST_RUN)
            if (waitFor(TAP_TIMEOUT_MS) { takesText() }) return
        }
        Assert.fail("the page should take the caret")
    }

    /** Leaves without an answer about the edits, as a killed app does. */
    protected fun startAgain() {
        val rule = mainActivityActivityTestRule
        rule.finishActivity()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        rule.launchActivity(null)
    }

    protected fun awaitDocumentWith(text: String): DocumentFragment {
        // the dialog can be answered while a slow device is still bringing its activity up
        waitFor(EDIT_MODE_TIMEOUT_MS) { resumedMainActivity() != null }
        val activity = requireNotNull(resumedMainActivity())
        val fragment = requireNotNull(waitForDocumentFragment(activity, 10000))
        Assert.assertTrue(
            "the document should show $text",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                fragment.pageView?.let {
                    evaluateJavascript(it, "document.body.innerText")?.contains(text)
                } == true
            },
        )

        return fragment
    }

    /** What [file] shows, opened with [password] where it has one. */
    protected fun contentOf(file: File, password: String? = null): String =
        CoreLoader.openDecrypted(file.path, password, file.name).use { opened ->
            val config = HtmlConfig()
            config.embedImages = true
            config.embedShippedResources = false
            Html.translate(opened, config).use { service ->
                service.write(service.listViews().first().path()).toString(Charsets.UTF_8)
            }
        }

    /** Opens a test file through the picker and starts editing it. */
    protected fun openForEditing(name: String) = openForEditing(requireTestFile(name))

    protected fun openForEditing(file: File): Pair<DocumentFragment, PageView> {
        val name = file.name
        respondToOpenDocumentWith(file)
        openDocumentThroughPicker()
        waitForDocumentActions()
        onView(withContentDescription(R.string.menu_edit)).perform(tapWithoutTouch())

        val activity = mainActivityActivityTestRule.activity
        val documentFragment = requireNotNull(waitForDocumentFragment(activity, 10000))
        val pageView = requireNotNull(documentFragment.pageView)
        Assert.assertTrue(
            "$name should turn editable",
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, EDITABLE_AND_LOADED) },
        )
        Assert.assertTrue("the strip should come up", awaitEditingTools())

        return documentFragment to pageView
    }

    protected fun openPdfForMarking(): DocumentFragment {
        val activity = mainActivityActivityTestRule.activity
        val documentFragment = loadDocument(activity, requireTestFile("dummy.pdf"))
        waitForDocumentActions()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            activity.onDocumentAction(DocumentAction.EDIT)
        }
        Assert.assertTrue("the strip should come up", awaitEditingTools())
        val pageView = requireNotNull(documentFragment.pageView)
        Assert.assertTrue(
            "the pdf should take marks",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "document.readyState === 'complete' && !!odr.annotation")
            },
        )

        return documentFragment
    }

    /** Types [text] as a keyboard does: a word still open, which the page cannot cancel. */
    protected fun composeText(pageView: PageView, text: String) {
        var connection: InputConnection? = null
        Assert.assertTrue(
            "the page should take a keyboard",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    connection = pageView.onCreateInputConnection(EditorInfo())
                }
                connection != null
            },
        )
        val keyboard = requireNotNull(connection)
        // typing is not in order with the scripts the app runs: asked at once, a page may have none
        Assert.assertTrue(
            "the page should take $text",
            onKeyboardThread(keyboard) {
                for (end in 1..text.length) {
                    keyboard.setComposingText(text.substring(0, end), 1)
                }
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    keyboard.getTextBeforeCursor(text.length, 0)?.toString() == text
                }
            },
        )
    }

    /** The only thread on which a page tells a keyboard about its text. */
    private fun <T> onKeyboardThread(keyboard: InputConnection, action: () -> T): T {
        val task = FutureTask(action)
        requireNotNull(keyboard.handler) { "the page has no keyboard thread" }.post(task)
        return task.get(2 * EDIT_MODE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    }

    protected val uploadOnClose =
        InstrumentationRegistry.getInstrumentation().context.packageName + ".uploadonclose"

    protected val uploadOnCloseControl = Uri.parse("content://$uploadOnClose.control")

    /** The formula sheet at [path] in [UploadOnCloseProvider], granted as a picker would. */
    protected fun grantedFormulaSheet(path: String): Uri {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val document = Uri.parse("content://$uploadOnClose/$path")
        val control = uploadOnCloseControl
        instrumentation.targetContext.contentResolver.call(
            control,
            UploadOnCloseProvider.METHOD_PUT,
            document.lastPathSegment,
            Bundle().apply {
                putByteArray(
                    UploadOnCloseProvider.EXTRA_BYTES,
                    requireTestFile("test-formula.ods").readBytes(),
                )
            },
        )

        instrumentation.targetContext.contentResolver.call(
            control,
            UploadOnCloseProvider.METHOD_GRANT,
            document.toString(),
            Bundle().apply {
                putString(
                    UploadOnCloseProvider.EXTRA_PACKAGE,
                    instrumentation.targetContext.packageName,
                )
            },
        )

        return document
    }

    protected fun respondToOpenDocumentWith(testFile: File) {
        respondToOpenDocumentWith(uriOf(testFile), Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    protected fun respondToOpenDocumentWith(document: Uri, grants: Int) {
        Intents.intending(hasAction(Intent.ACTION_OPEN_DOCUMENT))
            .respondWith(
                Instrumentation.ActivityResult(
                    Activity.RESULT_OK,
                    Intent().setData(document).addFlags(grants),
                )
            )
    }

    // the landing screen is the only thing offering to open a document now that the toolbar
    // action is gone. the fab is the entry point that is there whatever the list holds - the
    // empty state has one of its own, but only while it is up, so matching either would be
    // ambiguous rather than tolerant.
    //
    // closeSoftKeyboard first, and it is not decoration: the fab sits in the lower half of the
    // screen, where a keyboard left over from an earlier test covers it. the ime window is
    // above ours, so the tap lands on it, espresso reports the click as performed, and nothing
    // happens - see the note on waitForDocumentActions.
    protected fun openDocumentThroughPicker() {
        onView(withId(R.id.landing_open_fab)).perform(closeSoftKeyboard(), click())
    }

    // the buttons of the open document are up once it has loaded, so this blocks on the idling
    // resource and then says whether anything came of the load. only the button that unfolds the
    // rest is checked: what is inside it differs per format, a pdf cannot be edited.
    //
    // a click that never reached the app fails here rather than where it happened: nothing was
    // ever queued, so the idling resource stays idle, this does not wait, and the landing screen
    // is still what is on screen.
    protected fun waitForDocumentActions() {
        onView(withId(R.id.document_actions_more)).check(matches(isDisplayed()))
    }

    protected fun recreate(activity: MainActivity): MainActivity? {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { activity.recreate() }

        val startMs = SystemClock.elapsedRealtime()
        do {
            val current = resumedMainActivity()
            if (current != null && current !== activity) {
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                return current
            }
            SystemClock.sleep(100)
        } while (SystemClock.elapsedRealtime() - startMs < 10000)

        return null
    }

    protected fun resumedMainActivity(): MainActivity? {
        val current = AtomicReference<MainActivity>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            for (candidate in
                ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)) {
                if (candidate is MainActivity) {
                    current.set(candidate)
                }
            }
        }
        return current.get()
    }

    protected fun loadDocument(activity: MainActivity, testFile: File): DocumentFragment {
        val testFileUri = uriOf(testFile)
        InstrumentationRegistry.getInstrumentation().runOnMainSync { activity.loadUri(testFileUri) }

        val fragment = waitForDocumentFragment(activity, 10000)
        Assert.assertNotNull(fragment)
        Assert.assertTrue(
            "Timed out waiting for document to load",
            waitForLastResult(fragment!!, 10000),
        )
        return fragment
    }

    /**
     * Opens [testFile] as one the recent list keeps, which a provider uri of our own is not, and
     * answers the page view it is shown in.
     */
    protected fun loadRemembered(fragment: DocumentFragment, testFile: File): PageView {
        val uri = uriOf(testFile)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            fragment.loadUri(uri, persistentUri = true)
        }

        Assert.assertTrue(
            "Timed out waiting for ${testFile.name} to load",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                fragment.lastDocument?.request?.uri == uri
            },
        )
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()

        return checkNotNull(fragment.pageView) { "no page view" }
    }

    protected fun waitFor(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val startMs = SystemClock.elapsedRealtime()
        do {
            if (condition()) {
                return true
            }
            SystemClock.sleep(100)
        } while (SystemClock.elapsedRealtime() - startMs < timeoutMs)
        return false
    }

    protected fun waitForWindowFocus(activity: Activity, timeoutMs: Long): Boolean =
        waitFor(timeoutMs) {
            val focused = AtomicReference(false)
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                focused.set(activity.window.decorView.hasWindowFocus())
            }
            focused.get()
        }

    /**
     * Espresso matches once, and the broken-file dialog goes up after the idling resource is idle,
     * so it has to be polled for. A timeout falls through to the caller's assertion, which reports
     * better than a deadline.
     */
    protected fun awaitViewWithText(textId: Int, timeoutMs: Long = DIALOG_TIMEOUT_MS) {
        waitFor(timeoutMs) {
            try {
                onView(withText(textId)).check(matches(isDisplayed()))
                true
            } catch (e: RuntimeException) {
                // no matching view yet, or no root focused yet - both mean "not up"
                false
            } catch (e: AssertionError) {
                false
            }
        }
    }

    protected fun assertSaysThatTheOriginalChanged(name: String) {
        val said =
            InstrumentationRegistry.getInstrumentation()
                .targetContext
                .getString(R.string.checkpoint_original_changed, name)
        Assert.assertTrue(
            "the notice should name the file",
            waitFor(DIALOG_TIMEOUT_MS) {
                holds { onView(withText(said)).check(matches(isDisplayed())) }
            },
        )
    }

    /** Waits for the text, and fails where it does not come up. */
    protected fun assertShows(textId: Int) {
        awaitViewWithText(textId)
        onView(withText(textId)).check(matches(isDisplayed()))
    }

    protected fun waitForDocumentFragment(
        activity: MainActivity,
        timeoutMs: Long,
    ): DocumentFragment? {
        val startMs = SystemClock.elapsedRealtime()
        do {
            val fragment =
                activity.supportFragmentManager.findFragmentByTag("document_fragment")
                    as DocumentFragment?
            if (fragment != null) {
                return fragment
            }
            SystemClock.sleep(100)
        } while (SystemClock.elapsedRealtime() - startMs < timeoutMs)
        return null
    }

    protected fun waitForLastResult(fragment: DocumentFragment, timeoutMs: Long): Boolean {
        val startMs = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - startMs < timeoutMs) {
            if (fragment.hasLastResult()) {
                return true
            }
            SystemClock.sleep(100)
        }
        return false
    }

    /** An edit tool by its name, spoken alone or, with the free app's dot, as "Bold, Pro". */
    protected fun withTool(@StringRes label: Int): Matcher<View> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = context.getString(label)
        return anyOf(
            withContentDescription(name),
            withContentDescription(context.getString(R.string.tool_pro_label, name)),
        )
    }

    /** Whether the strip of editing tools reaches the screen, which a slow device delays. */
    protected fun awaitEditingTools(): Boolean =
        waitFor(EDIT_MODE_TIMEOUT_MS) {
            // the activity is looked up first: resumedMainActivity syncs with the main thread
            // itself, and nesting that inside another sync throws
            val activity = resumedMainActivity()
            val shown = AtomicReference(false)
            if (activity != null) {
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    shown.set(
                        activity.findViewById<View>(R.id.editing_tools)?.visibility == View.VISIBLE
                    )
                }
            }
            shown.get()
        }

    /**
     * A real tap, repeated only while [done] stays false. A slow emulator stretches a tap into a
     * long press, and Espresso's own verdict on that can disagree with the view's: retrying on it
     * tapped twice where the view had already taken the first.
     */
    protected fun ViewInteraction.tapUntil(done: () -> Boolean) {
        repeat(3) {
            perform(click())
            if (waitFor(TAP_TIMEOUT_MS, done)) return
        }
        Assert.fail("three taps did not take")
    }

    /** Whether an Espresso check passes now, for polling one. */
    protected fun holds(check: () -> Unit): Boolean =
        try {
            check()
            true
        } catch (e: RuntimeException) {
            false
        } catch (e: AssertionError) {
            false
        }

    /**
     * Runs a button's tap without a touch. A slow emulator stretches a touch into a long press,
     * which raises a tooltip, opens a colour tool's palette, or arms nothing.
     */
    protected fun tapWithoutTouch(): ViewAction =
        object : ViewAction {
            override fun getConstraints(): Matcher<View> = isEnabled()

            override fun getDescription() = "run the tap of the tool"

            override fun perform(uiController: UiController, view: View) {
                // a text in a tile leaves the tap to the tile
                val target =
                    generateSequence(view) { it.parent as? View }
                        .firstOrNull { it.hasOnClickListeners() }
                (target ?: view).performClick()
                uiController.loopMainThreadUntilIdle()
            }
        }

    protected fun enterEditMode(activity: MainActivity, documentFragment: DocumentFragment) {
        val started = AtomicReference(false)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            started.set(
                activity.startSupportActionMode(
                    EditActionModeCallback(activity, documentFragment)
                ) != null
            )
        }
        Assert.assertTrue("Failed to enter edit mode", started.get())
    }

    /**
     * Fails with what the page and the file on disk actually contained, since the interesting half
     * of an edit mode failure is which end of the round trip went missing.
     */
    protected fun assertBecomesEditable(
        label: String,
        pageView: PageView,
        fragment: DocumentFragment,
    ) {
        if (waitForEditableState(pageView, true, EDIT_MODE_TIMEOUT_MS)) {
            return
        }

        Assert.fail(
            "$label should become editable after entering edit mode." +
                " dom=${describeDom(pageView)} document=${describeLoadedDocument(fragment)}"
        )
    }

    /** Numbered paragraphs over many pages, so that every layout can scroll to the middle one. */
    protected fun longDocument(): File {
        val file = File(requireTestFile("test.odt").parentFile, "long.fodt")
        val paragraphs = (1..400).joinToString("") { "<text:p>Paragraph $it of the text</text:p>" }
        file.writeText(
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                "<office:document office:version=\"1.3\"" +
                " office:mimetype=\"application/vnd.oasis.opendocument.text\"" +
                " xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\"" +
                " xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\">" +
                "<office:body><office:text>$paragraphs</office:text></office:body>" +
                "</office:document>"
        )
        // so that it is deleted with the others
        testFiles[file.name] = file

        return file
    }

    protected fun describeDom(pageView: PageView): String =
        evaluateJavascript(
            pageView,
            "(function(){var b = document.body;var html = b ? b.innerHTML : '';" +
                "return 'url=' + document.location.href + ' ready=' + document.readyState +" +
                " ' bodyLength=' + html.length + ' bodyEditable=' + !!(b && b.isContentEditable) +" +
                " ' editableNodes=' + document.querySelectorAll('[contenteditable]').length +" +
                " ' odr=' + (typeof odr);})()",
        ) ?: "webview did not answer in ${JS_ANSWER_TIMEOUT_MS}ms"

    /**
     * What the loader published, fetched over http the way the webview fetches it: a document the
     * test process cannot fetch either was never served, and one it can fetch was the webview's to
     * lose.
     */
    protected fun describeLoadedDocument(fragment: DocumentFragment): String {
        val document = fragment.lastDocument ?: return "no result"
        val url = document.partUris.firstOrNull() ?: return "no part uri"

        return try {
            val connection = URL(url.toString()).openConnection() as HttpURLConnection
            connection.connectTimeout = 5000
            connection.readTimeout = 5000

            try {
                val html = connection.inputStream.bufferedReader().use { it.readText() }
                "$url http=${connection.responseCode} length=${html.length}" +
                    " contenteditable=${html.contains("contenteditable")}" +
                    " editable=${document.request.editable}"
            } finally {
                connection.disconnect()
            }
        } catch (e: IOException) {
            "$url unreachable: $e"
        }
    }

    protected fun waitForEditableState(
        pageView: PageView,
        expected: Boolean,
        timeoutMs: Long,
    ): Boolean {
        val startMs = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - startMs < timeoutMs) {
            if (expected == isEditableDom(pageView)) {
                return true
            }
            SystemClock.sleep(250)
        }
        return false
    }

    protected fun isEditableDom(pageView: PageView): Boolean {
        val result =
            evaluateJavascript(
                pageView,
                "(function(){var bodyEditable = document.body &&" +
                    " document.body.isContentEditable;var editableNode =" +
                    " document.querySelector('[contenteditable=\"true\"]," +
                    " [contenteditable=\"plaintext-only\"]');return !!(bodyEditable ||" +
                    " editableNode);})()",
            ) ?: return false

        return "true".equals(result.replace("\"", ""), ignoreCase = true)
    }

    /**
     * Null when the webview did not answer in time, which is not itself a failure: the caller's
     * poll owns the deadline and asks again.
     */
    protected fun evaluateJavascript(pageView: PageView, script: String): String? {
        val result = AtomicReference<String>()
        val latch = CountDownLatch(1)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            pageView.evaluateJavascript(script) { value ->
                result.set(value)
                latch.countDown()
            }
        }
        if (!latch.await(JS_ANSWER_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            return null
        }
        return result.get()
    }

    /** Whether [expression] is true in the page; false too where the page did not answer. */
    protected fun pageAnswers(pageView: PageView, expression: String): Boolean =
        evaluateJavascript(pageView, "!!(window.odr && $expression)")?.replace("\"", "") == "true"

    protected fun requireTestFile(name: String): File =
        checkNotNull(testFiles[name]) { "test file was not extracted: $name" }

    protected fun uriOf(file: File): Uri {
        val appCtx = InstrumentationRegistry.getInstrumentation().targetContext

        return FileProvider.getUriForFile(appCtx, appCtx.packageName + ".provider", file)
    }

    companion object {
        // a cold CI emulator needs more than the 10s this used to wait. more than 30s does not
        // help: what still failed at 60s was the core server failing to bind its port
        const val EDIT_MODE_TIMEOUT_MS = 30000L

        /**
         * Editing turns on before the page has run all its scripts. A tool tapped in between was
         * refused as "not supported": api 30 logged the page's last script after the tap.
         */
        const val EDITABLE_AND_LOADED =
            "document.readyState === 'complete' && odr.editing.isEnabled()"

        /** Puts the caret into the first run of text. */
        const val CARET_IN_FIRST_RUN =
            "(function () {" +
                "var run = Array.prototype.find.call(document.querySelectorAll('x-s')," +
                "  function (e) { return e.textContent.trim(); });" +
                // a caret from before the page had the focus takes no text, and setting it on
                // the same place again changes nothing
                "getSelection().removeAllRanges();" +
                "getSelection().collapse(run.firstChild, 1);" +
                "return true;" +
                "})()"

        // one round trip to the webview, not the state the test waits for: the poll owns that
        const val JS_ANSWER_TIMEOUT_MS = 10000L

        const val WINDOW_FOCUS_TIMEOUT_MS = 10000L

        // how long a scroll has to hold before the test counts it as the reading position
        const val SCROLL_SETTLE_MS = 500L

        const val DIALOG_TIMEOUT_MS = 10000L

        /** How long a tap's result may take to show before the tap counts as lost. */
        const val TAP_TIMEOUT_MS = 5000L

        val testFiles = mutableMapOf<String, File>()

        // @JvmStatic because junit requires @BeforeClass / @AfterClass to be static
        @JvmStatic
        @BeforeClass
        fun extractTestFiles() {
            val instrumentation = InstrumentationRegistry.getInstrumentation()

            val testDocumentsDir = File(instrumentation.targetContext.cacheDir, "test-documents")

            testDocumentsDir.mkdirs()
            Assert.assertTrue(testDocumentsDir.exists())

            val testAssetManager = instrumentation.context.assets

            for (filename in
                arrayOf(
                    "test.odt",
                    "dummy.pdf",
                    "password-test.odt",
                    "style-various-1.docx",
                    "style-various-1.pptx",
                    "corrupt.odt",
                    "encrypted.doc",
                    "spreadsheet-test.ods",
                    "test-formula.ods",
                )) {
                val targetFile = File(testDocumentsDir, filename)
                copy(testAssetManager.open(filename), targetFile)
                testFiles[filename] = targetFile
            }
        }

        @JvmStatic
        @AfterClass
        fun cleanupTestFiles() {
            for (file in testFiles.values) {
                file.delete()
            }
        }

        private fun copy(source: InputStream, target: File) {
            source.use { input -> FileOutputStream(target).use { output -> input.copyTo(output) } }
        }
    }
}
