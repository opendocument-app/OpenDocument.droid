// ActivityTestRule instead of ActivityScenario, because ActivityScenario does not actually work.
// Issue ID may or may not be added later.
@file:Suppress("DEPRECATION")

package app.opendocument.droid.test

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.widget.ListView
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.content.FileProvider
import androidx.core.view.children
import androidx.recyclerview.widget.RecyclerView
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.IdlingRegistry
import androidx.test.espresso.IdlingResource
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.ViewInteraction
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.action.ViewActions.typeText
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.VerificationModes.times
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.RootMatchers.isPlatformPopup
import androidx.test.espresso.matcher.ViewMatchers
import androidx.test.espresso.matcher.ViewMatchers.hasDescendant
import androidx.test.espresso.matcher.ViewMatchers.hasSibling
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.isDescendantOfA
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.espresso.matcher.ViewMatchers.isNotSelected
import androidx.test.espresso.matcher.ViewMatchers.isSelected
import androidx.test.espresso.matcher.ViewMatchers.withClassName
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withEffectiveVisibility
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withParent
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import app.opendocument.core.Html
import app.opendocument.core.HtmlConfig
import app.opendocument.core.Odr
import app.opendocument.droid.R
import app.opendocument.droid.background.Checkpoint
import app.opendocument.droid.background.CheckpointStore
import app.opendocument.droid.background.Checkpoints
import app.opendocument.droid.background.CoreLoader
import app.opendocument.droid.background.IdentifiedFile
import app.opendocument.droid.background.InsertedPicture
import app.opendocument.droid.background.OpenDocument
import app.opendocument.droid.background.OpenDocuments
import app.opendocument.droid.background.PageByPageSetting
import app.opendocument.droid.background.PaginationSetting
import app.opendocument.droid.background.ReadingPosition
import app.opendocument.droid.background.RecentDocumentsUtil
import app.opendocument.droid.background.ReviewInvitation
import app.opendocument.droid.background.UploadOnCloseProvider
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.ui.Autosave
import app.opendocument.droid.ui.EditActionModeCallback
import app.opendocument.droid.ui.OpenFileIdling
import app.opendocument.droid.ui.SnackbarHelper
import app.opendocument.droid.ui.TtsActionModeCallback
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.MainActivity
import app.opendocument.droid.ui.widget.DocumentActions
import app.opendocument.droid.ui.widget.EditingTools
import app.opendocument.droid.ui.widget.PageView
import com.google.android.material.tabs.TabLayout
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.hamcrest.Matcher
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.anyOf
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.not
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert
import org.junit.Assume
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@LargeTest
@RunWith(AndroidJUnit4::class)
class MainActivityTests {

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

    @Test
    fun searchNavigationStaysAccessibleAcrossRotation() {
        val activity = mainActivityActivityTestRule.activity
        val originalOrientation = activity.requestedOrientation
        val instrumentation = InstrumentationRegistry.getInstrumentation()

        fun rotateTo(requested: Int, expected: Int) {
            instrumentation.runOnMainSync { activity.requestedOrientation = requested }
            Assert.assertTrue(
                "activity did not rotate",
                waitFor(10000) { activity.resources.configuration.orientation == expected },
            )
            instrumentation.waitForIdleSync()
        }

        fun showsMatch(expected: String) = holds {
            onView(withId(R.id.search_count)).check(matches(withText(expected)))
        }

        fun awaitMatchCount(expected: String) {
            Assert.assertTrue(
                "search did not select match $expected",
                waitFor(10000) { showsMatch(expected) },
            )
        }

        try {
            rotateTo(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, Configuration.ORIENTATION_PORTRAIT)
            respondToOpenDocumentWith(requireTestFile("test.odt"))
            openDocumentThroughPicker()
            waitForDocumentActions()
            onView(withContentDescription(R.string.menu_edit)).check(matches(isDisplayed()))
            onView(withContentDescription(R.string.menu_search)).tapUntil {
                holds { onView(withId(R.id.search_field)).check(matches(isDisplayed())) }
            }
            onView(withId(R.id.search_field)).perform(typeText("simple"), closeSoftKeyboard())

            // The fixture has seven occurrences. Actual taps must reach both controls while
            // floating edit/actions stay hidden, including after rotating an active search.
            fun checkNavigation() {
                onView(withId(R.id.document_actions)).check(matches(not(isDisplayed())))
                awaitMatchCount("1 of 7")
                onView(withId(R.id.search_next)).check(matches(isDisplayed())).tapUntil {
                    showsMatch("2 of 7")
                }
                onView(withId(R.id.search_previous)).check(matches(isDisplayed())).tapUntil {
                    showsMatch("1 of 7")
                }
            }

            checkNavigation()
            rotateTo(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, Configuration.ORIENTATION_LANDSCAPE)
            checkNavigation()
            rotateTo(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, Configuration.ORIENTATION_PORTRAIT)
            checkNavigation()

            onView(withId(R.id.search_close)).tapUntil {
                holds { onView(withId(R.id.search_bar)).check(matches(not(isDisplayed()))) }
            }
            onView(withContentDescription(R.string.menu_edit)).check(matches(isDisplayed()))
            waitForDocumentActions()
        } finally {
            instrumentation.runOnMainSync { activity.requestedOrientation = originalOrientation }
        }
    }

    /** The bar says when nothing matches, and Back ends the search as its × does. */
    @Test
    fun searchSaysNoMatchAndBackEndsIt() {
        respondToOpenDocumentWith(requireTestFile("test.odt"))
        openDocumentThroughPicker()
        waitForDocumentActions()

        onView(withContentDescription(R.string.menu_search)).tapUntil {
            holds { onView(withId(R.id.search_field)).check(matches(isDisplayed())) }
        }
        onView(withId(R.id.search_field)).perform(typeText("qqxqq"), closeSoftKeyboard())
        Assert.assertTrue(
            "the bar should say there is no match",
            waitFor(10000) {
                holds {
                    onView(withId(R.id.search_count))
                        .check(matches(withText(R.string.search_no_match)))
                }
            },
        )
        onView(withId(R.id.search_next)).check(matches(not(isEnabled())))

        pressBack()
        Assert.assertTrue(
            "back should end the search",
            waitFor(10000) {
                holds { onView(withId(R.id.search_bar)).check(matches(not(isDisplayed()))) }
            },
        )
        waitForDocumentActions()
    }

    @Test
    fun aReplacedPageEndsItsSearch() {
        respondToOpenDocumentWith(requireTestFile("test.odt"))
        openDocumentThroughPicker()
        waitForDocumentActions()

        onView(withContentDescription(R.string.menu_search)).tapUntil {
            holds { onView(withId(R.id.search_field)).check(matches(isDisplayed())) }
        }
        onView(withId(R.id.search_field)).perform(typeText("a"), closeSoftKeyboard())

        // what another sheet's tab does: the page goes, and the count with it
        val fragment = waitForDocumentFragment(mainActivityActivityTestRule.activity, 10000)!!
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val page = fragment.pageView!!
            page.loadUrl(page.url!!)
        }

        Assert.assertTrue(
            "a new page should end the search",
            waitFor(10000) {
                holds { onView(withId(R.id.search_bar)).check(matches(not(isDisplayed()))) }
            },
        )
        waitForDocumentActions()
    }

    @Test
    fun unhandledLinksStayOutsideTheDocumentWebView() {
        respondToOpenDocumentWith(requireTestFile("test.odt"))
        openDocumentThroughPicker()
        waitForDocumentActions()

        val fragment = waitForDocumentFragment(mainActivityActivityTestRule.activity, 10000)!!
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val page = fragment.pageView!!
            Assert.assertFalse(page.settings.allowFileAccess)
            Assert.assertFalse(page.settings.allowContentAccess)
            val link =
                object : WebResourceRequest {
                    override fun getUrl() = Uri.parse("odr-no-handler://document")

                    override fun isForMainFrame() = true

                    override fun isRedirect() = false

                    override fun hasGesture() = true

                    override fun getMethod() = "GET"

                    override fun getRequestHeaders() = emptyMap<String, String>()
                }
            Assert.assertTrue(page.webViewClient.shouldOverrideUrlLoading(page, link))
        }
    }

    @Test
    fun rendererFailureReturnsToTheLandingScreen() {
        respondToOpenDocumentWith(requireTestFile("test.odt"))
        openDocumentThroughPicker()
        waitForDocumentActions()

        val fragment = waitForDocumentFragment(mainActivityActivityTestRule.activity, 10000)!!
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val page = fragment.pageView!!
            val detail =
                object : RenderProcessGoneDetail() {
                    override fun didCrash() = true

                    override fun rendererPriorityAtExit() =
                        android.webkit.WebView.RENDERER_PRIORITY_IMPORTANT
                }
            Assert.assertTrue(page.webViewClient.onRenderProcessGone(page, detail))
            Assert.assertNull(page.parent)
            Assert.assertFalse(fragment.isAdded)
        }
    }

    @Test
    fun testODT() {
        respondToOpenDocumentWith(requireTestFile("test.odt"))

        openDocumentThroughPicker()

        // next onView will be blocked until the idling resource is idle, which now covers
        // the load itself and not just the picker round trip.
        waitForDocumentActions()

        // nothing unfolded: Edit stands on its own where the core can write the document back
        onView(withContentDescription(R.string.menu_edit)).check(matches(isDisplayed()))

        // and pressing it edits the document, which is the whole of why it stands on its own:
        // the listener on the standing button reaches MainActivity and the page turns editable
        onView(withContentDescription(R.string.menu_edit)).perform(tapWithoutTouch())

        val activity = mainActivityActivityTestRule.activity
        val documentFragment = waitForDocumentFragment(activity, 10000)
        Assert.assertNotNull(documentFragment)

        val pageView = documentFragment!!.pageView
        Assert.assertNotNull(pageView)
        assertBecomesEditable("ODT", pageView!!, documentFragment)
    }

    @Test
    fun testPDF() {
        respondToOpenDocumentWith(requireTestFile("dummy.pdf"))

        openDocumentThroughPicker()

        // next onView will be blocked until the idling resource is idle, which now covers
        // the load itself and not just the picker round trip. the buttons being up is what
        // says the pdf opened
        waitForDocumentActions()

        // a pdf is marked up, not edited. no unfolding first: every unfolding row is in the
        // hierarchy whether the column is open or not, and doesNotExist walks all of it
        onView(withContentDescription(R.string.menu_edit)).check(doesNotExist())

        // every edition marks up a pdf; what lite does not sell is the tool, and one of them
        // is free so that the mode is worth opening
        onView(withContentDescription(R.string.menu_annotate)).perform(tapWithoutTouch())

        // the strip is waited for rather than asserted on the next line: a slow device lays it
        // out after the click returns, and api 26 read it as missing
        Assert.assertTrue("the marking strip should come up", awaitEditingTools())

        // the highlighter, which every edition offers and a narrow screen shows without
        // scrolling the strip
        onView(withTool(R.string.tool_mark_highlight)).check(matches(isDisplayed()))

        if (!Features.advancedEditing) {
            // the pen is pro's, and says so rather than arming itself
            onView(withTool(R.string.tool_mark_draw)).perform(scrollTo(), tapWithoutTouch())

            awaitViewWithText(R.string.pro_offer_title)
            onView(withText(R.string.pro_offer_title)).check(matches(isDisplayed()))
        }
    }

    /**
     * A pdf's tool marks a standing selection and stays down. Over nothing it arms, so the next
     * selection is marked as it is made, and pressing it again puts it away.
     */
    @Test
    fun aMarkingToolMarksASelectionAndArmsWithoutOne() {
        val activity = mainActivityActivityTestRule.activity
        val documentFragment = loadDocument(activity, requireTestFile("dummy.pdf"))
        val pageView = requireNotNull(documentFragment.pageView)

        enterEditMode(activity, documentFragment)

        Assert.assertTrue(
            "the page should carry the annotator",
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, "odr.annotation") },
        )

        val selected = AtomicReference("")
        Assert.assertTrue(
            "the page should have text to select, and answered '${'$'}{selected.get()}'",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                selected.set(selectPageText(pageView))

                selected.get().isNotEmpty()
            },
        )

        // the highlighter, because it is the one tool every edition offers
        onView(withTool(R.string.tool_mark_highlight)).perform(tapWithoutTouch())

        Assert.assertTrue(
            "the selection should be marked",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "odr.annotation.list().length === 1")
            },
        )
        Assert.assertTrue(
            "and the tool put down again",
            pageAnswers(pageView, "odr.annotation.getTool() === null"),
        )

        // nothing is selected now: the same press arms it instead
        onView(withTool(R.string.tool_mark_highlight)).perform(tapWithoutTouch())

        Assert.assertTrue(
            "pressing it over nothing should arm it",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "odr.annotation.getTool() === 'highlight'")
            },
        )
        Assert.assertTrue(
            "without marking anything",
            pageAnswers(pageView, "odr.annotation.list().length === 1"),
        )

        onView(withTool(R.string.tool_mark_highlight)).perform(tapWithoutTouch())

        Assert.assertTrue(
            "and pressing it again should put it away",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "odr.annotation.getTool() === null")
            },
        )
    }

    /** A page with many pictures finishes loading long after its show can start. */
    @Test
    fun aSlideShowGoesOnWhenThePageFinishesLoading() {
        val activity = mainActivityActivityTestRule.activity
        val documentFragment = loadDocument(activity, requireTestFile("style-various-1.pptx"))
        val pageView = requireNotNull(documentFragment.pageView)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            documentFragment.setPresenting(true)
        }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, showsSlide(0)) })
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            pageView.webViewClient.onPageFinished(pageView, requireNotNull(pageView.url))
            pageView.turnPage(1)
        }
        SystemClock.sleep(SCROLL_SETTLE_MS)

        Assert.assertTrue(pageAnswers(pageView, showsSlide(1)))
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            documentFragment.setPresenting(false)
        }
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "!odr.presentation.state() && odr.getPage() === 1")
            }
        )
    }

    /** The page plays the show, which the app steps through, and keeps the slide shown last. */
    @Test
    fun aSlideShowPlaysInThePage() {
        val activity = mainActivityActivityTestRule.activity
        val documentFragment = loadDocument(activity, requireTestFile("style-various-1.pptx"))

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            documentFragment.setPresenting(true)
        }

        val pageView = requireNotNull(documentFragment.pageView)
        Assert.assertTrue(
            "the first slide should show",
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, showsSlide(0)) },
        )
        Assert.assertTrue(
            "the show should cover the view",
            pageAnswers(
                pageView,
                "(function(){var r = document.querySelector('.odr-presentation')" +
                    ".getBoundingClientRect(); return Math.abs(r.left) < 1 &&" +
                    " Math.abs(r.width - innerWidth) < 1})()",
            ),
        )

        InstrumentationRegistry.getInstrumentation().runOnMainSync { pageView.turnPage(1) }
        Assert.assertTrue(
            "the next slide should show",
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, showsSlide(1)) },
        )

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            documentFragment.setPresenting(false)
        }
        Assert.assertTrue(
            "the page should stay at the slide shown last",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "!odr.presentation.state() && odr.getPage() === 1")
            },
        )
    }

    private fun showsSlide(slide: Int) = "(odr.presentation.state() || {}).slide === $slide"

    /** Without it the reader is left on black, with no button to leave by. */
    @Test
    fun aSlideShowThatCannotStartEnds() {
        val activity = mainActivityActivityTestRule.activity
        val documentFragment = loadDocument(activity, requireTestFile("style-various-1.pptx"))
        val pageView = requireNotNull(documentFragment.pageView)
        Assert.assertTrue(
            "the page never loaded",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "!!(window.odr && odr.presentation)")
            },
        )
        evaluateJavascript(
            pageView,
            "odr.presentation.start = function () { throw new Error('no show'); }",
        )

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            activity.onDocumentAction(DocumentActions.ACTION_PRESENT)
            Assert.assertTrue(pageView.presenting)
        }

        Assert.assertTrue(
            "the slide show should end",
            waitFor(EDIT_MODE_TIMEOUT_MS) { !pageView.presenting },
        )
    }

    /** A file opened just as a slide show ends is the one that stays open. */
    @Test
    fun aFileOpenedAsASlideShowEndsOpens() {
        val activity = mainActivityActivityTestRule.activity
        val documentFragment = loadDocument(activity, requireTestFile("style-various-1.pptx"))

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            documentFragment.setPresenting(true)
        }
        Assert.assertTrue(
            "the slide show should start",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                val pageView = documentFragment.pageView ?: return@waitFor false

                pageAnswers(pageView, showsSlide(0))
            },
        )

        // in one go: the page answers the show's end only after the next file is asked for
        val pdf = uriOf(requireTestFile("dummy.pdf"))
        val opensBefore = ReviewInvitation.documentOpens(activity)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            documentFragment.setPresenting(false)
            activity.loadUri(pdf)
        }

        Assert.assertTrue(
            "the pdf should open",
            waitFor(EDIT_MODE_TIMEOUT_MS) { documentFragment.lastDocument?.request?.uri == pdf },
        )

        // a render of the slides after the pdf takes the pdf's address off the server
        SystemClock.sleep(3000)

        Assert.assertEquals(
            "the pdf should still be open",
            pdf,
            documentFragment.lastDocument?.request?.uri,
        )
        val pageView = checkNotNull(documentFragment.pageView) { "no page view" }
        Assert.assertTrue(
            "the page should show the pdf",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "document.querySelector('.odr-page') !== null")
            },
        )
        Assert.assertEquals(
            "the pdf should count as a fresh open",
            opensBefore + 1,
            ReviewInvitation.documentOpens(activity),
        )
    }

    /** Selects everything the page holds, and answers what that turned out to be. */
    private fun selectPageText(pageView: PageView): String =
        evaluateJavascript(
                pageView,
                "(function(){" +
                    "var range = document.createRange();" +
                    "range.selectNodeContents(document.body);" +
                    "var selection = window.getSelection();" +
                    "selection.removeAllRanges();" +
                    "selection.addRange(range);" +
                    "return selection.toString().trim();" +
                    "})()",
            )
            ?.replace("\"", "")
            .orEmpty()

    /** A sheet takes cell edits in every edition. */
    @Test
    fun aSheetIsEditedInEveryEdition() {
        respondToOpenDocumentWith(requireTestFile("spreadsheet-test.ods"))

        openDocumentThroughPicker()
        waitForDocumentActions()

        onView(withContentDescription(R.string.menu_edit)).perform(tapWithoutTouch())

        val activity = mainActivityActivityTestRule.activity
        val pageView = requireNotNull(waitForDocumentFragment(activity, 10000)?.pageView)

        Assert.assertTrue(
            "the sheet should turn editable",
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, EDITABLE_AND_LOADED) },
        )
        onView(withText(R.string.pro_offer_title)).check(doesNotExist())
    }

    /**
     * A sheet's strip fills a cell in every edition, the fill being its free tool. The page reports
     * the edit through `HtmlConfig.hostMessageHandler`, with no script of the app's in between.
     */
    @Test
    fun aSheetCellTakesAFill() {
        respondToOpenDocumentWith(requireTestFile("spreadsheet-test.ods"))

        openDocumentThroughPicker()
        waitForDocumentActions()

        onView(withContentDescription(R.string.menu_edit)).perform(tapWithoutTouch())

        val activity = mainActivityActivityTestRule.activity
        val documentFragment = requireNotNull(waitForDocumentFragment(activity, 10000))
        val pageView = requireNotNull(documentFragment.pageView)

        Assert.assertTrue(
            "the sheet should turn editable",
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, EDITABLE_AND_LOADED) },
        )
        Assert.assertTrue("the formatting strip should come up", awaitEditingTools())
        Assert.assertTrue(
            "the first cell should take the pin",
            pageAnswers(pageView, "odr.goToCell(0, 0)"),
        )

        onView(withTool(R.string.tool_fill)).perform(tapWithoutTouch())

        Assert.assertTrue(
            "the cell should be filled",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "odr.editing.getOperations().indexOf('setCellStyle') >= 0")
            },
        )
        Assert.assertTrue(
            "and the page should say so to the app",
            waitFor(EDIT_MODE_TIMEOUT_MS) { documentFragment.hasUnsavedEdits() },
        )
        onView(withText(R.string.pro_offer_title)).check(doesNotExist())

        if (!Features.advancedEditing) {
            // bold is pro's, and says so: its dot is spoken, and a tap shows a sheet's words
            val bold =
                InstrumentationRegistry.getInstrumentation()
                    .targetContext
                    .getString(R.string.tool_bold)
            onView(withContentDescription("$bold, Pro")).perform(scrollTo(), tapWithoutTouch())

            awaitViewWithText(R.string.pro_offer_sheet)
            onView(withText(R.string.pro_offer_sheet)).check(matches(isDisplayed()))
        }
    }

    /**
     * A3 is the sum of A1 and A2, and the page computes it again as A1 changes: nothing in the app
     * recalculates. The same sheet and check as the iOS app's. A WebView below Chrome 74 gets no
     * formula module from the core, and there the sum is marked stale as in paragraph scope.
     */
    @Test
    fun aFormulaCellComputesAsTheSheetChanges() {
        Assume.assumeTrue(Features.advancedEditing)

        val shown = typeSevenIntoA1()
        if (pageComputes(page())) {
            Assert.assertTrue(
                "the sum should read 10: $shown",
                waitFor(EDIT_MODE_TIMEOUT_MS) { sumReads(page(), "10") },
            )
        } else {
            Assert.assertTrue(
                "without the module, the sum should still read 5, marked stale: $shown",
                waitFor(EDIT_MODE_TIMEOUT_MS) { sumIsStale(page()) },
            )
        }
    }

    /**
     * Paragraph scope, which Lite edits in, computes no formula in the page: the core marks the sum
     * stale and recomputes it when the file is saved.
     */
    @Test
    fun paragraphScopeLeavesASumMarkedStale() {
        Assume.assumeFalse(Features.advancedEditing)

        val shown = typeSevenIntoA1()
        Assert.assertTrue(
            "A1 should take the 7: $shown",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(page(), "odr.sheet.cellAt(0, 0).textContent.trim() === '7'")
            },
        )
        Assert.assertTrue(
            "the sum should still read 5, marked stale: $shown",
            waitFor(EDIT_MODE_TIMEOUT_MS) { sumIsStale(page()) },
        )

        // and says so, pointing to pro
        val said =
            InstrumentationRegistry.getInstrumentation()
                .targetContext
                .resources
                .getQuantityString(R.plurals.edit_cells_stale_lite, 1, 1)
        onView(withText(said)).check(matches(isDisplayed()))
    }

    private fun page(): PageView =
        requireNotNull(
            waitForDocumentFragment(mainActivityActivityTestRule.activity, 10000)?.pageView
        )

    /** Whether the page has the formula module, which it answers once it tried to load it. */
    private fun pageComputes(page: PageView): Boolean {
        evaluateJavascript(
            page,
            "odr.editing.loadFormulas().then(function(computes){window.testComputes=computes})",
        )
        Assert.assertTrue(
            "the page should say whether it computes",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(page, "typeof window.testComputes === 'boolean'")
            },
        )
        return pageAnswers(page, "window.testComputes")
    }

    private fun sumReads(page: PageView, value: String) =
        pageAnswers(page, "odr.sheet.cellAt(0, 2).textContent.trim() === '$value'")

    private fun sumIsStale(page: PageView) =
        sumReads(page, "5") &&
            pageAnswers(page, "odr.sheet.cellAt(0, 2).classList.contains('odr-sheet-stale')")

    /** Opens the formula sheet for editing and types 7 into A1; answers what A1 and A3 show. */
    private fun typeSevenIntoA1(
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

    /** Shades apply through the real editor; recent colours survive reopening the picker. */
    @Test
    fun aSheetFillCanUseAShadeAndClearIt() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences("editing_colors", 0).edit().clear().commit()
        respondToOpenDocumentWith(requireTestFile("spreadsheet-test.ods"))
        openDocumentThroughPicker()
        waitForDocumentActions()
        onView(withContentDescription(R.string.menu_edit)).perform(tapWithoutTouch())
        val fragment =
            requireNotNull(waitForDocumentFragment(mainActivityActivityTestRule.activity, 10000))
        val page = requireNotNull(fragment.pageView)
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(page, EDITABLE_AND_LOADED) })
        Assert.assertTrue(awaitEditingTools())
        Assert.assertTrue(pageAnswers(page, "odr.goToCell(0, 0)"))
        onView(withTool(R.string.tool_fill)).perform(openPalette())
        tapSwatch("#6A1B9A")
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(page, "odr.editing.getOperations().indexOf('#6a1b9a') >= 0")
            }
        )
        onView(withTool(R.string.tool_fill)).perform(openPalette())
        onView(withText(R.string.color_recent)).inRoot(isDialog()).check(matches(isDisplayed()))
        onView(
                allOf(
                    withContentDescription("#6A1B9A"),
                    withParent(hasSibling(withText(R.string.color_recent))),
                )
            )
            .inRoot(isDialog())
            .check(matches(isDisplayed()))
        tapSwatch("#000000")
        Assert.assertTrue(
            "the black swatch did not apply pure black",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(page, "odr.editing.getOperations().indexOf('#000000') >= 0")
            },
        )
        onView(withTool(R.string.tool_fill)).perform(openPalette())
        onView(withText(R.string.color_no_fill)).inRoot(isDialog()).perform(tapWithoutTouch())
        val cleared =
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(page, "odr.editing.getOperations().indexOf('\"fill\":null') >= 0")
            }
        Assert.assertTrue(
            "Fill was not cleared: " + evaluateJavascript(page, "odr.editing.getOperations()"),
            cleared,
        )

        if (Features.advancedEditing) {
            onView(withTool(R.string.tool_text_color)).perform(scrollTo(), openPalette())
            tapSwatch("#EF6C00")
            Assert.assertTrue(
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    pageAnswers(
                        page,
                        "odr.editing.getOperations().indexOf('\"color\":\"#ef6c00\"') >= 0",
                    )
                }
            )
        }
    }

    /** Opening a native colour dialog must retain the WebView's text selection. */
    @Test
    fun textSelectionTakesANewColorShade() {
        Assume.assumeTrue(Features.advancedEditing)
        respondToOpenDocumentWith(requireTestFile("test.odt"))
        openDocumentThroughPicker()
        waitForDocumentActions()
        onView(withContentDescription(R.string.menu_edit)).perform(tapWithoutTouch())
        val fragment =
            requireNotNull(waitForDocumentFragment(mainActivityActivityTestRule.activity, 10000))
        val page = requireNotNull(fragment.pageView)
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(page, EDITABLE_AND_LOADED) })
        Assert.assertTrue(awaitEditingTools())
        evaluateJavascript(
            page,
            """
            (function() {
                var paragraph = document.querySelector('x-p');
                var range = document.createRange();
                range.selectNodeContents(paragraph);
                var selection = window.getSelection();
                selection.removeAllRanges();
                selection.addRange(range);
            })()
            """
                .trimIndent(),
        )
        onView(withTool(R.string.tool_text_color)).perform(scrollTo(), openPalette())
        tapSwatch("#CE93D8")
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(page, "odr.editing.getOperations().indexOf('#ce93d8') >= 0")
            }
        )
    }

    /**
     * A tap of the text colour never does nothing: it opens the colours, or applies the picked one.
     */
    @Test
    fun textColorTapOpensTheColorsUntilItHasOneToApply() {
        Assume.assumeTrue(Features.advancedEditing)
        respondToOpenDocumentWith(requireTestFile("test.odt"))
        openDocumentThroughPicker()
        waitForDocumentActions()
        onView(withContentDescription(R.string.menu_edit)).perform(tapWithoutTouch())
        val fragment =
            requireNotNull(waitForDocumentFragment(mainActivityActivityTestRule.activity, 10000))
        val page = requireNotNull(fragment.pageView)
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(page, EDITABLE_AND_LOADED) })
        Assert.assertTrue(awaitEditingTools())

        val textColor = onView(withTool(R.string.tool_text_color))
        fun colored(paragraph: Int, rgb: String) =
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(
                    page,
                    "$TEXT_PARAGRAPHS[$paragraph].querySelector('x-s').style.color === '$rgb'",
                )
            }

        // nothing picked yet
        selectTextParagraph(page, 0)
        textColor.perform(scrollTo(), tapWithoutTouch())
        tapSwatch("#CE93D8")
        Assert.assertTrue("the picked colour was not applied", colored(0, "rgb(206, 147, 216)"))

        // the text has the colour of the bar
        Assert.assertTrue(waitForToolsColor { it == "#ce93d8" })
        textColor.perform(scrollTo(), tapWithoutTouch())
        tapSwatch("#EF6C00")
        Assert.assertTrue("the second colour was not applied", colored(0, "rgb(239, 108, 0)"))

        // other text takes it with one tap
        Assert.assertTrue(waitForToolsColor { it == "#ef6c00" })
        selectTextParagraph(page, 1)
        Assert.assertTrue(waitForToolsColor { it != "#ef6c00" })
        textColor.perform(scrollTo(), tapWithoutTouch())
        Assert.assertTrue("the tap did not apply the colour", colored(1, "rgb(239, 108, 0)"))
    }

    /** The page reports the colour of the selection to the tools a moment after it has it. */
    private fun waitForToolsColor(matches: (String) -> Boolean): Boolean =
        waitFor(EDIT_MODE_TIMEOUT_MS) {
            val color = AtomicReference("")
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val tools =
                    mainActivityActivityTestRule.activity.findViewById<EditingTools>(
                        R.id.editing_tools
                    )
                color.set(tools.selectionColor)
            }
            matches(color.get())
        }

    /** Selects the [index]th paragraph with text, and waits until the strip can know its style. */
    private fun selectTextParagraph(page: PageView, index: Int) {
        evaluateJavascript(
            page,
            """
            (function() {
                var paragraph = $TEXT_PARAGRAPHS[$index];
                var range = document.createRange();
                range.selectNodeContents(paragraph);
                var selection = window.getSelection();
                selection.removeAllRanges();
                selection.addRange(range);
            })()
            """
                .trimIndent(),
        )
        SystemClock.sleep(500)
    }

    /** The palette reads authored colours, without leaking search UI or dark-mode replacements. */
    @Test
    fun documentPaletteUsesOriginalColors() {
        respondToOpenDocumentWith(requireTestFile("spreadsheet-test.ods"))
        openDocumentThroughPicker()
        waitForDocumentActions()
        val fragment =
            requireNotNull(waitForDocumentFragment(mainActivityActivityTestRule.activity, 10000))
        val page = requireNotNull(fragment.pageView)
        // The action buttons appear before the WebView has finished loading the sheet.
        Assert.assertTrue(
            "the sheet DOM did not finish loading",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(
                    page,
                    "document.readyState === 'complete' && document.body && document.head",
                )
            },
        )
        val fixtureResult =
            evaluateJavascript(
                page,
                """
                (function() {
                    var span = document.createElement('span');
                    span.textContent = 'palette fixture';
                    span.style.color = '#123456';
                    span.className = 'palette-fixture cpal';
                    document.body.appendChild(span);
                    var style = document.createElement('style');
                    style.textContent = '.palette-fixture {color:#abcdef!important}' +
                        '.odr-document .cpal.cpal.cpal {background-color:#246813}';
                    document.head.appendChild(style);
                    return true;
                })()
                """
                    .trimIndent(),
            )
        Assert.assertEquals("the palette fixture was not inserted", "true", fixtureResult)
        val result = AtomicReference<List<Int>>()
        val latch = CountDownLatch(1)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            page.requestDocumentColors {
                result.set(it)
                latch.countDown()
            }
        }
        Assert.assertTrue(latch.await(JS_ANSWER_TIMEOUT_MS, TimeUnit.MILLISECONDS))
        Assert.assertTrue(result.get().contains(android.graphics.Color.parseColor("#123456")))
        Assert.assertTrue(result.get().contains(android.graphics.Color.parseColor("#246813")))
        Assert.assertFalse(result.get().contains(android.graphics.Color.parseColor("#abcdef")))
    }

    /** The rows and columns tool inserts a row over the pin in pro, and offers pro in lite. */
    @Test
    fun aSheetRowIsInsertedFromTheStrip() {
        respondToOpenDocumentWith(requireTestFile("spreadsheet-test.ods"))

        openDocumentThroughPicker()
        waitForDocumentActions()

        onView(withContentDescription(R.string.menu_edit)).perform(tapWithoutTouch())

        val activity = mainActivityActivityTestRule.activity
        val documentFragment = requireNotNull(waitForDocumentFragment(activity, 10000))
        val pageView = requireNotNull(documentFragment.pageView)

        Assert.assertTrue(
            "the sheet should turn editable",
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, EDITABLE_AND_LOADED) },
        )
        Assert.assertTrue("the formatting strip should come up", awaitEditingTools())
        Assert.assertTrue(
            "the first cell should take the pin",
            pageAnswers(pageView, "odr.goToCell(0, 0)"),
        )

        // a phone opens the table's tools from their button; a wide screen shows them already
        onView(withGroup(R.string.tool_group_table))
            .withFailureHandler { _, _ -> }
            .perform(scrollTo(), tapWithoutTouch())
        onView(withTool(R.string.tool_insert_rows_above)).perform(scrollTo(), tapWithoutTouch())

        if (!Features.advancedEditing) {
            awaitViewWithText(R.string.pro_offer_sheet)
            onView(withText(R.string.pro_offer_sheet)).check(matches(isDisplayed()))

            return
        }

        Assert.assertTrue(
            "a row should be inserted",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "odr.editing.getOperations().indexOf('insertRows') >= 0")
            },
        )
        Assert.assertTrue(
            "and the page should say so to the app",
            waitFor(EDIT_MODE_TIMEOUT_MS) { documentFragment.hasUnsavedEdits() },
        )
    }

    /**
     * The slide tools add a slide after the one on screen, delete it and add a text box, in pro.
     */
    @Test
    fun aSlideIsAddedAndDeletedFromTheStrip() {
        respondToOpenDocumentWith(requireTestFile("style-various-1.pptx"))

        openDocumentThroughPicker()
        waitForDocumentActions()

        onView(withContentDescription(R.string.menu_edit)).perform(tapWithoutTouch())

        val activity = mainActivityActivityTestRule.activity
        val documentFragment = requireNotNull(waitForDocumentFragment(activity, 10000))
        val pageView = requireNotNull(documentFragment.pageView)

        Assert.assertTrue(
            "the presentation should turn editable",
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, EDITABLE_AND_LOADED) },
        )
        Assert.assertTrue("the formatting strip should come up", awaitEditingTools())

        val slides = "document.querySelectorAll('.odr-pages > [data-odr-page]').length"
        val before = evaluateJavascript(pageView, slides)

        // a phone opens the slide tools from their button; a wide screen shows them already
        onView(withGroup(R.string.tool_group_slides))
            .withFailureHandler { _, _ -> }
            .perform(scrollTo(), tapWithoutTouch())
        onView(withTool(R.string.tool_add_slide)).perform(scrollTo(), tapWithoutTouch())

        if (!Features.advancedEditing) {
            awaitViewWithText(R.string.pro_offer_slides)
            onView(withText(R.string.pro_offer_slides)).check(matches(isDisplayed()))

            return
        }

        // the first of the layouts, where the presentation offers a choice
        val first = evaluateJavascript(pageView, "odr.editing.slideLayouts()[0]")
        val layouts = evaluateJavascript(pageView, "odr.editing.slideLayouts().length")
        if (layouts != "1") {
            awaitViewWithText(R.string.slide_layout_title)
            onView(withText(requireNotNull(first).removeSurrounding("\"")))
                .inRoot(isDialog())
                .perform(chooseWithoutTouch())
        }

        Assert.assertTrue(
            "a slide should be added",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "odr.editing.getOperations().indexOf('insertSlide') >= 0")
            },
        )
        Assert.assertEquals(
            (before!!.toInt() + 1).toString(),
            evaluateJavascript(pageView, slides),
        )
        Assert.assertTrue(
            "and the page should say so to the app",
            waitFor(EDIT_MODE_TIMEOUT_MS) { documentFragment.hasUnsavedEdits() },
        )

        // the new slide holds the caret, so delete takes it
        onView(withTool(R.string.tool_delete_slide)).perform(scrollTo(), tapWithoutTouch())
        Assert.assertTrue(
            "the slide should be deleted",
            waitFor(EDIT_MODE_TIMEOUT_MS) { evaluateJavascript(pageView, slides) == before },
        )

        onView(withTool(R.string.tool_add_text_box)).perform(scrollTo(), tapWithoutTouch())
        Assert.assertTrue(
            "a text box should be added",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "odr.editing.getOperations().indexOf('insertTextBox') >= 0")
            },
        )
        composeText(pageView, "Typed")
        Assert.assertTrue(
            "and take what is typed next",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "odr.editing.getOperations().indexOf('Typed') >= 0")
            },
        )
    }

    /** What the strip puts into a text: a list, a table with its tools, a picture and a comment. */
    @Test
    fun aTextTakesAListATableAPictureAndAComment() {
        Assume.assumeTrue(Features.advancedEditing)
        val (documentFragment, pageView) = openForEditing("test.odt")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val wrote = { what: String ->
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "odr.editing.getOperations().indexOf('$what') >= 0")
            }
        }
        pageAnswers(pageView, CARET_IN_FIRST_RUN)

        onView(withTool(R.string.tool_group_lists))
            .withFailureHandler { _, _ -> }
            .perform(scrollTo(), tapWithoutTouch())
        onView(withTool(R.string.tool_bulleted_list)).perform(scrollTo(), tapWithoutTouch())
        Assert.assertTrue("the paragraph should be a list", wrote("setParagraphList"))

        // a table does not go into a list
        pageAnswers(pageView, CARET_IN_FIRST_RUN)
        onView(withTool(R.string.tool_bulleted_list)).perform(scrollTo(), tapWithoutTouch())
        onView(withTool(R.string.tool_group_back))
            .withFailureHandler { _, _ -> }
            .perform(scrollTo(), tapWithoutTouch())
        onView(withTool(R.string.tool_group_insert))
            .withFailureHandler { _, _ -> }
            .perform(scrollTo(), tapWithoutTouch())
        onView(withTool(R.string.tool_insert_table)).perform(scrollTo(), tapWithoutTouch())
        Assert.assertTrue("a table should be added", wrote("insertTable"))

        // the caret is in the new table, which brings the table's own tools
        Assert.assertTrue(
            "the table's tools should come up",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                holds {
                    onView(withGroup(R.string.tool_group_table))
                        .perform(scrollTo(), tapWithoutTouch())
                }
            },
        )
        onView(withTool(R.string.tool_insert_rows_below)).perform(scrollTo(), tapWithoutTouch())
        Assert.assertTrue("the table should get a row", wrote("insertRows"))

        pageAnswers(pageView, CARET_IN_FIRST_RUN)
        instrumentation.runOnMainSync {
            pageView.keepSelection()
            pageView.insertPicture(InsertedPicture(ONE_PIXEL, "image/png", "1cm", "1cm"))
        }
        Assert.assertTrue("a picture should be added", wrote("insertImage"))

        pageAnswers(pageView, CARET_IN_FIRST_RUN)
        instrumentation.runOnMainSync {
            pageView.keepSelection()
            pageView.insertComment("a remark", "Somebody")
        }
        Assert.assertTrue("a comment should be added", wrote("a remark"))
        Assert.assertTrue("edits should be unsaved", documentFragment.hasUnsavedEdits())
    }

    /** Before the comment is typed, not after. */
    @Test
    fun aCommentAsksForTheCaretFirst() {
        Assume.assumeTrue(Features.advancedEditing)
        val (_, pageView) = openForEditing("test.odt")
        pageAnswers(pageView, "(getSelection().removeAllRanges(), true)")

        onView(withTool(R.string.tool_group_insert))
            .withFailureHandler { _, _ -> }
            .perform(scrollTo(), tapWithoutTouch())
        onView(withTool(R.string.tool_insert_comment)).perform(scrollTo(), tapWithoutTouch())

        Assert.assertTrue(
            "the message should ask for the cursor",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                holds {
                    onView(withText(R.string.insert_needs_cursor)).check(matches(isDisplayed()))
                }
            },
        )
        onView(withId(R.id.comment_text)).check(doesNotExist())
    }

    /** The page of a drawing takes a picture as a slide does. */
    @Test
    fun aDrawingTakesAPictureWithoutACaret() {
        Assume.assumeTrue(Features.advancedEditing)
        val (_, pageView) = openForEditing(emptyDrawing().name)
        val picture = File(requireTestFile("test.odt").parentFile, "pixel.png")
        picture.writeBytes(ONE_PIXEL)
        testFiles[picture.name] = picture
        // the system's picker, the one of Play services, and what stands in for both
        Intents.intending(
                anyOf(
                    hasAction("android.provider.action.PICK_IMAGES"),
                    hasAction("androidx.activity.result.contract.action.PICK_IMAGES"),
                    hasAction("com.google.android.gms.provider.action.PICK_IMAGES"),
                    hasAction(Intent.ACTION_OPEN_DOCUMENT),
                )
            )
            .respondWith(
                Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uriOf(picture)))
            )

        onView(withTool(R.string.tool_group_insert))
            .withFailureHandler { _, _ -> }
            .perform(scrollTo(), tapWithoutTouch())
        onView(withTool(R.string.tool_insert_picture)).perform(scrollTo(), tapWithoutTouch())

        Assert.assertTrue(
            "the picture should be on the page",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "odr.editing.getOperations().indexOf('insertImage') >= 0")
            },
        )
    }

    /** A save brings a new page, on which nothing is armed. */
    @Test
    fun aToolIsNotArmedAfterASave() {
        val documentFragment = openPdfForMarking()
        val highlight = onView(withTool(R.string.tool_mark_highlight))
        highlight.perform(scrollTo(), tapWithoutTouch())
        Assert.assertTrue(
            "the highlighter should be armed",
            waitFor(EDIT_MODE_TIMEOUT_MS) { holds { highlight.check(matches(isSelected())) } },
        )

        val saved = File(requireTestFile("dummy.pdf").parentFile, "saved.pdf")
        saved.writeText("")
        val before = documentFragment.lastDocument
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            documentFragment.prepareSave { documentFragment.save(uriOf(saved)) }
        }
        Assert.assertTrue(
            "the saved document should load",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                documentFragment.lastDocument !== before &&
                    documentFragment.pageView?.let {
                        pageAnswers(it, "odr.annotation && !odr.annotation.getTool()")
                    } == true
            },
        )
        highlight.check(matches(isNotSelected()))
    }

    /** The message about it outlasts the load of the saved document. */
    @Test
    fun aRefusedEditIsReportedAfterASave() {
        val (documentFragment, pageView) = openForEditing("test.odt")
        val refused =
            """{op: 'setTextStyle', id: 99999999, from: {bold: false}, style: {bold: true}}"""
        pageAnswers(
            pageView,
            "(odr.editing.getOperations = function () {" +
                " return JSON.stringify({version: 3, ops: [$refused]}); })",
        )

        val saved = File(requireTestFile("test.odt").parentFile, "refused.odt")
        saved.writeText("")
        val before = documentFragment.lastDocument
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            documentFragment.prepareSave { documentFragment.save(uriOf(saved)) }
        }
        Assert.assertTrue(
            "the saved document should load",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                documentFragment.lastDocument?.let { it !== before } == true
            },
        )
        onView(withText(R.string.edits_dropped)).check(matches(isDisplayed()))
    }

    /** Draw is armed in a text by a tap, and put down by the next one. */
    @Test
    fun aTextIsDrawnOn() {
        Assume.assumeTrue(Features.advancedEditing)
        val (_, pageView) = openForEditing("test.odt")

        onView(withTool(R.string.tool_group_insert))
            .withFailureHandler { _, _ -> }
            .perform(scrollTo(), tapWithoutTouch())
        onView(withTool(R.string.tool_mark_draw)).perform(scrollTo(), tapWithoutTouch())
        Assert.assertTrue(
            "the pen should be armed",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "odr.editing.getTool() === 'pen'")
            },
        )

        onView(withTool(R.string.tool_eraser)).perform(scrollTo(), tapWithoutTouch())
        Assert.assertTrue(
            "the eraser should take over",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "odr.editing.getTool() === 'eraser'")
            },
        )
        onView(withTool(R.string.tool_eraser)).perform(scrollTo(), tapWithoutTouch())
        Assert.assertTrue(
            "and be put down",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "odr.editing.getTool() === null")
            },
        )
    }

    @Test
    fun theOverviewShowsPagesAndJumps() {
        val activity = mainActivityActivityTestRule.activity
        val fragment = loadDocument(activity, requireTestFile("style-various-1.pptx"))
        val pageView = requireNotNull(fragment.pageView)
        waitForDocumentActions()
        openOverview()

        Assert.assertEquals("a tile for every slide", 8, overviewList().adapter?.itemCount)
        Assert.assertTrue(
            "the first slide should have its picture",
            waitFor(PICTURE_TIMEOUT_MS) { tileShowsText(0) },
        )
        // nothing to change while reading
        onView(withId(R.id.page_overview_tools)).check(matches(not(isDisplayed())))

        tapTile(2)
        Assert.assertTrue(
            "a tap should go to the slide",
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, "odr.getPage() === 2") },
        )
        if (!activity.isWide) {
            Assert.assertTrue(
                "and close the overview, which hides it on a phone",
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    holds {
                        onView(withId(R.id.document_overview)).check(matches(not(isDisplayed())))
                    }
                },
            )
        }
    }

    @Test
    fun thePagesOfAPdfChangeInTheOverview() {
        val activity = mainActivityActivityTestRule.activity
        val fragment = loadDocument(activity, requireTestFile("dummy.pdf"))
        val pageView = requireNotNull(fragment.pageView)
        waitForDocumentActions()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            activity.onDocumentAction(DocumentActions.ACTION_EDIT)
        }
        Assert.assertTrue("the strip should come up", awaitEditingTools())
        openOverview()
        Assert.assertTrue(
            "the page should have its picture",
            waitFor(PICTURE_TIMEOUT_MS) { tileShowsText(0) },
        )

        onView(withTool(R.string.page_turn)).perform(tapWithoutTouch())
        if (!Features.advancedEditing) {
            awaitViewWithText(R.string.pro_offer_markup)
            onView(withText(R.string.pro_offer_markup)).check(matches(isDisplayed()))

            return
        }
        val pages =
            "JSON.stringify(odr.annotation.getPages().map(function (p) {" +
                " return (p.blank ? 'b' : 'p') + p.rotate; }).join())"
        fun awaitPages(why: String, expected: String) =
            Assert.assertTrue(
                why,
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    evaluateJavascript(pageView, pages)?.contains("\"" + expected) == true &&
                        overviewList().adapter?.itemCount == expected.split(",").size
                },
            )
        awaitPages("the page should turn", "p90")
        onView(withTool(R.string.page_blank)).perform(tapWithoutTouch())
        awaitPages("a blank page should follow", "p90,b0")
        // the new page is the current one once the document is there
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                holds { onView(withTool(R.string.page_move_up)).check(matches(isEnabled())) }
            }
        )
        onView(withTool(R.string.page_move_up)).perform(tapWithoutTouch())
        awaitPages("and move up", "b0,p90")
        val undo = withId(if (activity.isWide) R.id.editing_tools_undo else R.id.edit_undo)
        Assert.assertTrue(
            "undo should be offered beside the overview",
            waitFor(EDIT_MODE_TIMEOUT_MS) { holds { onView(undo).check(matches(isEnabled())) } },
        )
        onView(undo).perform(tapWithoutTouch())
        awaitPages("which one undo takes back", "p90,b0")
        Assert.assertTrue(fragment.hasUnsavedEdits())
    }

    /** The list does not wait for the document, or the second tap would undo the first. */
    @Test
    fun aSlideMovesOnWithEachQuickTap() {
        Assume.assumeTrue(Features.advancedEditing)
        val (_, pageView) = openForEditing("style-various-1.pptx")
        val slides = "document.querySelectorAll('.odr-pages > [data-odr-page]')"
        evaluateJavascript(pageView, "void (window.first = $slides[0])")
        openOverview()

        onView(allOf(withTool(R.string.tool_move_slide_later), isDisplayed()))
            .perform(
                object : ViewAction {
                    override fun getConstraints(): Matcher<View> = isEnabled()

                    override fun getDescription() = "tap twice at once"

                    override fun perform(uiController: UiController, view: View) {
                        view.performClick()
                        view.performClick()
                    }
                }
            )
        Assert.assertTrue(
            "the slide should be the third",
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, "$slides[2] === window.first") },
        )
    }

    /** A tile says its number, which changes for every page the dragged one passes. */
    @Test
    fun aSlideIsDraggedToAnotherPlace() {
        Assume.assumeTrue(Features.advancedEditing)
        val (_, pageView) = openForEditing("style-various-1.pptx")
        val slides = "document.querySelectorAll('.odr-pages > [data-odr-page]')"
        evaluateJavascript(pageView, "void (window.first = $slides[0])")
        openOverview()
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { tileCenter(1) != null })

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val (startX, startY) = checkNotNull(tileCenter(0))
        val (nextX, nextY) = checkNotNull(tileCenter(1))
        // a tile makes room once the dragged one is past it
        val endX = nextX + (nextX - startX) / 4
        val endY = nextY + (nextY - startY) / 4
        val down = SystemClock.uptimeMillis()
        fun touch(action: Int, x: Float, y: Float) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.uiAutomation.injectInputEvent(event, true)
            event.recycle()
        }
        touch(MotionEvent.ACTION_DOWN, startX, startY)
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout() * 2L)
        for (step in 1..20) {
            val part = step / 20f
            touch(
                MotionEvent.ACTION_MOVE,
                startX + (endX - startX) * part,
                startY + (endY - startY) * part,
            )
            SystemClock.sleep(20)
        }
        touch(MotionEvent.ACTION_UP, endX, endY)

        Assert.assertTrue(
            "the slide should be the second",
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, "$slides[1] === window.first") },
        )
        Assert.assertTrue(
            "the numbers should be in order",
            waitFor(EDIT_MODE_TIMEOUT_MS) { tileNumber(0) == "1" && tileNumber(1) == "2" },
        )
    }

    private fun tileCenter(index: Int): Pair<Float, Float>? {
        val center = AtomicReference<Pair<Float, Float>?>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val tile = overviewList().findViewHolderForAdapterPosition(index)?.itemView
            if (tile != null) {
                val at = IntArray(2)
                tile.getLocationOnScreen(at)
                center.set(at[0] + tile.width / 2f to at[1] + tile.height / 2f)
            }
        }

        return center.get()
    }

    private fun tileNumber(index: Int): String? {
        val number = AtomicReference<String?>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val tile = overviewList().findViewHolderForAdapterPosition(index)?.itemView
            number.set(tile?.findViewById<TextView>(R.id.page_tile_name)?.text?.toString())
        }

        return number.get()
    }

    /** The edit mode would take the first back otherwise. */
    @Test
    fun backClosesTheOverviewBeforeTheEditMode() {
        val documentFragment = openPdfForMarking()
        Assume.assumeFalse(documentFragment.isWide)
        openOverview()
        val overview = onView(withId(R.id.document_overview))

        pressBack()
        Assert.assertTrue(
            "back should close the overview",
            waitFor(EDIT_MODE_TIMEOUT_MS) { holds { overview.check(matches(not(isDisplayed()))) } },
        )
        Assert.assertTrue("and leave the edit mode on", documentFragment.isEditing())

        pressBack()
        Assert.assertTrue(
            "the next one ends it",
            waitFor(EDIT_MODE_TIMEOUT_MS) { !documentFragment.isEditing() },
        )
    }

    private fun openOverview() {
        val activity = mainActivityActivityTestRule.activity
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            activity.onDocumentAction(DocumentActions.ACTION_OVERVIEW)
        }
        Assert.assertTrue(
            "the overview should list the pages",
            waitFor(EDIT_MODE_TIMEOUT_MS) { (overviewList().adapter?.itemCount ?: 0) > 0 },
        )
    }

    private fun overviewList(): RecyclerView =
        mainActivityActivityTestRule.activity.findViewById(R.id.page_overview_list)

    private fun tapTile(index: Int) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            overviewList().findViewHolderForAdapterPosition(index)!!.itemView.performClick()
        }
    }

    /** Whether the sheet of a tile shows a white page with something on it. */
    private fun tileShowsText(index: Int): Boolean {
        val shows = AtomicReference(false)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val sheet =
                overviewList()
                    .findViewHolderForAdapterPosition(index)
                    ?.itemView
                    ?.findViewById<View>(R.id.page_tile_sheet)
            if (sheet != null && sheet.width > 0 && sheet.height > 0) {
                val bitmap = Bitmap.createBitmap(sheet.width, sheet.height, Bitmap.Config.ARGB_8888)
                sheet.draw(Canvas(bitmap))
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                // the rim of the sheet has a line of its own
                val inner = pixels.filterIndexed { at, _ ->
                    at % bitmap.width in 8 until bitmap.width - 8 &&
                        at / bitmap.width in 8 until bitmap.height - 8
                }
                val white = inner.count { Color.red(it) > 240 && Color.blue(it) > 240 }
                shows.set(white > inner.size * 0.9 && white < inner.size)
            }
        }

        return shows.get()
    }

    /** A wide window has the sheets as tabs, a phone held upright offers them in the menu. */
    @Test
    fun theMenuOffersTheSheetsOnceTheWindowIsNarrow() {
        val activity = mainActivityActivityTestRule.activity
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        Assume.assumeFalse(activity.isWide)
        val originalOrientation = activity.requestedOrientation

        try {
            instrumentation.runOnMainSync {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
            Assert.assertTrue("the window should be wide", waitFor(10000) { activity.isWide })
            loadDocument(activity, requireTestFile("spreadsheet-test.ods"))
            waitForDocumentActions()

            instrumentation.runOnMainSync {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            Assert.assertTrue("the window should be narrow", waitFor(10000) { !activity.isWide })
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                activity.findViewById<View>(R.id.document_actions_more).performClick()
            }
            awaitViewWithText(R.string.overview_sheets)
            onView(withText(R.string.overview_sheets)).check(matches(isDisplayed()))
        } finally {
            instrumentation.runOnMainSync { activity.requestedOrientation = originalOrientation }
        }
    }

    /** A workbook gets a sheet, moves it and deletes it, and its tabs follow; undo too. */
    @Test
    fun editsAreKeptAndRestoredAfterTheAppIsGone() {
        val (_, pageView) = openForEditing("test.odt")
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        val kept = awaitCheckpoint()
        Assert.assertEquals("test.odt", kept.filename)

        startAgain()
        restoreFromDialog()

        val fragment = awaitDocumentWith("KEPTWORD")
        Assert.assertTrue("it is not saved yet", fragment.hasUnsavedEdits())
        Assert.assertTrue("and goes on being edited", awaitEditingTools())
        Assert.assertFalse(requireNotNull(fragment.lastRequest).originChanged)

        // saved without another edit
        val target = File(requireTestFile("test.odt").parentFile, "restored.odt")
        target.writeText("")
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            fragment.prepareSave { fragment.save(uriOf(target)) }
        }
        Assert.assertTrue(
            "a save should remove the checkpoint",
            waitFor(EDIT_MODE_TIMEOUT_MS) { checkpoints().list().isEmpty() },
        )
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { !fragment.hasUnsavedEdits() })
        Assert.assertTrue("with the edits in it", contentOf(target).contains("KEPTWORD"))
        target.delete()
    }

    @Test
    fun aRestoredDocumentSaysThatItsOriginalChanged() {
        val original = File(requireTestFile("test.odt").parentFile, "changing.odt")
        requireTestFile("test.odt").copyTo(original, overwrite = true)
        val (_, pageView) = openForEditing(original)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        awaitCheckpoint()

        requireTestFile("style-various-1.docx").copyTo(original, overwrite = true)
        startAgain()
        restoreFromDialog()

        val fragment = awaitDocumentWith("KEPTWORD")
        Assert.assertTrue(requireNotNull(fragment.lastRequest).originChanged)
        assertSaysThatTheOriginalChanged(requireNotNull(fragment.lastFilename))
        original.delete()
    }

    @Test
    fun editsAreKeptAsTheScreenIsMadeAnew() {
        val (_, pageView) = openForEditing("test.odt")
        placeCaret(pageView)
        composeText(pageView, "FIRSTWORD")
        recreate(mainActivityActivityTestRule.activity)
        restoreFromDialog()

        val restored = requireNotNull(awaitDocumentWith("FIRSTWORD").pageView)
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(restored, EDITABLE_AND_LOADED) }
        )
        placeCaret(restored)
        composeText(restored, "SECONDWORD")
        recreate(requireNotNull(resumedMainActivity()))
        restoreFromDialog()

        awaitDocumentWith("SECONDWORD")
        Assert.assertEquals("one checkpoint for one document", 1, checkpoints().list().size)
    }

    @Test
    fun undoingALaterEditLeavesTheRestoredOnes() {
        val (_, pageView) = openForEditing("test.odt")
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        val first = awaitCheckpoint()
        startAgain()
        restoreFromDialog()

        val fragment = awaitDocumentWith("KEPTWORD")
        val restored = requireNotNull(fragment.pageView)
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(restored, EDITABLE_AND_LOADED) }
        )
        placeCaret(restored)
        composeText(restored, "LATERWORD")
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                checkpoints()
                    .read(first.id)
                    ?.let { contentOf(it.document) }
                    ?.contains("LATERWORD") == true
            }
        )
        // the checkpoint it came from is replaced, and the page still has its document
        Assert.assertFalse(first.document.exists())
        val served = URL(requireNotNull(pageUrl(restored))).readText()
        Assert.assertTrue(served.contains("KEPTWORD"))

        waitFor(EDIT_MODE_TIMEOUT_MS) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { restored.undo() }
            pageAnswers(restored, "document.body.innerText.indexOf('LATERWORD') < 0")
        }
        Assert.assertTrue(
            "the checkpoint should go back to what was restored",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                checkpoints()
                    .read(first.id)
                    ?.let { contentOf(it.document) }
                    ?.let {
                        it.contains("KEPTWORD") && !it.contains("LATERWORD")
                    } == true
            },
        )
        Assert.assertTrue(fragment.hasUnsavedEdits())
    }

    @Test
    fun aRefusedCheckpointIsToldOnceAndTriedAgain() {
        val (_, pageView) = openForEditing("test.odt")
        // a file where the folder belongs refuses every write
        val folder = File(mainActivityActivityTestRule.activity.noBackupFilesDir, "checkpoints")
        folder.deleteRecursively()
        folder.writeText("")
        try {
            placeCaret(pageView)
            composeText(pageView, "KEPTWORD")
            assertSaysThatEditsAreNotKept()
        } finally {
            folder.delete()
        }
        // without another edit
        awaitCheckpoint(EDIT_MODE_TIMEOUT_MS * 2)

        folder.deleteRecursively()
        folder.writeText("")
        try {
            composeText(pageView, "OTHERWORD")
            assertSaysThatEditsAreNotKept()
        } finally {
            folder.delete()
        }
    }

    private fun assertSaysThatEditsAreNotKept() {
        Assert.assertTrue(
            "it should offer to save a copy",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                holds { onView(withText(R.string.action_save_copy)).check(matches(isDisplayed())) }
            },
        )
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            SnackbarHelper.dismiss(mainActivityActivityTestRule.activity)
        }
    }

    @Test
    fun discardedEditsAreNotKept() {
        val (fragment, pageView) = openForEditing("test.odt")
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        awaitCheckpoint()

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            fragment.forgetDiscardedEdits()
        }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { checkpoints().list().isEmpty() })
    }

    private fun onMain(action: () -> Unit) =
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action)

    private fun shows(pageView: PageView?, text: String): Boolean =
        pageView != null && pageAnswers(pageView, "document.body.textContent.includes('$text')")

    private fun settleCheckpoints() {
        val settled = CountDownLatch(1)
        onMain { Checkpoints.settle { settled.countDown() } }
        Assert.assertTrue(settled.await(EDIT_MODE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
    }

    /** A copy of [name] for a test that writes to it. */
    private fun copyOf(name: String, copy: String): File =
        requireTestFile(name)
            .copyTo(
                File(requireTestFile(name).parentFile, copy),
                overwrite = true,
            )

    /** Edits test.odt, leaves without an answer and restores the edits. */
    private fun restoredWith(text: String, file: File = requireTestFile("test.odt")): PageView {
        val (_, pageView) = openForEditing(file)
        placeCaret(pageView)
        composeText(pageView, text)
        awaitCheckpoint()
        startAgain()
        restoreFromDialog()
        val restored = requireNotNull(awaitDocumentWith(text).pageView)
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(restored, EDITABLE_AND_LOADED) }
        )

        return restored
    }

    /** Between the page handing over its edits and the file being written, more is typed. */
    @Test
    fun whatIsTypedDuringASaveIsStillUnsaved() {
        val target = copyOf("test.odt", "during.odt")
        val (fragment, pageView) = openForEditing(target)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() })
        val saved = fragment.lastDocument
        val handedOver = CountDownLatch(1)
        onMain { fragment.prepareSave { handedOver.countDown() } }
        Assert.assertTrue(handedOver.await(EDIT_MODE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
        composeText(pageView, "KEPTWORDLATERWORD")
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { shows(pageView, "LATERWORD") })
        onMain { fragment.save(uriOf(target)) }

        Assert.assertTrue(
            "the document goes on from what was saved",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                fragment.lastDocument.let { it != null && it !== saved } &&
                    shows(fragment.pageView, "LATERWORD")
            },
        )
        Assert.assertTrue(shows(fragment.pageView, "KEPTWORD"))
        Assert.assertFalse("only the first was saved", contentOf(target).contains("LATERWORD"))
        Assert.assertTrue(fragment.hasUnsavedEdits())
        Assert.assertFalse(requireNotNull(fragment.lastRequest).originChanged)
        val kept = checkpoints().list().single()
        Assert.assertEquals(uriOf(target), kept.uri)
        Assert.assertTrue(contentOf(kept.document).contains("LATERWORD"))

        onMain { fragment.prepareSave { fragment.save(uriOf(target)) } }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { isSaved(target, "LATERWORD") })
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { !fragment.hasUnsavedEdits() })
        Assert.assertTrue(contentOf(target).contains("KEPTWORD"))
        settleCheckpoints()
        Assert.assertTrue(checkpoints().list().isEmpty())
        target.delete()
    }

    /** A page that cannot tell what it has may have more than was saved. */
    @Test
    fun aPageThatDoesNotAnswerAfterASaveStaysUnsaved() {
        val target = copyOf("test.odt", "silent.odt")
        val (fragment, pageView) = openForEditing(target)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() })
        val saved = fragment.lastDocument
        val handedOver = CountDownLatch(1)
        onMain { fragment.prepareSave { handedOver.countDown() } }
        Assert.assertTrue(handedOver.await(EDIT_MODE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
        composeText(pageView, "KEPTWORDLATERWORD")
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { shows(pageView, "LATERWORD") })
        evaluateJavascript(pageView, "void (window.hidden = window.odr, window.odr = null)")
        onMain { fragment.save(uriOf(target)) }

        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { isSaved(target, "KEPTWORD") })
        SystemClock.sleep(SCROLL_SETTLE_MS * 2)
        Assert.assertSame("the page stays", saved, fragment.lastDocument)
        Assert.assertTrue(fragment.hasUnsavedEdits())

        evaluateJavascript(pageView, "void (window.odr = window.hidden)")
        Assert.assertTrue(shows(pageView, "LATERWORD"))
        onMain { fragment.prepareSave { fragment.save(uriOf(target)) } }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { isSaved(target, "LATERWORD") })
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { !fragment.hasUnsavedEdits() })
        target.delete()
    }

    @Test
    fun whatIsUndoneDuringASaveIsStillUnsaved() {
        val target = copyOf("test.odt", "undone.odt")
        val (fragment, pageView) = openForEditing(target)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() })
        val saved = fragment.lastDocument
        val handedOver = CountDownLatch(1)
        onMain { fragment.prepareSave { handedOver.countDown() } }
        Assert.assertTrue(handedOver.await(EDIT_MODE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                onMain { fragment.undo() }
                SystemClock.sleep(SCROLL_SETTLE_MS)
                !fragment.hasUnsavedEdits()
            }
        )
        onMain { fragment.save(uriOf(target)) }

        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                fragment.lastDocument.let { it != null && it !== saved } &&
                    shows(fragment.pageView, "simple test document")
            }
        )
        Assert.assertTrue(contentOf(target).contains("KEPTWORD"))
        Assert.assertFalse(shows(fragment.pageView, "KEPTWORD"))
        Assert.assertTrue(fragment.hasUnsavedEdits())
        target.delete()
    }

    @Test
    fun twoSavesAtOnceAreOne() {
        val target = copyOf("test.odt", "twice.odt")
        val (fragment, pageView) = openForEditing(target)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() })
        val saved = fragment.lastDocument
        onMain {
            repeat(2) { fragment.prepareSave { fragment.save(uriOf(target)) } }
        }

        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                fragment.lastDocument.let { it != null && it !== saved } &&
                    shows(fragment.pageView, "KEPTWORD")
            }
        )
        Assert.assertEquals(2, contentOf(target).split("KEPTWORD").size)
        Assert.assertFalse(fragment.hasUnsavedEdits())
        settleCheckpoints()
        Assert.assertTrue(checkpoints().list().isEmpty())
        target.delete()
    }

    @Test
    fun theKeyboardThreadGetsAnAnswerWhileTheMainThreadIsBusy() {
        val (_, pageView) = openForEditing("test.odt")
        placeCaret(pageView)

        val asked = Executors.newSingleThreadExecutor()
        try {
            onMain {
                val expected = pageView.onCheckIsTextEditor()
                val answer = asked.submit(Callable { pageView.onCheckIsTextEditor() })
                Assert.assertEquals(expected, answer.get(2, TimeUnit.SECONDS))
            }
        } finally {
            asked.shutdown()
        }
    }

    /** A new paragraph shifts what comes after it, in the file and not yet in the page. */
    @Test
    fun anEditAfterASavedParagraphGoesToItsPlace() {
        Assume.assumeTrue(Features.advancedEditing)
        val target = copyOf("style-various-1.docx", "later.docx")
        val (fragment, pageView) = openForEditing(target)
        placeCaret(pageView)
        Assert.assertTrue(
            pageAnswers(pageView, "document.execCommand('insertParagraph')") ||
                waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() }
        )
        val first = fragment.lastDocument
        onMain { fragment.prepareSave { fragment.save(uriOf(target)) } }
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                fragment.lastDocument.let { it != null && it !== first } &&
                    fragment.pageView?.let { pageAnswers(it, EDITABLE_AND_LOADED) } == true
            }
        )

        val page = requireNotNull(fragment.pageView)
        val words = "document.querySelectorAll('x-s')[40].textContent"
        val before = requireNotNull(evaluateJavascript(page, words)).trim('"')
        placeCaret(page)
        Assert.assertTrue(
            pageAnswers(
                page,
                "(function(){var run = document.querySelectorAll('x-s')[40];" +
                    "getSelection().collapse(run.firstChild, 0); return true;})()",
            )
        )
        composeText(page, "LATERWORD")
        val kept = awaitCheckpoint()
        Assert.assertTrue(contentOf(kept.document).contains("LATERWORD$before"))
        onMain { fragment.prepareSave { fragment.save(uriOf(target)) } }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { isSaved(target, "LATERWORD$before") })
        target.delete()
    }

    @Test
    fun aDocumentClosedWhileItLoadsLeavesNothing() {
        val activity = mainActivityActivityTestRule.activity
        onMain { activity.loadUri(uriOf(longDocument())) }
        onMain { activity.onBackPressedDispatcher.onBackPressed() }
        val fragment = loadDocument(activity, requireTestFile("dummy.pdf"))
        SystemClock.sleep(2000)

        Assert.assertEquals("dummy.pdf", fragment.lastDocument?.file?.filename)
        Assert.assertFalse(SnackbarHelper.isShowing())
        onView(withText(R.string.dialog_broken_file_title)).check(doesNotExist())
    }

    @Test
    fun aSaveThatFailsLeavesTheCheckpoint() {
        val document = grantedFormulaSheet("refuses-write/kept.ods")
        typeSevenIntoA1(document)
        val activity = mainActivityActivityTestRule.activity
        val fragment = requireNotNull(waitForDocumentFragment(activity, 10000))
        val kept = awaitCheckpoint()
        onMain { activity.onDocumentAction(DocumentActions.ACTION_SAVE) }

        assertShows(R.string.toast_error_save_failed)
        settleCheckpoints()
        Assert.assertTrue(fragment.hasUnsavedEdits())
        Assert.assertNotNull(checkpoints().read(kept.id))
    }

    /** The page went with its edits: what is written after that must not be a file without them. */
    @Test
    fun aRendererThatDiesLeavesTheCheckpoint() {
        val target = copyOf("test.odt", "died.odt")
        val (fragment, pageView) = openForEditing(target)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        awaitCheckpoint()
        onMain {
            pageView.destroy()
            fragment.prepareSave { fragment.save(uriOf(target)) }
            fragment.onPageFailed()
        }

        settleCheckpoints()
        Assert.assertFalse(contentOf(target).contains("KEPTWORD"))
        Assert.assertTrue(contentOf(checkpoints().list().single().document).contains("KEPTWORD"))
        // the question is over what is said about the failure
        awaitViewWithText(R.string.checkpoint_restore)
        onView(withText(R.string.checkpoint_restore)).inRoot(isDialog()).perform(tapWithoutTouch())
        onView(withId(R.id.dialog_broken_file_ok)).inRoot(isDialog()).perform(tapWithoutTouch())
        awaitDocumentWith("KEPTWORD")
        target.delete()
    }

    @Test
    fun aPdfWithoutAMarkIsNotKept() {
        val activity = mainActivityActivityTestRule.activity
        val fragment = loadDocument(activity, requireTestFile("dummy.pdf"))
        onMain { activity.onDocumentAction(DocumentActions.ACTION_EDIT) }
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                fragment.pageView?.let { pageAnswers(it, "!!(window.odr && odr.annotation)") } ==
                    true
            }
        )
        startAgain()
        settleCheckpoints()
        Assert.assertTrue(checkpoints().list().isEmpty())
    }

    /** The copy that is rendered again has the restored edits. */
    @Test
    fun discardedEditsStayAwayInAnotherLayout() {
        restoredWith("KEPTWORD")
        val activity = requireNotNull(resumedMainActivity())
        val fragment = requireNotNull(waitForDocumentFragment(activity, 10000))
        val margins = PaginationSetting.isEnabled(activity)
        val before = fragment.lastDocument
        try {
            onMain { activity.onDocumentAction(DocumentActions.ACTION_PAGE_MARGINS) }
            onView(withText(R.string.alert_discard_changes))
                .inRoot(isDialog())
                .perform(tapWithoutTouch())
            Assert.assertTrue(
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    fragment.lastDocument.let { it != null && it !== before }
                }
            )
            awaitDocumentWith("simple test document")
            Assert.assertFalse(shows(fragment.pageView, "KEPTWORD"))
            Assert.assertFalse(fragment.hasUnsavedEdits())
        } finally {
            PaginationSetting.setEnabled(activity, margins)
        }
    }

    @Test
    fun discardedEditsStayAwayInAnotherTheme() {
        restoredWith("KEPTWORD")
        val activity = requireNotNull(resumedMainActivity())
        onMain {
            requireNotNull(waitForDocumentFragmentNow(activity)).forgetDiscardedEdits()
        }
        recreate(activity)
        awaitDocumentWith("simple test document")
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                waitForDocumentFragmentNow(requireNotNull(resumedMainActivity()))?.pageView.let {
                    shows(it, "simple test document") && !shows(it, "KEPTWORD")
                }
            }
        )
    }

    private fun waitForDocumentFragmentNow(activity: MainActivity): DocumentFragment? =
        activity.supportFragmentManager.findFragmentByTag("document_fragment") as DocumentFragment?

    /** The question covers the restored edits too: the newer ones were made on top of them. */
    @Test
    fun discardingNewerEditsOpensTheOriginal() {
        val restored = restoredWith("FIRSTWORD")
        placeCaret(restored)
        composeText(restored, "SECONDWORD")
        recreate(requireNotNull(resumedMainActivity()))
        awaitViewWithText(R.string.checkpoint_restore)
        // an answer it needs: the next edit would replace the newer checkpoint
        pressBack()
        onView(withText(R.string.alert_discard_changes))
            .inRoot(isDialog())
            .perform(tapWithoutTouch())

        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                val fragment = waitForDocumentFragmentNow(requireNotNull(resumedMainActivity()))
                fragment?.hasUnsavedEdits() == false &&
                    shows(fragment.pageView, "simple test document") &&
                    !shows(fragment.pageView, "FIRSTWORD")
            }
        )
        settleCheckpoints()
        Assert.assertTrue(checkpoints().list().isEmpty())
    }

    /** Never as if the user's file were broken. */
    @Test
    fun aCheckpointThatCannotBeReadIsSaid() {
        val (_, pageView) = openForEditing("test.odt")
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        val kept = awaitCheckpoint()
        startAgain()
        settleCheckpoints()
        checkpoints().list().single().document.let {
            it.writeBytes(it.readBytes().copyOf(it.length().toInt() / 2))
        }
        restoreFromDialog()

        assertShows(R.string.checkpoint_gone)
        onView(withText(R.string.dialog_broken_file_title)).check(doesNotExist())
        Assert.assertNotNull(checkpoints().read(kept.id))
    }

    @Test
    fun aDocumentWithoutItsOriginalIsRestored() {
        val original = copyOf("test.odt", "missing.odt")
        val (_, pageView) = openForEditing(original)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        awaitCheckpoint()
        startAgain()
        original.delete()
        restoreFromDialog()

        val request = requireNotNull(awaitDocumentWith("KEPTWORD").lastRequest)
        Assert.assertTrue("Save asks for a place", request.originMissing)
        Assert.assertFalse(request.originChanged)
        Assert.assertFalse(SnackbarHelper.isShowing())
    }

    @Test
    fun aCheckpointInUseStays() {
        restoredWith("KEPTWORD")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val kept = checkpoints().list().single()
        val description = File(kept.document.parentFile, "checkpoint.json")
        description.writeText(JSONObject(description.readText()).put("time", 1L).toString())
        onMain {
            Checkpoints.expire(context)
            // as another window would, which has offered it before
            Checkpoints.delete(context, kept.id)
        }
        settleCheckpoints()
        Assert.assertNotNull(checkpoints().read(kept.id))
    }

    @Test
    fun anotherFileLeavesTheFirstOneOpenWithItsEdits() {
        val activity = mainActivityActivityTestRule.activity
        val (first, pageView) = openForEditing("test.odt")
        val id = requireNotNull(first.openId)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        // at once: no checkpoint is due yet
        openNext("style-various-1.docx")

        val documents = openDocuments()
        Assert.assertEquals(
            listOf("test.odt", "style-various-1.docx"),
            documents.map { it.file.filename },
        )
        Assert.assertTrue("the first has unsaved edits", documents[0].hasUnsavedEdits)
        Assert.assertFalse(documents[1].hasUnsavedEdits)
        Assert.assertFalse("the edit mode ends", requireNotNull(documentFragment()).isEditing())

        onMain { activity.showOpenDocument(id) }
        val back = awaitDocumentWith("KEPTWORD")
        Assert.assertTrue(back.hasUnsavedEdits())
        Assert.assertTrue("goes on being edited", awaitEditingTools())

        // opened again it is shown, not opened twice
        openNext("style-various-1.docx")
        onMain { activity.loadUri(uriOf(requireTestFile("test.odt"))) }
        awaitDocumentWith("KEPTWORD")
        Assert.assertEquals(2, openDocuments().size)
    }

    @Test
    fun closingAnOpenDocumentWithEditsAsks() {
        val activity = mainActivityActivityTestRule.activity
        val (first, pageView) = openForEditing("test.odt")
        val id = requireNotNull(first.openId)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        openNext("style-various-1.docx")

        onMain { activity.closeOpenDocument(id) }
        awaitViewWithText(R.string.alert_unsaved_changes)
        Assert.assertEquals("not closed before the answer", 2, openDocuments().size)
        onView(withText(R.string.alert_discard_changes))
            .inRoot(isDialog())
            .perform(tapWithoutTouch())

        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { openDocuments().size == 1 })
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { checkpoints().list().isEmpty() })
        Assert.assertEquals(
            "style-various-1.docx",
            documentFragment()?.lastDocument?.file?.filename,
        )
    }

    @Test
    fun closingTheShownDocumentShowsTheOneBefore() {
        val activity = mainActivityActivityTestRule.activity
        loadDocument(activity, requireTestFile("test.odt"))
        openNext("style-various-1.docx")

        val shown = requireNotNull(documentFragment()?.openId)
        onMain { activity.closeOpenDocument(shown) }
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                documentFragment()?.lastDocument?.file?.filename == "test.odt"
            }
        )
        Assert.assertEquals(1, openDocuments().size)
    }

    @Test
    fun backClosesTheShownDocumentAndLeavesTheOthersOpen() {
        val activity = mainActivityActivityTestRule.activity
        loadDocument(activity, requireTestFile("test.odt"))
        openNext("style-various-1.docx")

        onMain { activity.onBackPressedDispatcher.onBackPressed() }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { documentFragment() == null })
        Assert.assertEquals(listOf("test.odt"), openDocuments().map { it.file.filename })

        awaitViewWithText(R.string.open_document_state)
        onView(withText(R.string.open_document_state)).tapUntil { documentFragment() != null }
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                documentFragment()?.lastDocument?.file?.filename == "test.odt"
            }
        )
    }

    @Test
    fun theOpenDocumentsAreListed() {
        val activity = mainActivityActivityTestRule.activity
        loadDocument(activity, requireTestFile("test.odt"))
        onView(withId(R.id.document_actions_open)).check(matches(not(isDisplayed())))
        onView(withId(R.id.open_document_tabs)).check(matches(not(isDisplayed())))
        openNext("style-various-1.docx")

        if (activity.isWide) {
            onView(withId(R.id.open_document_tabs)).check(matches(isDisplayed()))
            onView(allOf(withId(R.id.document_tab_name), withText("test.odt"))).tapUntil {
                documentFragment()?.lastDocument?.file?.filename != "style-various-1.docx"
            }
        } else {
            onView(withId(R.id.open_document_tabs)).check(matches(not(isDisplayed())))
            // a slow tap turns into a long press, which goes to the document before
            onView(withId(R.id.document_actions_open)).tapUntil {
                holds { onView(withText(R.string.open_documents)).check(matches(isDisplayed())) }
            }
            onView(allOf(withId(R.id.landing_tile_name), withText("test.odt"))).tapUntil {
                documentFragment()?.lastDocument?.file?.filename != "style-various-1.docx"
            }
        }
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                documentFragment()?.lastDocument?.file?.filename == "test.odt"
            }
        )
    }

    @Test
    fun aMouseOverATabBringsUpItsCross() {
        val activity = mainActivityActivityTestRule.activity
        Assume.assumeTrue(activity.isWide)
        loadDocument(activity, requireTestFile("test.odt"))
        openNext("style-various-1.docx")
        val tabs = activity.findViewById<ViewGroup>(R.id.open_document_tabs)
        fun hidden(): View? =
            tabs.children.firstOrNull {
                it.findViewById<TextView>(R.id.document_tab_name)?.text == "test.odt"
            }
        fun crossShows(): Boolean {
            var shows = false
            onMain {
                shows = hidden()?.findViewById<View>(R.id.document_tab_close)?.isShown == true
            }
            return shows
        }
        fun hover(action: Int, view: View, x: Float) {
            val at = IntArray(2)
            view.getLocationOnScreen(at)
            val now = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(now, now, action, at[0] + x, at[1] + view.height / 2f, 0)
            event.source = InputDevice.SOURCE_MOUSE
            InstrumentationRegistry.getInstrumentation().uiAutomation.injectInputEvent(event, true)
            event.recycle()
        }
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { hidden()?.let { it.width > 0 && it.isShown } == true }
        )
        val tab = requireNotNull(hidden())
        Assert.assertFalse(crossShows())

        hover(MotionEvent.ACTION_HOVER_ENTER, tab, 20f)
        hover(MotionEvent.ACTION_HOVER_MOVE, tab, 21f)
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { crossShows() })

        val onCross = tab.width - 10f
        hover(MotionEvent.ACTION_HOVER_MOVE, tab, onCross)
        hover(MotionEvent.ACTION_HOVER_MOVE, tab, onCross - 1)
        SystemClock.sleep(200)
        Assert.assertTrue("it stays under the pointer", crossShows())

        hover(MotionEvent.ACTION_HOVER_MOVE, activity.findViewById(R.id.document_container), 50f)
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { !crossShows() })
    }

    /** The page tells of a cell only once it is left. */
    @Test
    fun closingTheShownDocumentAsksAboutAnOpenCell() {
        val activity = mainActivityActivityTestRule.activity
        loadDocument(activity, requireTestFile("test.odt"))
        openNext("spreadsheet-test.ods")
        val id = requireNotNull(documentFragment()?.openId)
        val page = requireNotNull(documentFragment()?.pageView)
        onMain { activity.onDocumentAction(DocumentActions.ACTION_EDIT) }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(page, EDITABLE_AND_LOADED) })
        evaluateJavascript(
            page,
            "odr.sheet.cellAt(0, 0).dispatchEvent(new MouseEvent('dblclick', {bubbles: true}))",
        )
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(
                    page,
                    "(function(){var e = document.querySelector('.odr-sheet-editor');" +
                        "if (!e) return false; e.value = 'CELLWORD';" +
                        "e.dispatchEvent(new Event('input', {bubbles: true})); return true;})()",
                )
            }
        )
        Assert.assertEquals(false, documentFragment()?.hasUnsavedEdits())

        onMain { activity.closeOpenDocument(id) }
        assertShows(R.string.alert_unsaved_changes)
        Assert.assertEquals(2, openDocuments().size)
        onView(withText(R.string.alert_discard_changes))
            .inRoot(isDialog())
            .perform(tapWithoutTouch())

        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { openDocuments().size == 1 })
        settleCheckpoints()
        Assert.assertTrue(checkpoints().list().isEmpty())
    }

    @Test
    fun aHiddenDocumentIsSavedFromTheQuestion() {
        val activity = mainActivityActivityTestRule.activity
        val target = File.createTempFile("saved", ".odt", activity.cacheDir)
        respondToCreateDocumentWith(target)
        val (first, pageView) = openForEditing("test.odt")
        val id = requireNotNull(first.openId)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        openNext("style-various-1.docx")

        onMain { activity.closeOpenDocument(id) }
        assertShows(R.string.alert_unsaved_changes)
        onView(withText(R.string.action_edit_save)).inRoot(isDialog()).perform(tapWithoutTouch())

        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { target.length() > 0 })
        Assert.assertTrue(contentOf(target).contains("KEPTWORD"))
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { !documentFragment()!!.hasUnsavedEdits() })
    }

    @Test
    fun aCopyOfTheOtherHalfIsOfThatHalf() {
        val activity = mainActivityActivityTestRule.activity
        Assume.assumeTrue(activity.resources.configuration.screenWidthDp >= 800)
        val target = File.createTempFile("copy", ".odt", activity.cacheDir)
        respondToCreateDocumentWith(target)
        val original = copyOf("test.odt", "changing.odt")
        val (_, firstPage) = openForEditing(original)
        placeCaret(firstPage)
        composeText(firstPage, "FIRSTWORD")
        openNext("style-various-1.docx")
        requireTestFile("style-various-1.docx").copyTo(original, overwrite = true)
        onMain { activity.onDocumentAction(DocumentActions.ACTION_EDIT) }
        val page = requireNotNull(documentFragment()?.pageView)
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(page, EDITABLE_AND_LOADED) })
        placeCaret(page)
        composeText(page, "FOCUSWORD")
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { documentFragment()?.hasUnsavedEdits() == true }
        )

        toggleSideBySide()
        awaitViewWithText(R.string.action_save_copy)
        onView(withText(R.string.action_save_copy)).perform(click())

        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { target.length() > 0 })
        Assert.assertTrue(contentOf(target).contains("FIRSTWORD"))
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { secondFragment()?.hasUnsavedEdits() == false }
        )
        Assert.assertEquals(true, documentFragment()?.hasUnsavedEdits())
        Assert.assertTrue(shows(documentFragment()?.pageView, "FOCUSWORD"))
    }

    /** The document that makes room is the one that was left, wherever the focus went since. */
    @Test
    fun aFocusThatMovesOnDoesNotCostTheOtherHalfItsEdits() {
        val activity = mainActivityActivityTestRule.activity
        Assume.assumeTrue(activity.resources.configuration.screenWidthDp >= 800)
        val (_, firstPage) = openForEditing("test.odt")
        placeCaret(firstPage)
        composeText(firstPage, "KEPTWORD")
        openNext("style-various-1.docx")
        toggleSideBySide()
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { shows(secondFragment()?.pageView, "KEPTWORD") }
        )
        val edited = requireNotNull(secondFragment()?.openId)
        // leaving takes its time only where the page has to be asked
        onMain { activity.onDocumentAction(DocumentActions.ACTION_EDIT) }
        Assert.assertEquals(true, documentFragment()?.isEditing())

        onMain {
            activity.loadUri(uriOf(requireTestFile("spreadsheet-test.ods")))
            // on screen already, so this only takes the focus there
            activity.loadUri(uriOf(requireTestFile("test.odt")))
        }

        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                documentFragment()?.lastDocument?.file?.filename == "spreadsheet-test.ods"
            }
        )
        Assert.assertEquals(edited, secondFragment()?.openId)
        Assert.assertTrue(shows(secondFragment()?.pageView, "KEPTWORD"))
    }

    @Test
    fun closingADocumentLeavesTheOneOfAnotherWindowThere() {
        val activity = mainActivityActivityTestRule.activity
        loadDocument(activity, requireTestFile("test.odt"))
        val elsewhere = requireNotNull(documentFragment()?.openId)
        openNext("style-various-1.docx")
        val closed = requireNotNull(documentFragment()?.openId)
        val wasAsked = AtomicReference(false)
        val other =
            object : OpenDocuments.Window {
                override fun handOver(id: String, discard: Boolean, onLeft: (Boolean) -> Unit) {
                    wasAsked.set(true)
                    onLeft(false)
                }
            }
        onMain { requireNotNull(OpenDocuments.byId(activity, elsewhere)).window = other }

        onMain { activity.closeOpenDocument(closed) }

        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { documentFragment() == null })
        Assert.assertFalse(wasAsked.get())
        Assert.assertEquals(listOf(elsewhere), openDocuments().map { it.id })
        onView(withId(R.id.landing_list)).check(matches(isDisplayed()))
    }

    @Test
    fun aFailureOfOneHalfLeavesTheOther() {
        val activity = mainActivityActivityTestRule.activity
        Assume.assumeTrue(activity.resources.configuration.screenWidthDp >= 800)
        val (_, firstPage) = openForEditing("test.odt")
        placeCaret(firstPage)
        composeText(firstPage, "KEPTWORD")
        openNext("style-various-1.docx")
        toggleSideBySide()
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { shows(secondFragment()?.pageView, "KEPTWORD") }
        )

        val other = requireNotNull(secondFragment())
        onMain { other.onPageFailed() }

        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { secondFragment() == null })
        Assert.assertEquals(
            "style-various-1.docx",
            documentFragment()?.lastDocument?.file?.filename,
        )
        // the failed one waits in the list with its edits
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                openDocuments().first { it.file.filename == "test.odt" }.checkpoint != null
            }
        )
    }

    @Test
    fun anotherDocumentWaitsForTheSaveUnderWay() {
        val activity = mainActivityActivityTestRule.activity
        val target = copyOf("test.odt", "saved-switch.odt")
        val (first, pageView) = openForEditing(target)
        val id = requireNotNull(first.openId)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        awaitCheckpoint()

        onMain {
            first.prepareSave {
                first.save(uriOf(target))
                activity.loadUri(uriOf(requireTestFile("style-various-1.docx")))
            }
        }

        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                documentFragment()?.lastDocument?.file?.filename == "style-various-1.docx"
            }
        )
        Assert.assertTrue(contentOf(target).contains("KEPTWORD"))
        Assert.assertFalse(openDocuments().first { it.id == id }.hasUnsavedEdits)
        settleCheckpoints()
        Assert.assertTrue(checkpoints().list().isEmpty())

        onMain { activity.showOpenDocument(id) }
        val back = awaitDocumentWith("KEPTWORD")
        Assert.assertFalse(back.hasUnsavedEdits())
        Assert.assertFalse(back.isApartFromOriginal)
    }

    @Test
    fun aCancelledPasswordIsAskedForAgain() {
        val activity = mainActivityActivityTestRule.activity
        respondToOpenDocumentWith(requireTestFile("password-test.odt"))
        openDocumentThroughPicker()
        onView(withClassName(equalTo("android.widget.EditText"))).perform(replaceText("passwort"))
        onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(tapWithoutTouch())
        awaitDocumentWith("")
        val id = requireNotNull(documentFragment()?.openId)
        openNext("test.odt")

        // as after a new start, which knows no password
        val open = openDocuments().first { it.id == id }
        onMain {
            open.password = null
            activity.showOpenDocument(id)
        }
        assertShows(R.string.toast_error_password_protected)
        onView(withId(android.R.id.button2)).inRoot(isDialog()).perform(tapWithoutTouch())
        Assert.assertTrue(waitFor(DIALOG_TIMEOUT_MS) { activity.hasWindowFocus() })

        onMain { activity.showOpenDocument(id) }
        assertShows(R.string.toast_error_password_protected)
        onView(withClassName(equalTo("android.widget.EditText"))).perform(replaceText("passwort"))
        onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(tapWithoutTouch())
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                documentFragment()?.lastDocument?.file?.filename == "password-test.odt"
            }
        )
    }

    @Test
    fun aSignatureForOneDocumentIsNotOfferedInAnother() {
        val activity = mainActivityActivityTestRule.activity
        openPdfForMarking()
        val signed = requireNotNull(documentFragment()?.openId)
        openDocuments().first { it.id == signed }.signature = JSONArray("[[0.1,0.5,0.9,0.5]]")

        val other = File(activity.cacheDir, "other.pdf")
        requireTestFile("dummy.pdf").copyTo(other, overwrite = true)
        try {
            onMain { activity.loadUri(uriOf(other)) }
            Assert.assertTrue(
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    documentFragment()?.lastDocument?.file?.filename == "other.pdf"
                }
            )
            waitForDocumentActions()
            onMain { activity.onDocumentAction(DocumentActions.ACTION_EDIT) }
            Assert.assertTrue("the strip should come up", awaitEditingTools())

            val tools = activity.findViewById<EditingTools>(R.id.editing_tools)
            onMain { tools.listener?.onSignatureTool(drawNew = false) }

            // the pad, as there is no signature for this one
            assertShows(R.string.signature_draw)
        } finally {
            other.delete()
        }
    }

    @Test
    fun thePasswordIsAskedForAgainAfterARecreation() {
        val activity = mainActivityActivityTestRule.activity
        onMain { activity.loadUri(uriOf(requireTestFile("password-test.odt"))) }
        assertShows(R.string.toast_error_password_protected)

        requireNotNull(recreate(activity))

        assertShows(R.string.toast_error_password_protected)
        onView(withClassName(equalTo("android.widget.EditText"))).perform(replaceText("passwort"))
        onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(tapWithoutTouch())
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                documentFragment()?.lastDocument?.file?.filename == "password-test.odt"
            }
        )
    }

    @Test
    fun bothHalvesAreAskedAboutBeforeEitherIsGivenUp() {
        val activity = mainActivityActivityTestRule.activity
        Assume.assumeTrue(activity.resources.configuration.screenWidthDp >= 800)
        val (_, firstPage) = openForEditing("test.odt")
        placeCaret(firstPage)
        composeText(firstPage, "KEPTWORD")
        openNext("style-various-1.docx")
        onMain { activity.onDocumentAction(DocumentActions.ACTION_EDIT) }
        val page = requireNotNull(documentFragment()?.pageView)
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(page, EDITABLE_AND_LOADED) })
        placeCaret(page)
        composeText(page, "FOCUSWORD")
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { documentFragment()?.hasUnsavedEdits() == true }
        )
        toggleSideBySide()
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { shows(secondFragment()?.pageView, "KEPTWORD") }
        )

        onMain { activity.onDocumentAction(DocumentActions.ACTION_NIGHT_MODE) }
        for (answer in listOf(android.R.id.button2, android.R.id.button3)) {
            assertShows(R.string.alert_unsaved_changes)
            onView(withId(answer)).inRoot(isDialog()).perform(tapWithoutTouch())
        }

        Assert.assertTrue(waitFor(DIALOG_TIMEOUT_MS) { activity.hasWindowFocus() })
        Assert.assertEquals(true, documentFragment()?.hasUnsavedEdits())
        Assert.assertEquals(true, secondFragment()?.hasUnsavedEdits())
    }

    @Test
    fun aPdfLeftWithoutAMarkIsNotUnsaved() {
        val id = requireNotNull(openPdfForMarking().openId)
        openNext("test.odt")

        Assert.assertFalse(openDocuments().first { it.id == id }.hasUnsavedEdits)
        settleCheckpoints()
        Assert.assertTrue(checkpoints().list().isEmpty())
    }

    @Test
    fun aShownDocumentWithEditsSaysThatItsOriginalChanged() {
        val activity = mainActivityActivityTestRule.activity
        val original = copyOf("test.odt", "changing.odt")
        val (_, pageView) = openForEditing(original)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { documentFragment()?.hasUnsavedEdits() == true }
        )
        requireTestFile("style-various-1.docx").copyTo(original, overwrite = true)

        onMain { activity.loadUri(uriOf(original)) }

        assertSaysThatTheOriginalChanged(original.name)
        Assert.assertTrue(shows(documentFragment()?.pageView, "KEPTWORD"))
        Assert.assertTrue("a save asks where to", documentFragment()!!.isApartFromOriginal)
    }

    @Test
    fun aCheckpointThatCannotBeOpenedLeavesTheDocument() {
        val activity = mainActivityActivityTestRule.activity
        val (first, pageView) = openForEditing("test.odt")
        val id = requireNotNull(first.openId)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        openNext("style-various-1.docx")
        settleCheckpoints()
        val kept = checkpoints().list().first().document
        kept.writeBytes(kept.readBytes().copyOf(200))

        onMain { activity.showOpenDocument(id) }

        assertShows(R.string.checkpoint_gone)
        val back = awaitDocumentWith("simple test document")
        Assert.assertFalse(shows(back.pageView, "KEPTWORD"))
        Assert.assertFalse(back.hasUnsavedEdits())
    }

    @Test
    fun onlyDocumentsWithoutEditsCloseThemselves() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = IdentifiedFile(Uri.EMPTY, "a.odt", null, "odt")
        val long = System.currentTimeMillis() - OpenDocuments.MAX_UNSEEN_MS - 1
        onMain {
            OpenDocuments.add(context, OpenDocument(Uri.parse("a:1"), false, file, seen = long))
            OpenDocuments.add(
                context,
                OpenDocument(Uri.parse("a:2"), false, file, seen = long, checkpoint = "kept"),
            )
            OpenDocuments.add(context, OpenDocument(Uri.parse("a:3"), false, file))
            OpenDocuments.expire(context, System.currentTimeMillis())
        }
        Assert.assertEquals(listOf("a:2", "a:3"), openDocuments().map { it.uri.toString() })
    }

    @Test
    fun twoDocumentsShowSideBySide() {
        val activity = mainActivityActivityTestRule.activity
        Assume.assumeTrue(activity.resources.configuration.screenWidthDp >= 800)

        val (first, pageView) = openForEditing("test.odt")
        val firstId = requireNotNull(first.openId)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        openNext("style-various-1.docx")
        toggleSideBySide()

        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                activity.shownIds.size == 2 && secondFragment() != null
            }
        )
        val left = requireNotNull(documentFragment())
        val right = requireNotNull(secondFragment())
        Assert.assertTrue(
            "the other half has the edits",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                right.lastDocument != null &&
                    pageAnswers(
                        requireNotNull(right.pageView),
                        "document.body.textContent.includes('KEPTWORD')",
                    )
            },
        )
        Assert.assertTrue(activity.isFocused(left))
        Assert.assertFalse(right.isEditing())
        Assert.assertTrue(
            "the first is still served",
            pageAnswers(requireNotNull(left.pageView), "document.body.textContent.length > 0"),
        )

        // a touch brings the bar over, and the edit mode the document was left in
        onView(withId(R.id.document_half_second)).perform(click())
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { activity.isFocused(right) })
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { right.isEditing() })
        onView(withId(R.id.document_half_first)).perform(click())
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { activity.isFocused(left) })
        Assert.assertFalse(right.isEditing())
        Assert.assertTrue("nothing is lost on the way", right.hasUnsavedEdits())

        toggleSideBySide()
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { secondFragment() == null })
        val open = openDocuments().first { it.id == firstId }
        Assert.assertTrue("it lives as its checkpoint", open.checkpoint != null)
    }

    @Test
    fun bothHalvesKeepTheirEditsAsTheScreenIsMadeAnew() {
        val activity = mainActivityActivityTestRule.activity
        Assume.assumeTrue(activity.resources.configuration.screenWidthDp >= 800)

        val (_, firstPage) = openForEditing("test.odt")
        placeCaret(firstPage)
        composeText(firstPage, "FIRSTWORD")
        openNext("style-various-1.docx")
        toggleSideBySide()
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { secondFragment()?.lastDocument != null })
        onView(withId(R.id.document_half_second)).perform(click())
        val otherPage = requireNotNull(secondFragment()?.pageView)
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(otherPage, EDITABLE_AND_LOADED) }
        )
        placeCaret(otherPage)
        composeText(otherPage, "THIRDWORD")
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(otherPage, "document.body.textContent.includes('THIRDWORD')")
            }
        )
        onView(withId(R.id.document_half_first)).perform(click())
        onMain { activity.onDocumentAction(DocumentActions.ACTION_EDIT) }
        val secondPage = requireNotNull(documentFragment()?.pageView)
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(secondPage, EDITABLE_AND_LOADED) }
        )
        placeCaret(secondPage)
        composeText(secondPage, "SECONDWORD")
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { documentFragment()?.hasUnsavedEdits() == true }
        )

        recreate(activity)
        fun shows(fragment: DocumentFragment?, word: String) =
            fragment?.pageView?.let {
                pageAnswers(it, "document.body.textContent.includes('$word')")
            } == true
        // one question after the other
        Assert.assertTrue(
            waitFor(2 * EDIT_MODE_TIMEOUT_MS) {
                val areRestored =
                    shows(documentFragment(), "SECONDWORD") && shows(secondFragment(), "THIRDWORD")
                if (!areRestored) {
                    holds {
                        onView(withText(R.string.checkpoint_restore))
                            .inRoot(isDialog())
                            .perform(click())
                    }
                }
                areRestored
            }
        )
        Assert.assertEquals(2, openDocuments().size)
    }

    @Test
    fun aChangedOriginalIsNoticedOnTheWayBack() {
        val activity = mainActivityActivityTestRule.activity
        val original = File(requireTestFile("test.odt").parentFile, "changing.odt")
        requireTestFile("test.odt").copyTo(original, overwrite = true)
        val (first, pageView) = openForEditing(original)
        val id = requireNotNull(first.openId)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")

        openNext("dummy.pdf")
        onMain { activity.showOpenDocument(id) }
        val back = awaitDocumentWith("KEPTWORD")
        Assert.assertFalse(requireNotNull(back.lastRequest).originChanged)

        openNext("dummy.pdf")
        requireTestFile("style-various-1.docx").copyTo(original, overwrite = true)
        onMain { activity.showOpenDocument(id) }
        val again = awaitDocumentWith("KEPTWORD")
        Assert.assertTrue(
            "a save would overwrite the newer file",
            requireNotNull(again.lastRequest).originChanged,
        )
        assertSaysThatTheOriginalChanged(original.name)
        original.delete()
    }

    @Test
    fun aChangedOriginalIsLoadedAgainWhereNothingWasEdited() {
        val activity = mainActivityActivityTestRule.activity
        val original = File(requireTestFile("test.odt").parentFile, "changing.odt")
        requireTestFile("test.odt").copyTo(original, overwrite = true)
        val id = requireNotNull(loadDocument(activity, original).openId)

        openNext("dummy.pdf")
        requireTestFile("style-various-1.docx").copyTo(original, overwrite = true)
        onMain { activity.showOpenDocument(id) }
        awaitDocumentWith("Table of Contents")

        // what cannot be read leaves the copy there is
        openNext("dummy.pdf")
        original.delete()
        onMain { activity.showOpenDocument(id) }
        awaitDocumentWith("Table of Contents")

        openNext("dummy.pdf")
        val bytes = requireTestFile("test.odt").readBytes()
        original.writeBytes(bytes.copyOf(bytes.size / 2))
        onMain { activity.showOpenDocument(id) }
        val back = awaitDocumentWith("Table of Contents")
        Assert.assertTrue(requireNotNull(back.lastRequest).originChanged)
        original.delete()
    }

    /** As the file manager does with a file that was changed meanwhile. */
    @Test
    fun aShownDocumentIsReadAgainWhenItIsOpenedAgain() {
        val activity = mainActivityActivityTestRule.activity
        val original = File(requireTestFile("test.odt").parentFile, "changing.odt")
        requireTestFile("test.odt").copyTo(original, overwrite = true)
        loadDocument(activity, original)

        requireTestFile("style-various-1.docx").copyTo(original, overwrite = true)
        onMain { activity.loadUri(uriOf(original)) }
        awaitDocumentWith("Table of Contents")
        Assert.assertEquals(1, openDocuments().size)
        original.delete()
    }

    /** Where the provider tells when a file changed, one look at that is enough. */
    @Test
    fun anUnchangedOriginalIsNotReadAgain() {
        val activity = mainActivityActivityTestRule.activity
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val authority =
            InstrumentationRegistry.getInstrumentation().context.packageName + ".uploadonclose"
        val control = Uri.parse("content://$authority.control")
        val uri = Uri.parse("content://$authority/plain/dated.odt")
        fun call(method: String, arg: String?, extras: Bundle?) =
            requireNotNull(context.contentResolver.call(control, method, arg, extras))
        fun put(name: String) =
            call(
                UploadOnCloseProvider.METHOD_PUT,
                "dated.odt",
                Bundle().apply {
                    putByteArray(
                        UploadOnCloseProvider.EXTRA_BYTES,
                        requireTestFile(name).readBytes(),
                    )
                },
            )
        fun reads() =
            call(UploadOnCloseProvider.METHOD_READS, null, null)
                .getInt(UploadOnCloseProvider.EXTRA_RESULT)

        put("test.odt")
        call(
            UploadOnCloseProvider.METHOD_GRANT,
            uri.toString(),
            Bundle().apply { putString(UploadOnCloseProvider.EXTRA_PACKAGE, context.packageName) },
        )
        onMain { activity.loadUri(uri) }
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { documentFragment()?.lastDocument != null }
        )
        val id = requireNotNull(documentFragment()?.openId)

        openNext("dummy.pdf")
        val before = reads()
        onMain { activity.showOpenDocument(id) }
        awaitDocumentWith("simple test document")
        Assert.assertEquals(before, reads())

        openNext("dummy.pdf")
        put("style-various-1.docx")
        onMain { activity.showOpenDocument(id) }
        awaitDocumentWith("Table of Contents")
    }

    @Test
    fun anEditModeWithoutEditsLeavesNothingUnsaved() {
        openForEditing("test.odt")
        startAgain()

        Assert.assertTrue(
            "the window is gone",
            waitFor(EDIT_MODE_TIMEOUT_MS) { openDocuments().all { it.window == null } },
        )
        val settled = CountDownLatch(1)
        onMain { Checkpoints.settle { settled.countDown() } }
        Assert.assertTrue(settled.await(EDIT_MODE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
        Assert.assertFalse(openDocuments().single().hasUnsavedEdits)
    }

    @Test
    fun aCheckpointThatIsGoneIsTold() {
        val activity = mainActivityActivityTestRule.activity
        val (first, pageView) = openForEditing("test.odt")
        val id = requireNotNull(first.openId)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        openNext("dummy.pdf")

        checkpoints().clear()
        onMain { activity.showOpenDocument(id) }
        awaitDocumentWith("simple test document")
        assertShows(R.string.checkpoint_gone)
        Assert.assertFalse(openDocuments().first { it.id == id }.hasUnsavedEdits)
    }

    private fun openDocuments(): List<OpenDocument> {
        val documents = AtomicReference<List<OpenDocument>>(emptyList())
        onMain {
            documents.set(
                OpenDocuments.all(InstrumentationRegistry.getInstrumentation().targetContext)
            )
        }

        return documents.get()
    }

    private fun documentFragment() = fragmentWithTag("document_fragment")

    /** The picker for a new document answers with [target]. */
    private fun respondToCreateDocumentWith(target: File) {
        Intents.intending(hasAction(Intent.ACTION_CREATE_DOCUMENT))
            .respondWith(
                Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uriOf(target)))
            )
    }

    /** Not by a touch, which a slow device turns into a long press. The edit bar has tabs too. */
    private fun toggleSideBySide() {
        onView(allOf(withId(R.id.document_side_by_side), isDisplayed())).perform(tapWithoutTouch())
    }

    private fun secondFragment() = fragmentWithTag("second_document_fragment")

    private fun fragmentWithTag(tag: String): DocumentFragment? =
        resumedMainActivity()?.supportFragmentManager?.findFragmentByTag(tag) as DocumentFragment?

    /** Opens [name] while another document is on screen. */
    private fun openNext(name: String) {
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

    @Test
    fun theCheckpointOfAPasswordFileIsEncrypted() {
        val activity = mainActivityActivityTestRule.activity
        val fragment = loadDocument(activity, requireTestFile("test.odt"))
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            fragment.loadUri(
                uriOf(requireTestFile("password-test.odt")),
                persistentUri = false,
                password = "passwort",
            )
        }
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                fragment.lastDocument?.file?.filename == "password-test.odt"
            }
        )
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            activity.onDocumentAction(DocumentActions.ACTION_EDIT)
        }
        val pageView = requireNotNull(fragment.pageView)
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, EDITABLE_AND_LOADED) }
        )
        placeCaret(pageView)
        composeText(pageView, "SECRETWORD")
        val kept = awaitCheckpoint()

        Assert.assertTrue(kept.encrypted)
        Odr.open(kept.document.path).use { Assert.assertTrue(it.passwordEncrypted()) }
        Assert.assertTrue(contentOf(kept.document, "passwort").contains("SECRETWORD"))

        // edits that cannot be applied would be left as text, were it not for the password
        Assert.assertNotNull(keepPayload(kept, fragment, UNREADABLE).error)
        val folder = requireNotNull(kept.document.parentFile)
        Assert.assertEquals(
            listOf("checkpoint.json", kept.document.name).sorted(),
            folder.list().orEmpty().sorted(),
        )

        val wide = "SECRETWORD".toCharArray().joinToString(0.toChar().toString())
        val clear =
            activity.dataDir
                .walk()
                .filter { it.isFile }
                .filter {
                    val content = it.readBytes().toString(Charsets.ISO_8859_1)
                    content.contains("SECRETWORD") || content.contains(wide)
                }
        Assert.assertEquals(emptyList<File>(), clear.toList())
    }

    @Test
    fun editsThatCannotBeAppliedLeaveTheLastCheckpoint() {
        val (fragment, pageView) = openForEditing("test.odt")
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        val kept = awaitCheckpoint()

        Assert.assertNotNull("it should be told", keepPayload(kept, fragment, UNREADABLE).error)
        Assert.assertEquals(kept.time, requireNotNull(checkpoints().read(kept.id)).time)
        Assert.assertTrue(contentOf(kept.document).contains("KEPTWORD"))
        Assert.assertTrue(File(kept.document.parentFile, "payload.json").isFile)
    }

    /** One refused edit must not end the protection of all the others. */
    @Test
    fun aRefusedEditLeavesTheOthersInTheCheckpoint() {
        val (fragment, pageView) = openForEditing("test.odt")
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        val kept = awaitCheckpoint()
        settleCheckpoints()

        val payload = AtomicReference<String?>()
        onMain {
            pageView.requestEditPayload(requireNotNull(fragment.lastDocument).editing) {
                payload.set(it)
            }
        }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { payload.get() != null })
        val edits = JSONObject(requireNotNull(payload.get()))
        edits
            .getJSONArray("ops")
            .put(
                JSONObject(
                    """{"op":"setTextStyle","id":99999999,"from":{"bold":false},"style":{"bold":true}}"""
                )
            )

        Assert.assertNotNull(
            "it should be told",
            keepPayload(kept, fragment, edits.toString()).error,
        )
        val partial = requireNotNull(checkpoints().read(kept.id))
        Assert.assertNotEquals(kept.document, partial.document)
        Assert.assertTrue(contentOf(partial.document).contains("KEPTWORD"))
        Assert.assertTrue(File(partial.document.parentFile, "payload.json").isFile)
    }

    /** As if the page had handed over [payload]. */
    private fun keepPayload(
        kept: Checkpoint,
        fragment: DocumentFragment,
        payload: String,
    ): Checkpoints.Outcome {
        val activity = mainActivityActivityTestRule.activity
        val done = AtomicReference<Checkpoints.Outcome>()
        Checkpoints.keep(
            activity,
            Checkpoints.Session(kept.id),
            requireNotNull(fragment.lastDocument),
            payload,
            null,
            activity.crashManager,
        ) {
            done.set(it)
        }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { done.get() != null })

        return done.get()
    }

    private fun checkpoints() =
        CheckpointStore.of(InstrumentationRegistry.getInstrumentation().targetContext)

    private fun awaitCheckpoint(timeoutMs: Long = EDIT_MODE_TIMEOUT_MS): Checkpoint {
        Assert.assertTrue(
            "the edits should be kept by themselves",
            waitFor(timeoutMs) { checkpoints().list().isNotEmpty() },
        )

        return checkpoints().list().first()
    }

    private fun placeCaret(pageView: PageView) {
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
    private fun startAgain() {
        val rule = mainActivityActivityTestRule
        rule.finishActivity()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        rule.launchActivity(null)
    }

    /** The screen has the focus again once the question, and any after it, is answered. */
    private fun restoreFromDialog() {
        awaitViewWithText(R.string.checkpoint_restore)
        onView(withText(R.string.checkpoint_restore)).inRoot(isDialog()).perform(tapWithoutTouch())
    }

    private fun awaitDocumentWith(text: String): DocumentFragment {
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
    private fun contentOf(file: File, password: String? = null): String =
        CoreLoader.openDecrypted(file.path, password, file.name).use { opened ->
            val config = HtmlConfig()
            config.embedImages = true
            config.embedShippedResources = false
            Html.translate(opened, config).use { service ->
                service.write(service.listViews().first().path()).toString(Charsets.UTF_8)
            }
        }

    /** Not yet where [file] is half written and cannot be read. */
    private fun isSaved(file: File, text: String): Boolean = holds {
        Assert.assertTrue(contentOf(file).contains(text))
    }

    @Test
    fun aWorkbookTakesSheetsAtItsTabs() {
        Assume.assumeTrue(Features.advancedEditing)
        val (_, pageView) = openForEditing("spreadsheet-test.ods")
        val activity = mainActivityActivityTestRule.activity
        val tabs = activity.findViewById<TabLayout>(R.id.document_tabs)
        val names = {
            val names = AtomicReference<List<String>>()
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                names.set((0 until tabs.tabCount).map { tabs.getTabAt(it)?.text.toString() })
            }
            names.get()
        }
        Assert.assertEquals(listOf("hey", "ho", "Sheet3"), names())

        onView(withId(R.id.document_tabs_add)).perform(tapWithoutTouch())
        Assert.assertTrue(
            "a sheet should be added",
            waitFor(EDIT_MODE_TIMEOUT_MS) { names().size == 4 },
        )
        val added = names()[1]
        Assert.assertTrue(
            "and be shown",
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, "odr.getPage() === 1") },
        )
        // only the tab of the sheet shown has a menu
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { tabs.selectedTabPosition == 1 })

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            tabs.getTabAt(1)!!.view.performClick()
        }
        awaitViewWithText(R.string.sheet_move_left)
        onView(withText(R.string.sheet_move_left)).inRoot(isPlatformPopup()).perform(click())
        Assert.assertTrue(
            "the sheet should move",
            waitFor(EDIT_MODE_TIMEOUT_MS) { names().firstOrNull() == added },
        )
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { tabs.selectedTabPosition == 0 })

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            tabs.getTabAt(0)!!.view.performClick()
        }
        awaitViewWithText(R.string.sheet_delete)
        onView(withText(R.string.sheet_delete)).inRoot(isPlatformPopup()).perform(click())
        Assert.assertTrue(
            "the sheet should be deleted",
            waitFor(EDIT_MODE_TIMEOUT_MS) { names() == listOf("hey", "ho", "Sheet3") },
        )

        InstrumentationRegistry.getInstrumentation().runOnMainSync { pageView.undo() }
        Assert.assertTrue(
            "undo should bring it back",
            waitFor(EDIT_MODE_TIMEOUT_MS) { names().firstOrNull() == added },
        )
    }

    /**
     * A wide window has the tabs at the bottom: the buttons stand above them, and come down after.
     */
    @Test
    fun theButtonsStandAboveTheTabsOnlyWhileThereAreTabs() {
        val activity = mainActivityActivityTestRule.activity
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val originalOrientation = activity.requestedOrientation
        val lifted = { activity.findViewById<View>(R.id.document_actions).paddingBottom > 0 }

        try {
            instrumentation.runOnMainSync {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
            Assert.assertTrue("the window should be wide", waitFor(10000) { activity.isWide })

            loadDocument(activity, requireTestFile("spreadsheet-test.ods"))
            Assert.assertTrue("the buttons should be lifted", waitFor(10000) { lifted() })

            loadDocument(activity, requireTestFile("dummy.pdf"))
            Assert.assertTrue("the buttons should come down", waitFor(10000) { !lifted() })
        } finally {
            instrumentation.runOnMainSync { activity.requestedOrientation = originalOrientation }
        }
    }

    /** Opens a test file through the picker and starts editing it. */
    private fun openForEditing(name: String) = openForEditing(requireTestFile(name))

    private fun openForEditing(file: File): Pair<DocumentFragment, PageView> {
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

    private fun openPdfForMarking(): DocumentFragment {
        val activity = mainActivityActivityTestRule.activity
        val documentFragment = loadDocument(activity, requireTestFile("dummy.pdf"))
        waitForDocumentActions()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            activity.onDocumentAction(DocumentActions.ACTION_EDIT)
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
    private fun composeText(pageView: PageView, text: String) {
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
        for (end in 1..text.length) {
            requireNotNull(connection).setComposingText(text.substring(0, end), 1)
        }
    }

    /** Lite edits a text document inside one paragraph, and the page itself holds it to that. */
    @Test
    fun theEditionDecidesHowFarAnEditReaches() {
        val activity = mainActivityActivityTestRule.activity
        val documentFragment = loadDocument(activity, requireTestFile("test.odt"))
        val pageView = requireNotNull(documentFragment.pageView)

        val expected = if (Features.advancedEditing) "document" else "paragraph"

        Assert.assertTrue(
            "the page should state the scope $expected",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                evaluateJavascript(pageView, "window.odr && odr.editing.scope()")
                    ?.replace("\"", "") == expected
            },
        )
    }

    @Test
    fun testPasswordProtectedODT() {
        val testFile = requireTestFile("password-test.odt")

        respondToOpenDocumentWith(testFile)

        openDocumentThroughPicker()

        // The dialog is put up by DocumentFragment.onEncrypted, and the idling resource
        // stays busy until it is on screen - so this does not have to poll for it.
        onView(withText("This document is password-protected")).check(matches(isDisplayed()))

        // replaceText rather than typeText: typing raises the keyboard, which lifts the dialog
        // 519px up the screen, and closing it again drops the dialog back while the click is
        // already being injected - the tap lands outside, which cancels the dialog
        onView(withClassName(equalTo("android.widget.EditText")))
            .perform(replaceText("wrongpassword"))

        onView(withId(android.R.id.button1)).perform(click())

        // Should show password dialog again for wrong password
        onView(withText("This document is password-protected")).check(matches(isDisplayed()))

        onView(withClassName(equalTo("android.widget.EditText"))).perform(replaceText("passwort"))

        onView(withId(android.R.id.button1)).perform(click())

        // Check if the document buttons become available (indicating successful load)
        waitForDocumentActions()

        onView(withContentDescription(R.string.menu_edit)).perform(tapWithoutTouch())
        val activity = mainActivityActivityTestRule.activity
        val fragment = checkNotNull(waitForDocumentFragment(activity, 10000))
        val pageView = checkNotNull(fragment.pageView)
        assertBecomesEditable("the decrypted document", pageView, fragment)

        val target = File.createTempFile("saved", ".odt", activity.cacheDir)
        val uri = uriOf(target)
        try {
            Intents.intending(hasAction(Intent.ACTION_CREATE_DOCUMENT))
                .respondWith(
                    Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uri))
                )

            // the highlighter, which every edition offers
            Assert.assertTrue(pageAnswers(pageView, HIGHLIGHT_FIRST_RUN))
            Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() })
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                activity.onDocumentAction(DocumentActions.ACTION_SAVE)
            }

            Assert.assertTrue(
                "the saved document should open again without asking for its password",
                waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.lastDocument?.request?.uri == uri },
            )
            Odr.open(target.path).use {
                Assert.assertTrue("the password is gone", it.passwordEncrypted())
            }
        } finally {
            target.delete()
        }
    }

    /** What is taken back in a pdf can be put back, and the bar offers what the page can. */
    @Test
    fun aMarkIsUndoneAndRedone() {
        val activity = mainActivityActivityTestRule.activity
        val fragment = loadDocument(activity, requireTestFile("dummy.pdf"))
        val pageView = checkNotNull(fragment.pageView)
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, "odr.annotation") })
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            activity.onDocumentAction(DocumentActions.ACTION_EDIT)
        }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { selectPageText(pageView).isNotEmpty() })
        onView(withTool(R.string.tool_mark_highlight)).perform(tapWithoutTouch())
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "odr.annotation.list().length === 1")
            }
        )

        // a wide window has them at the end of the strip
        val steps =
            if (activity.isWide) listOf(R.id.editing_tools_undo to 0, R.id.editing_tools_redo to 1)
            else listOf(R.id.edit_undo to 0, R.id.edit_redo to 1)
        for ((item, marks) in steps) {
            Assert.assertTrue(
                "it should be offered",
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    holds { onView(withId(item)).check(matches(isEnabled())) }
                },
            )
            onView(withId(item)).perform(tapWithoutTouch())
            Assert.assertTrue(
                "the page should hold $marks marks",
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    pageAnswers(pageView, "odr.annotation.list().length === $marks") &&
                        fragment.hasUnsavedEdits() == (marks > 0)
                },
            )
        }
    }

    /** No password opens an encrypted `.doc`, so the bar says why it asks for none. */
    @Test
    fun testUndecryptableDocOffersAnotherApp() {
        val activity = mainActivityActivityTestRule.activity

        val testFileUri = uriOf(requireTestFile("encrypted.doc"))
        InstrumentationRegistry.getInstrumentation().runOnMainSync { activity.loadUri(testFileUri) }

        awaitViewWithText(R.string.toast_error_cannot_decrypt)

        onView(withText(R.string.toast_error_cannot_decrypt)).check(matches(isDisplayed()))
    }

    @Test
    fun testCorruptODTOffersContact() {
        val activity = mainActivityActivityTestRule.activity

        // the core claims the format and fails on the file, which is final. not loadDocument(),
        // which waits for a fragment this path takes back down
        val testFileUri = uriOf(requireTestFile("corrupt.odt"))
        InstrumentationRegistry.getInstrumentation().runOnMainSync { activity.loadUri(testFileUri) }

        awaitViewWithText(R.string.dialog_broken_file)

        onView(withText(R.string.dialog_broken_file)).check(matches(isDisplayed()))
        onView(withText(R.string.action_contact)).check(matches(isDisplayed()))
    }

    /** A page the server answers with an error is not a document, whatever the load reported. */
    @Test
    fun aPageTheServerCannotServeOffersContact() {
        val activity = mainActivityActivityTestRule.activity
        val documentFragment = loadDocument(activity, requireTestFile("test.odt"))

        val partUri = documentFragment.lastDocument?.partUris?.firstOrNull()
        Assert.assertNotNull("no page was published", partUri)

        val pageView = documentFragment.pageView
        Assert.assertNotNull(pageView)

        // a path the server has nothing under, which errors the same way a page it cannot render
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            pageView!!.loadUrl("$partUri.missing")
        }

        // the webview reports the error long after loadUrl returns, and nothing idles on it
        Assert.assertTrue(
            "the page that failed was not given up on",
            waitFor(10000) { documentFragment.lastDocument == null },
        )

        // the dialog is a step after the document was given up on, so the wait above is not it
        awaitViewWithText(R.string.dialog_broken_file)

        onView(withText(R.string.dialog_broken_file)).check(matches(isDisplayed()))
        onView(withText(R.string.action_contact)).check(matches(isDisplayed()))
    }

    /** A link that fails is not the document failing, and must not be reported as one. */
    @Test
    fun aLinkThatFailsLeavesTheDocumentOpen() {
        val activity = mainActivityActivityTestRule.activity
        val documentFragment = loadDocument(activity, requireTestFile("test.odt"))

        val pageView = documentFragment.pageView
        Assert.assertNotNull(pageView)

        // what the webview is left to try when shouldOverrideUrlLoading finds no app for a link
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            pageView!!.loadUrl("nosuchscheme://example")
        }

        // a plain wait: this asserts something does not happen, after a webview round trip
        // that nothing idles on
        SystemClock.sleep(3000)
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()

        Assert.assertNotNull("the document was given up on", documentFragment.lastDocument)
        onView(withText(R.string.dialog_broken_file)).check(doesNotExist())
    }

    @Test
    fun testODTEditMode() {
        val activity = mainActivityActivityTestRule.activity
        val documentFragment = loadDocument(activity, requireTestFile("test.odt"))
        enterEditMode(activity, documentFragment)

        val pageView = documentFragment.pageView
        Assert.assertNotNull(pageView)
        assertBecomesEditable("ODT", pageView!!, documentFragment)
    }

    @Test
    fun testDOCXEditMode() {
        val activity = mainActivityActivityTestRule.activity
        val documentFragment = loadDocument(activity, requireTestFile("style-various-1.docx"))
        enterEditMode(activity, documentFragment)

        val pageView = documentFragment.pageView
        Assert.assertNotNull(pageView)

        assertBecomesEditable("DOCX", pageView!!, documentFragment)
    }

    @Test
    fun unsavedChangesSurviveAnUnlockAndCancellingAMarginChange() {
        val activity = mainActivityActivityTestRule.activity
        val fragment = loadDocument(activity, requireTestFile("test.odt"))
        val original = fragment.lastDocument
        val margins = PaginationSetting.isEnabled(activity)

        try {
            // The editor can be closed with changes still on the page.
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                fragment.pageView!!.editingListener!!.onEditChanged(true, true, false)
                fragment.onUnlocked()
                Assert.assertTrue(fragment.hasUnsavedEdits())
                activity.onDocumentAction(DocumentActions.ACTION_PAGE_MARGINS)
            }
            onView(withText(android.R.string.cancel)).inRoot(isDialog()).perform(tapWithoutTouch())
            Assert.assertEquals(margins, PaginationSetting.isEnabled(activity))
            Assert.assertSame(original, fragment.lastDocument)
            Assert.assertTrue(fragment.hasUnsavedEdits())
        } finally {
            PaginationSetting.setEnabled(activity, margins)
        }
    }

    @Test
    fun theReaderSavesEditsLeftOnThePage() {
        typeSevenIntoA1()
        val activity = mainActivityActivityTestRule.activity
        val fragment = checkNotNull(waitForDocumentFragment(activity, 10000))
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() })

        val target = File.createTempFile("saved", ".ods", activity.cacheDir)
        val uri = uriOf(target)
        try {
            Intents.intending(hasAction(Intent.ACTION_CREATE_DOCUMENT))
                .respondWith(
                    Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uri))
                )

            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                fragment.setEditing(false)
                activity.onDocumentAction(DocumentActions.ACTION_SAVE)
            }

            Assert.assertTrue(
                "saved file never reopened",
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    fragment.lastDocument?.request?.uri == uri
                },
            )
            val saved = checkNotNull(fragment.pageView)
            Assert.assertTrue(
                "Save copied the original cell",
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    pageAnswers(saved, "odr.sheet.cellAt(0, 0).textContent.trim() === '7'")
                },
            )
        } finally {
            target.delete()
        }
    }

    private val uploadOnClose =
        InstrumentationRegistry.getInstrumentation().context.packageName + ".uploadonclose"
    private val uploadOnCloseControl = Uri.parse("content://$uploadOnClose.control")

    /** The formula sheet at [path] in [UploadOnCloseProvider], granted as a picker would. */
    private fun grantedFormulaSheet(path: String): Uri {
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

    @Test
    fun editsAreSavedBackIntoADocumentThatCanBeWritten() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val document = grantedFormulaSheet("files/writable.ods")
        val control = uploadOnCloseControl

        typeSevenIntoA1(document)
        val activity = mainActivityActivityTestRule.activity
        val fragment = checkNotNull(waitForDocumentFragment(activity, 10000))
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() })
        val edited = fragment.lastDocument

        instrumentation.runOnMainSync {
            fragment.setEditing(false)
            activity.onDocumentAction(DocumentActions.ACTION_SAVE)
        }

        val written =
            instrumentation.targetContext.contentResolver
                .call(
                    control,
                    UploadOnCloseProvider.METHOD_AWAIT_CLOSE,
                    document.lastPathSegment,
                    null,
                )!!
                .getString(UploadOnCloseProvider.EXTRA_RESULT)
        Assert.assertEquals(UploadOnCloseProvider.UPLOADED, written)
        Intents.intended(hasAction(Intent.ACTION_CREATE_DOCUMENT), times(0))

        Assert.assertTrue(
            "the saved document never reopened",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                fragment.lastDocument.let { it != null && it !== edited }
            },
        )
        val saved = checkNotNull(fragment.pageView)
        Assert.assertTrue(
            "the edit did not reach the document",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(saved, "odr.sheet.cellAt(0, 0).textContent.trim() === '7'")
            },
        )
    }

    @Test
    fun aDocumentThatRefusedItsEditsIsSavedElsewhereNextTime() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        typeSevenIntoA1(grantedFormulaSheet("refuses-write/readonly.ods"))
        val activity = mainActivityActivityTestRule.activity
        val fragment = checkNotNull(waitForDocumentFragment(activity, 10000))
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() })

        Intents.intending(hasAction(Intent.ACTION_CREATE_DOCUMENT))
            .respondWith(Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null))

        instrumentation.runOnMainSync {
            fragment.setEditing(false)
            activity.onDocumentAction(DocumentActions.ACTION_SAVE)
        }

        val failed = activity.getString(R.string.toast_error_save_failed)
        Assert.assertTrue(
            "the refused write was not reported",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                val shown = AtomicReference<CharSequence?>()
                instrumentation.runOnMainSync {
                    shown.set(
                        activity
                            .findViewById<TextView>(com.google.android.material.R.id.snackbar_text)
                            ?.text
                    )
                }
                shown.get()?.toString() == failed
            },
        )
        Intents.intended(hasAction(Intent.ACTION_CREATE_DOCUMENT), times(0))

        instrumentation.runOnMainSync { activity.onDocumentAction(DocumentActions.ACTION_SAVE) }

        Assert.assertTrue(
            "the second save did not ask where",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                try {
                    Intents.intended(hasAction(Intent.ACTION_CREATE_DOCUMENT), times(1))
                    true
                } catch (e: AssertionError) {
                    false
                }
            },
        )
    }

    @Test
    fun aFailedSaveIsSaidOverTheNextDocumentToo() {
        val activity = mainActivityActivityTestRule.activity
        val fragment = loadDocument(activity, requireTestFile("test.odt"))
        val saved = checkNotNull(fragment.lastDocument)

        loadRemembered(fragment, requireTestFile("dummy.pdf"))
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            fragment.onSaveError(saved, null)
        }

        onView(withText(R.string.toast_error_save_failed)).check(matches(isDisplayed()))
    }

    /** A full save needs no diff from the page, and must not ask for one and then save twice. */
    @Test
    fun testSaveOpensOneCreateDocumentPicker() {
        val activity = mainActivityActivityTestRule.activity
        val document = loadDocument(activity, requireTestFile("test.odt"))
        val original = document.lastDocument

        // cancelled: how many pickers were opened is the whole question, not what came back
        Intents.intending(hasAction(Intent.ACTION_CREATE_DOCUMENT))
            .respondWith(
                Instrumentation.ActivityResult(
                    Activity.RESULT_CANCELED,
                    Intent().setData(uriOf(requireTestFile("test.odt"))),
                )
            )

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            activity.onDocumentAction(DocumentActions.ACTION_SAVE)
        }

        // a plain wait: this asserts something does not happen, after a web view round trip
        // that nothing idles on
        SystemClock.sleep(3000)
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()

        Intents.intended(hasAction(Intent.ACTION_CREATE_DOCUMENT), times(1))
        Assert.assertSame(
            "a cancelled picker must not save or reload",
            original,
            document.lastDocument,
        )
    }

    /** The page says what to speak, and goes on once the voice is done with it. */
    @Test
    fun thePageSendsWhatIsReadAloud() {
        val activity = mainActivityActivityTestRule.activity
        val pageView =
            checkNotNull(loadDocument(activity, requireTestFile("test.odt")).pageView) {
                "no page view"
            }
        val sent = CopyOnWriteArrayList<String>()
        val finished = AtomicBoolean()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            pageView.readAloudListener =
                object : PageView.ReadAloudListener {
                    override fun onReadAloud(id: String, text: String, flush: Boolean) {
                        sent += text
                        pageView.readAloud("done('$id')")
                    }

                    override fun onReadAloudFinished() = finished.set(true)

                    override fun onPageReplaced() = Unit
                }
        }

        // polled: the page may not have its scripts yet
        Assert.assertTrue(
            "no text was sent",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                instrumentation.runOnMainSync { pageView.readAloud("start('start')") }
                SystemClock.sleep(SCROLL_SETTLE_MS)
                sent.isNotEmpty()
            },
        )
        Assert.assertTrue("no end after $sent", waitFor(EDIT_MODE_TIMEOUT_MS) { finished.get() })
        Assert.assertTrue(sent.all { it.isNotBlank() })
    }

    /** Play stays, and starts whatever engine is set up by then. */
    @Test
    fun aSpeechEngineThatDoesNotStartLeadsToTheSettings() {
        val started = AtomicInteger()
        readAloudWith { activity, listener ->
            started.incrementAndGet()
            // as the framework does without any engine: before the constructor returned
            listener.onInit(TextToSpeech.ERROR)
            TextToSpeech(activity) {}
        }

        awaitText(R.string.tts_failed_engine)
        onView(withContentDescription(R.string.action_tts_play)).perform(click())
        Assert.assertTrue("Play did not try again", waitFor(10000) { started.get() == 2 })

        awaitText(R.string.tts_failed_engine)
        Intents.intending(hasAction(TtsActionModeCallback.ACTION_TTS_SETTINGS))
            .respondWith(Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null))
        onView(withText(R.string.dialog_network_denied_settings)).perform(click())
        Intents.intended(hasAction(TtsActionModeCallback.ACTION_TTS_SETTINGS))
    }

    @Test
    fun aMissingVoiceLeadsToItsDownload() {
        readAloudWith { activity, listener ->
            SilentEngine(activity, listener, TextToSpeech.ERROR_NOT_INSTALLED_YET)
        }

        awaitText(R.string.tts_failed_voice)
        Intents.intending(hasAction(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
            .respondWith(Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null))
        onView(withText(R.string.tts_download)).perform(click())
        Intents.intended(hasAction(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
    }

    /** Starts, and fails every text with [errorCode]. */
    private class SilentEngine(
        context: Context,
        listener: TextToSpeech.OnInitListener,
        private val errorCode: Int,
    ) : TextToSpeech(context, {}) {

        private var progress: UtteranceProgressListener? = null

        init {
            listener.onInit(SUCCESS)
        }

        override fun setOnUtteranceProgressListener(listener: UtteranceProgressListener?): Int {
            progress = listener
            return SUCCESS
        }

        override fun isLanguageAvailable(loc: Locale?): Int = LANG_NOT_SUPPORTED

        override fun speak(
            text: CharSequence,
            queueMode: Int,
            params: Bundle?,
            utteranceId: String,
        ): Int {
            progress?.onError(utteranceId, errorCode)
            return SUCCESS
        }
    }

    private fun readAloudWith(engine: (MainActivity, TextToSpeech.OnInitListener) -> TextToSpeech) {
        val activity = mainActivityActivityTestRule.activity
        val pageView =
            checkNotNull(loadDocument(activity, requireTestFile("test.odt")).pageView) {
                "no page view"
            }
        Assert.assertTrue(
            "the page does not read aloud",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "!!(window.odr && odr.readAloud)")
            },
        )
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            activity.startSupportActionMode(
                TtsActionModeCallback(activity, pageView, null, CrashManager()) {
                    engine(activity, it)
                }
            )
        }
    }

    private fun awaitText(text: Int) {
        Assert.assertTrue(
            "not shown: " + mainActivityActivityTestRule.activity.getString(text),
            waitFor(10000) { holds { onView(withText(text)).check(matches(isDisplayed())) } },
        )
    }

    /** A print waits for this, so it has to answer on a page without parts to load too. */
    @Test
    fun preparingAPrintAnswers() {
        val activity = mainActivityActivityTestRule.activity

        for (name in listOf("test.odt", "dummy.pdf")) {
            val pageView = checkNotNull(loadDocument(activity, requireTestFile(name)).pageView)
            Assert.assertTrue(
                name,
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    pageAnswers(pageView, "typeof odr.preparePrint === 'function'")
                },
            )
            val loaded = AtomicBoolean()
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                pageView.preparePrint { finished ->
                    finished()
                    loaded.set(true)
                }
            }
            Assert.assertTrue(name, waitFor(EDIT_MODE_TIMEOUT_MS) { loaded.get() })
        }
    }

    /**
     * The margin switch renders the open document a second time: the margin is odrcore's, decided
     * while translating, so flipping the setting alone would leave the page as it was.
     */
    @Test
    fun theMarginSwitchRendersTheDocumentAgain() {
        val activity = mainActivityActivityTestRule.activity
        val documentFragment = loadDocument(activity, requireTestFile("test.odt"))

        val before = documentFragment.lastDocument
        Assert.assertNotNull(before)

        val margins = PaginationSetting.isEnabled(activity)
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                activity.onDocumentAction(DocumentActions.ACTION_PAGE_MARGINS)
            }

            Assert.assertEquals(
                "the setting did not flip",
                !margins,
                PaginationSetting.isEnabled(activity),
            )
            Assert.assertTrue(
                "the document was never rendered again",
                waitFor(RELOAD_TIMEOUT_MS) { documentFragment.lastDocument !== before },
            )
        } finally {
            // it outlives the test otherwise: it is a preference, not activity state
            PaginationSetting.setEnabled(activity, margins)
        }
    }

    /** Also in a WebView as old as the emulator's, where pages once came out blank. */
    @Test
    fun aTextDocumentShowsAsPages() {
        val activity = mainActivityActivityTestRule.activity
        val enabled = PaginationSetting.isEnabled(activity)
        PaginationSetting.setEnabled(activity, true)
        try {
            val documentFragment = loadDocument(activity, requireTestFile("test.odt"))
            val pageView = requireNotNull(documentFragment.pageView)

            Assert.assertTrue(
                "no page shows the text",
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    pageAnswers(
                        pageView,
                        "document.querySelector('.odr-pagination-column')" +
                            ".innerText.indexOf('simple test document') >= 0",
                    )
                },
            )
        } finally {
            PaginationSetting.setEnabled(activity, enabled)
        }
    }

    /**
     * The margin switch reloads through the same success callback as a fresh open, and must not
     * count towards the review ask.
     */
    @Test
    fun aReloadDoesNotCountTowardsTheReviewAsk() {
        val activity = mainActivityActivityTestRule.activity
        val opensBefore = ReviewInvitation.documentOpens(activity)

        val documentFragment = loadDocument(activity, requireTestFile("test.odt"))

        // polled: the counter is written after the result the load waits on
        Assert.assertTrue(
            "the open itself did not count",
            waitFor(RELOAD_TIMEOUT_MS) {
                ReviewInvitation.documentOpens(activity) == opensBefore + 1
            },
        )

        val before = documentFragment.lastDocument
        val margins = PaginationSetting.isEnabled(activity)
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                activity.onDocumentAction(DocumentActions.ACTION_PAGE_MARGINS)
            }

            Assert.assertTrue(
                "the document was never rendered again",
                waitFor(RELOAD_TIMEOUT_MS) { documentFragment.lastDocument !== before },
            )
        } finally {
            PaginationSetting.setEnabled(activity, margins)
        }

        // let the reload's success callback run to its end before reading the counter
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()

        Assert.assertEquals(
            "the reload counted as a document open",
            opensBefore + 1,
            ReviewInvitation.documentOpens(activity),
        )
    }

    /**
     * The button is only there where tapping it changes something: odrcore lays a text document out
     * with the margins or without them, and every other view the same either way. Launches
     * nothing - it is the rule the button is gated on, and the core answers it.
     */
    @Test
    fun theMarginSwitchIsOnlyOfferedForTextDocuments() {
        Assert.assertTrue(
            "a text document is what the margins are for",
            PaginationSetting.affects("application/vnd.oasis.opendocument.text"),
        )

        for (mimeType in
            listOf(
                "application/pdf",
                "image/png",
                "application/vnd.oasis.opendocument.spreadsheet",
                "application/vnd.oasis.opendocument.presentation",
                "text/plain",
            )) {
            Assert.assertFalse(
                "$mimeType would have been rendered again to look exactly the same",
                PaginationSetting.affects(mimeType),
            )
        }

        Assert.assertFalse("nothing is not a text document", PaginationSetting.affects(null))
    }

    /**
     * The margins render the document again, and the paragraph a reader had at the top should be
     * there afterwards too.
     */
    @Test
    fun theMarginSwitchKeepsTheReadingPosition() {
        val activity = mainActivityActivityTestRule.activity
        val documentFragment = loadDocument(activity, longDocument())
        val pageView = checkNotNull(documentFragment.pageView) { "no page view" }

        val before = readToTheMiddle(pageView)

        val document = documentFragment.lastDocument
        val margins = PaginationSetting.isEnabled(activity)
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                activity.onDocumentAction(DocumentActions.ACTION_PAGE_MARGINS)
            }

            Assert.assertTrue(
                "the document was never rendered again",
                waitFor(RELOAD_TIMEOUT_MS) { documentFragment.lastDocument !== document },
            )

            assertShowsAtTheTop(pageView, before)
        } finally {
            // it outlives the test otherwise: it is a preference, not activity state
            PaginationSetting.setEnabled(activity, margins)
        }
    }

    @Test
    fun aReplacementWorkbookDoesNotInheritTheReloadsTab() {
        val activity = mainActivityActivityTestRule.activity
        val sheets = requireTestFile("spreadsheet-test.ods")
        val fragment = loadDocument(activity, sheets)
        val tabs = activity.findViewById<TabLayout>(R.id.document_tabs)
        val other = sheets.copyTo(File(sheets.parentFile, "other.ods"), overwrite = true)
        val uri = uriOf(other)
        val instrumentation = InstrumentationRegistry.getInstrumentation()

        try {
            // Request the next workbook before the first one's reload can answer.
            instrumentation.runOnMainSync {
                tabs.getTabAt(2)!!.select()
                fragment.renderAgain()
                activity.loadUri(uri)
            }
            Assert.assertTrue(
                waitFor(RELOAD_TIMEOUT_MS) { fragment.lastDocument?.request?.uri == uri }
            )
            instrumentation.runOnMainSync { Assert.assertEquals(0, tabs.selectedTabPosition) }
        } finally {
            other.delete()
        }
    }

    /** A long document opened again from the recent list opens where the reader left it. */
    @Test
    fun aReopenedDocumentOpensWhereTheReaderLeftIt() {
        val activity = mainActivityActivityTestRule.activity
        val long = longDocument()
        val other = requireTestFile("test.odt")
        val documentFragment = loadDocument(activity, other)

        try {
            // every load puts in a page view of its own
            var pageView = loadRemembered(documentFragment, long)
            val before = readToTheMiddle(pageView)

            // leaving it for another document is what remembers the position
            loadRemembered(documentFragment, other)
            pageView = loadRemembered(documentFragment, long)

            assertShowsAtTheTop(pageView, before)
        } finally {
            forgetRecent(long, other)
        }
    }

    /** A text is laid out over many frames, which moves it under a scroll offset that stays. */
    @Test
    fun thePlaceFollowsALayoutThatDoesNotScroll() {
        val long = longDocument()
        val activity = mainActivityActivityTestRule.activity
        val documentFragment = loadDocument(activity, requireTestFile("test.odt"))

        try {
            val pageView = loadRemembered(documentFragment, long)
            readToTheMiddle(pageView)

            val before = pageView.place
            val scrolled = evaluateJavascript(pageView, "window.scrollY")
            // down, for a page that gets shorter scrolls back to its new end
            evaluateJavascript(
                pageView,
                "document.documentElement.style.overflowAnchor = 'none';" +
                    "document.body.style.marginTop = '400px';" +
                    "odr.onPaginationChange(odr.pagination.getState())",
            )

            Assert.assertTrue(
                "the page did not move",
                waitFor(PLACE_TIMEOUT_MS) {
                    evaluateJavascript(pageView, "odr.getPosition()") != before
                },
            )
            Assert.assertEquals(scrolled, evaluateJavascript(pageView, "window.scrollY"))
            assertKeepsThePlace(pageView)
        } finally {
            forgetRecent(long)
        }
    }

    /** The night mode recreates the activity, whose page comes back without a load of ours. */
    @Test
    fun theReadingPositionSurvivesRecreation() {
        val long = longDocument()
        val other = requireTestFile("test.odt")
        val activity = mainActivityActivityTestRule.activity
        val documentFragment = loadDocument(activity, other)

        try {
            val before = readToTheMiddle(loadRemembered(documentFragment, long))

            val recreated = requireNotNull(recreate(activity)) { "activity gone" }
            val restored = requireNotNull(waitForDocumentFragment(recreated, 10000))
            Assert.assertTrue(waitForLastResult(restored, 10000))
            assertShowsAtTheTop(requireNotNull(restored.pageView), before)

            loadRemembered(restored, other)
            assertShowsAtTheTop(loadRemembered(restored, long), before)
        } finally {
            forgetRecent(long, other)
        }
    }

    /** Without it the reader of a pdf shown page by page is stuck on one page during an edit. */
    @Test
    fun aSwipeTurnsThePageOfAnEditedPdfUnlessItMarks() {
        val activity = mainActivityActivityTestRule.activity
        val enabled = PageByPageSetting.isEnabled(activity, PDF)
        PageByPageSetting.setEnabled(activity, PDF, true)

        try {
            val documentFragment = loadDocument(activity, requireTestFile("dummy.pdf"))
            val pageView = requireNotNull(documentFragment.pageView)
            enterEditMode(activity, documentFragment)
            Assert.assertTrue(
                "no second page",
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    pageAnswers(
                        pageView,
                        "odr.annotation && (odr.annotation.getPages().length === 2 ||" +
                            " odr.annotation.insertPage(1))",
                    )
                },
            )
            evaluateJavascript(pageView, "odr.setPage(0)")
            Assert.assertTrue(waitFor(10000) { pageAnswers(pageView, "odr.getPage() === 0") })

            evaluateJavascript(pageView, "odr.annotation.setTool('ink')")
            swipeToTheLeft(pageView)
            SystemClock.sleep(1000)
            Assert.assertTrue("a stroke turned", pageAnswers(pageView, "odr.getPage() === 0"))

            evaluateJavascript(pageView, "odr.annotation.setTool(null)")
            swipeToTheLeft(pageView)
            Assert.assertTrue(
                "the page did not turn",
                waitFor(10000) { pageAnswers(pageView, "odr.getPage() === 1") },
            )
        } finally {
            PageByPageSetting.setEnabled(activity, PDF, enabled)
        }
    }

    /** A text document page by page has pages even without borders, and keeps its own switch. */
    @Test
    fun aTextDocumentShowsPageByPage() {
        val activity = mainActivityActivityTestRule.activity
        val text = PageByPageSetting.isEnabled(activity, ODT)
        val pdf = PageByPageSetting.isEnabled(activity, PDF)
        val margins = PaginationSetting.isEnabled(activity)
        PageByPageSetting.setEnabled(activity, ODT, true)
        PageByPageSetting.setEnabled(activity, PDF, false)
        PaginationSetting.setEnabled(activity, false)

        try {
            val documentFragment = loadDocument(activity, requireTestFile("test.odt"))
            val pageView = requireNotNull(documentFragment.pageView)

            Assert.assertTrue(requireNotNull(documentFragment.lastDocument).singlePage)
            Assert.assertTrue(
                "no page shows alone",
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    pageAnswers(
                        pageView,
                        "document.body.dataset.odrPageLayout === 'single' &&" +
                            " !!document.querySelector('.odr-page-current')",
                    )
                },
            )
            Assert.assertFalse(PageByPageSetting.isEnabled(activity, PDF))

            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                activity.onDocumentAction(DocumentActions.ACTION_PAGE_BY_PAGE)
            }
            Assert.assertFalse(PageByPageSetting.isEnabled(activity, ODT))
            Assert.assertTrue(
                "the column did not come back",
                waitFor(RELOAD_TIMEOUT_MS) {
                    documentFragment.lastDocument?.singlePage == false
                },
            )
        } finally {
            PageByPageSetting.setEnabled(activity, ODT, text)
            PageByPageSetting.setEnabled(activity, PDF, pdf)
            PaginationSetting.setEnabled(activity, margins)
        }
    }

    private fun swipeToTheLeft(pageView: PageView) {
        val downTime = SystemClock.uptimeMillis()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            for (step in 0..8) {
                val action =
                    when (step) {
                        0 -> MotionEvent.ACTION_DOWN
                        8 -> MotionEvent.ACTION_UP
                        else -> MotionEvent.ACTION_MOVE
                    }
                val x = pageView.width * (0.85f - step * 0.08f)
                val event =
                    MotionEvent.obtain(
                        downTime,
                        downTime + step * 12,
                        action,
                        x,
                        pageView.height / 2f,
                        0,
                    )
                pageView.dispatchTouchEvent(event)
                event.recycle()
            }
        }
    }

    /** A presentation reopens at the slide it was left on, and a workbook at its sheet. */
    @Test
    fun aReopenedDocumentOpensAtItsPageAndSheet() {
        val activity = mainActivityActivityTestRule.activity
        val slides = requireTestFile("style-various-1.pptx")
        val sheets = requireTestFile("spreadsheet-test.ods")
        val other = requireTestFile("test.odt")
        val documentFragment = loadDocument(activity, other)
        val tabs = activity.findViewById<TabLayout>(R.id.document_tabs)

        fun rememberedPage(pageView: PageView): Int? {
            val page = AtomicReference<Int?>()
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                page.set(ReadingPosition(0, pageView.place).page)
            }
            return page.get()
        }

        try {
            var pageView = loadRemembered(documentFragment, slides)
            Assert.assertTrue(
                "the page never turned",
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    evaluateJavascript(pageView, "odr.setPage(3)")
                    SystemClock.sleep(SCROLL_SETTLE_MS)
                    rememberedPage(pageView) == 3
                },
            )

            pageView = loadRemembered(documentFragment, sheets)
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                tabs.getTabAt(2)?.select()
            }
            Assert.assertTrue(
                "the third sheet never showed",
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    pageAnswers(pageView, "odr.getPage() === 2") && rememberedPage(pageView) == 2
                },
            )

            loadRemembered(documentFragment, other)
            pageView = loadRemembered(documentFragment, slides)
            val opened =
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    evaluateJavascript(pageView, "odr.getPage()") == "3"
                }
            Assert.assertTrue(
                "the presentation opened at ${evaluateJavascript(pageView, "odr.getPage()")}: " +
                    evaluateJavascript(pageView, PAGE_DIAGNOSIS),
                opened,
            )

            pageView = loadRemembered(documentFragment, sheets)
            Assert.assertEquals(2, tabs.selectedTabPosition)
            Assert.assertTrue(
                "the workbook did not open at its sheet",
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    pageView.offers != null && pageAnswers(pageView, "odr.getPage() === 2")
                },
            )

            // a turn to the sheet that shows would scroll it to its top
            evaluateJavascript(
                pageView,
                "window.turns = 0; window.turn = odr.setPage;" +
                    " odr.setPage = function (page) { window.turns++; return window.turn(page); }",
            )
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                pageView.showSheet(2)
                pageView.showSheet(1)
            }
            Assert.assertTrue(
                "the other sheet never showed",
                waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, "odr.getPage() === 1") },
            )
            Assert.assertEquals("1", evaluateJavascript(pageView, "window.turns"))
        } finally {
            forgetRecent(slides, sheets, other)
        }
    }

    @Test
    fun testDocumentSurvivesRecreation() {
        val activity = mainActivityActivityTestRule.activity
        val documentFragment = loadDocument(activity, requireTestFile("test.odt"))
        val before = documentFragment.lastDocument
        Assert.assertNotNull(before)

        // not rotation, which MainActivity handles itself: recreate() is what a locale or font
        // scale change does, and that is the path the ViewModel and saved state must survive
        val recreated = recreate(activity)
        Assert.assertNotNull("activity gone after recreation", recreated)
        Assert.assertNotSame("activity was not recreated", activity, recreated)

        val afterRecreation = waitForDocumentFragment(recreated!!, 10000)
        Assert.assertNotNull("fragment gone after recreation", afterRecreation)
        Assert.assertNotSame("fragment was not recreated", documentFragment, afterRecreation)
        Assert.assertTrue(
            "document state lost across recreation",
            waitForLastResult(afterRecreation!!, 10000),
        )
        Assert.assertEquals(
            "document was reloaded instead of restored",
            before!!.request.uri,
            afterRecreation.lastDocument?.request?.uri,
        )
    }

    private fun respondToOpenDocumentWith(testFile: File) {
        respondToOpenDocumentWith(uriOf(testFile), Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    private fun respondToOpenDocumentWith(document: Uri, grants: Int) {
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
    private fun openDocumentThroughPicker() {
        onView(withId(R.id.landing_open_fab)).perform(closeSoftKeyboard(), click())
    }

    // the buttons of the open document are up once it has loaded, so this blocks on the idling
    // resource and then says whether anything came of the load. only the button that unfolds the
    // rest is checked: what is inside it differs per format, a pdf cannot be edited.
    //
    // a click that never reached the app fails here rather than where it happened: nothing was
    // ever queued, so the idling resource stays idle, this does not wait, and the landing screen
    // is still what is on screen.
    private fun waitForDocumentActions() {
        onView(withId(R.id.document_actions_more)).check(matches(isDisplayed()))
    }

    private fun recreate(activity: MainActivity): MainActivity? {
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

    private fun resumedMainActivity(): MainActivity? {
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

    private fun loadDocument(activity: MainActivity, testFile: File): DocumentFragment {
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
    private fun loadRemembered(fragment: DocumentFragment, testFile: File): PageView {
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

    private fun pageUrl(pageView: PageView): String? {
        val url = AtomicReference<String?>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync { url.set(pageView.url) }
        return url.get()
    }

    private fun forgetRecent(vararg testFiles: File) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (testFile in testFiles) {
            RecentDocumentsUtil.removeRecentDocument(context, uriOf(testFile))
        }
    }

    private fun waitFor(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val startMs = SystemClock.elapsedRealtime()
        do {
            if (condition()) {
                return true
            }
            SystemClock.sleep(100)
        } while (SystemClock.elapsedRealtime() - startMs < timeoutMs)
        return false
    }

    private fun waitForWindowFocus(activity: Activity, timeoutMs: Long): Boolean =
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
    private fun awaitViewWithText(textId: Int, timeoutMs: Long = DIALOG_TIMEOUT_MS) {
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

    private fun assertSaysThatTheOriginalChanged(name: String) {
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
    private fun assertShows(textId: Int) {
        awaitViewWithText(textId)
        onView(withText(textId)).check(matches(isDisplayed()))
    }

    private fun waitForDocumentFragment(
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

    private fun waitForLastResult(fragment: DocumentFragment, timeoutMs: Long): Boolean {
        val startMs = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - startMs < timeoutMs) {
            if (fragment.hasLastResult()) {
                return true
            }
            SystemClock.sleep(100)
        }
        return false
    }

    /** A long press, which is where a colour tool keeps its palette. */
    private fun openPalette(): ViewAction =
        object : ViewAction {
            override fun getConstraints(): Matcher<View> = isEnabled()

            override fun getDescription() = "open the colour palette"

            override fun perform(uiController: UiController, view: View) {
                view.performLongClick()
                uiController.loopMainThreadUntilIdle()
            }
        }

    /** An edit tool by its name, spoken alone or, with the free app's dot, as "Bold, Pro". */
    private fun withTool(@StringRes label: Int): Matcher<View> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = context.getString(label)
        return anyOf(
            withContentDescription(name),
            withContentDescription(context.getString(R.string.tool_pro_label, name)),
        )
    }

    /** The button of a folded group: a tool can have the same name. */
    private fun withGroup(@StringRes label: Int): Matcher<View> =
        allOf(
            withTool(label),
            hasDescendant(
                allOf(
                    withId(R.id.editing_tool_group_mark),
                    withEffectiveVisibility(ViewMatchers.Visibility.VISIBLE),
                )
            ),
        )

    /** Whether the strip of editing tools reaches the screen, which a slow device delays. */
    private fun awaitEditingTools(): Boolean =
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
    private fun ViewInteraction.tapUntil(done: () -> Boolean) {
        repeat(3) {
            perform(click())
            if (waitFor(TAP_TIMEOUT_MS, done)) return
        }
        Assert.fail("three taps did not take")
    }

    /** Whether an Espresso check passes now, for polling one. */
    private fun holds(check: () -> Unit): Boolean =
        try {
            check()
            true
        } catch (e: RuntimeException) {
            false
        } catch (e: AssertionError) {
            false
        }

    /**
     * Taps a palette's swatch once the dialog has laid it out: right after the long press, api 29
     * still found it not displayed.
     */
    private fun tapSwatch(hex: String) {
        val swatch = onView(withContentDescription(containsString(hex))).inRoot(isDialog())
        Assert.assertTrue(
            "the palette should show $hex",
            waitFor(DIALOG_TIMEOUT_MS) { holds { swatch.perform(scrollTo()) } },
        )
        swatch.perform(tapWithoutTouch())
    }

    /**
     * Runs a button's tap without a touch. A slow emulator stretches a touch into a long press,
     * which raises a tooltip, opens a colour tool's palette, or arms nothing.
     */
    private fun tapWithoutTouch(): ViewAction =
        object : ViewAction {
            override fun getConstraints(): Matcher<View> = isEnabled()

            override fun getDescription() = "run the tap of the tool"

            override fun perform(uiController: UiController, view: View) {
                view.performClick()
                uiController.loopMainThreadUntilIdle()
            }
        }

    /** [tapWithoutTouch] for a row of a dialog's list, which has no click of its own. */
    private fun chooseWithoutTouch(): ViewAction =
        object : ViewAction {
            override fun getConstraints(): Matcher<View> =
                isDescendantOfA(isAssignableFrom(ListView::class.java))

            override fun getDescription() = "choose the row"

            override fun perform(uiController: UiController, view: View) {
                var row = view
                while (row.parent !is ListView) {
                    row = row.parent as View
                }
                val list = row.parent as ListView
                val position = list.getPositionForView(row)
                list.performItemClick(row, position, list.getItemIdAtPosition(position))
                uiController.loopMainThreadUntilIdle()
            }
        }

    private fun enterEditMode(activity: MainActivity, documentFragment: DocumentFragment) {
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
    private fun assertBecomesEditable(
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
    private fun longDocument(): File {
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

    /** A drawing of one page with nothing on it. */
    private fun emptyDrawing(): File {
        val file = File(requireTestFile("test.odt").parentFile, "empty.fodg")
        val namespace = { name: String, uri: String ->
            " xmlns:$name=\"urn:oasis:names:tc:opendocument:xmlns:$uri:1.0\""
        }
        file.writeText(
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                "<office:document office:version=\"1.3\"" +
                " office:mimetype=\"application/vnd.oasis.opendocument.graphics\"" +
                namespace("office", "office") +
                namespace("style", "style") +
                namespace("draw", "drawing") +
                namespace("fo", "xsl-fo-compatible") +
                ">" +
                "<office:automatic-styles><style:page-layout style:name=\"L\">" +
                "<style:page-layout-properties fo:page-width=\"10cm\" fo:page-height=\"10cm\"/>" +
                "</style:page-layout></office:automatic-styles>" +
                "<office:master-styles>" +
                "<style:master-page style:name=\"M\" style:page-layout-name=\"L\"/>" +
                "</office:master-styles>" +
                "<office:body><office:drawing>" +
                "<draw:page draw:name=\"1\" draw:master-page-name=\"M\"/>" +
                "</office:drawing></office:body></office:document>"
        )
        testFiles[file.name] = file

        return file
    }

    /** Scrolls to the middle and answers the paragraph at the top, once that stands still. */
    private fun readToTheMiddle(pageView: PageView): String {
        var top: String? = null
        val scrolled =
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                evaluateJavascript(
                    pageView,
                    "window.scrollTo(0, $READING_POSITION *" +
                        " (document.documentElement.scrollHeight - window.innerHeight))",
                )
                SystemClock.sleep(SCROLL_SETTLE_MS)
                top = evaluateJavascript(pageView, TOP_PARAGRAPH)
                SystemClock.sleep(SCROLL_SETTLE_MS)
                top?.startsWith("\"") == true &&
                    evaluateJavascript(pageView, TOP_PARAGRAPH) == top &&
                    evaluateJavascript(pageView, "window.scrollY > 100") == "true"
            }
        Assert.assertTrue("the page did not scroll. dom=${describeDom(pageView)}", scrolled)
        assertKeepsThePlace(pageView)

        return checkNotNull(top)
    }

    /** What the app would put the reader back to is where the page says the reader is. */
    private fun assertKeepsThePlace(pageView: PageView) {
        var reported: String? = null
        val kept =
            waitFor(PLACE_TIMEOUT_MS) {
                reported = evaluateJavascript(pageView, "odr.getPosition()")
                reported != null && reported == pageView.place
            }
        Assert.assertTrue("the page is at $reported, the app kept ${pageView.place}", kept)
    }

    /** Asks for the paragraph itself: while the page is on its way, it names where it is going. */
    private fun assertShowsAtTheTop(pageView: PageView, paragraph: String) {
        var top: String? = null
        val there =
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                top = evaluateJavascript(pageView, TOP_PARAGRAPH)
                top == paragraph
            }
        Assert.assertTrue(
            "the reader was put back at $top, not at $paragraph. place=" +
                evaluateJavascript(
                    pageView,
                    "JSON.stringify([odr.getPosition(), scrollY, innerHeight," +
                        " document.documentElement.scrollHeight])",
                ),
            there,
        )
    }

    private fun describeDom(pageView: PageView): String =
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
    private fun describeLoadedDocument(fragment: DocumentFragment): String {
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

    private fun waitForEditableState(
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

    private fun isEditableDom(pageView: PageView): Boolean {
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
    private fun evaluateJavascript(pageView: PageView, script: String): String? {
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
    private fun pageAnswers(pageView: PageView, expression: String): Boolean =
        evaluateJavascript(pageView, "!!(window.odr && $expression)")?.replace("\"", "") == "true"

    private fun requireTestFile(name: String): File =
        checkNotNull(testFiles[name]) { "test file was not extracted: $name" }

    private fun uriOf(file: File): Uri {
        val appCtx = InstrumentationRegistry.getInstrumentation().targetContext

        return FileProvider.getUriForFile(appCtx, appCtx.packageName + ".provider", file)
    }

    companion object {
        // a cold CI emulator needs more than the 10s this used to wait. more than 30s does not
        // help: what still failed at 60s was the core server failing to bind its port
        private const val EDIT_MODE_TIMEOUT_MS = 30000L

        /** Cut off, so that nothing of it can be applied. */
        private const val UNREADABLE = "{\"version\":3,\"ops\":["

        /** The paragraphs of the page that have text. */
        private const val TEXT_PARAGRAPHS =
            "Array.from(document.querySelectorAll('x-p'))" +
                ".filter(function(p) { return p.textContent.trim() !== ''; })"

        /**
         * Editing turns on before the page has run all its scripts. A tool tapped in between was
         * refused as "not supported": api 30 logged the page's last script after the tap.
         */
        private const val EDITABLE_AND_LOADED =
            "document.readyState === 'complete' && odr.editing.isEnabled()"

        /** Marks the first run of text, inside one paragraph as lite's scope wants it. */
        private const val HIGHLIGHT_FIRST_RUN =
            "(function () {" +
                "var run = Array.prototype.find.call(document.querySelectorAll('x-s')," +
                "  function (e) { return e.textContent.trim(); });" +
                "var range = document.createRange();" +
                "range.selectNodeContents(run);" +
                "var selection = getSelection();" +
                "selection.removeAllRanges();" +
                "selection.addRange(range);" +
                "return odr.editing.format({highlight: '#ffe633'});" +
                "})()"

        /** Puts the caret into the first run of text. */
        private const val CARET_IN_FIRST_RUN =
            "(function () {" +
                "var run = Array.prototype.find.call(document.querySelectorAll('x-s')," +
                "  function (e) { return e.textContent.trim(); });" +
                // a caret from before the page had the focus takes no text, and setting it on
                // the same place again changes nothing
                "getSelection().removeAllRanges();" +
                "getSelection().collapse(run.firstChild, 1);" +
                "return true;" +
                "})()"

        /** The smallest png. */
        private val ONE_PIXEL =
            Base64.decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAA" +
                    "AABJRU5ErkJggg==",
                Base64.DEFAULT,
            )

        // one round trip to the webview, not the state the test waits for: the poll owns that
        private const val JS_ANSWER_TIMEOUT_MS = 10000L

        private const val WINDOW_FOCUS_TIMEOUT_MS = 10000L

        /** Decoding a file a second time and drawing its first page, on a slow emulator. */
        private const val PICTURE_TIMEOUT_MS = 30000L

        // a document already in the cache, translated a second time
        private const val RELOAD_TIMEOUT_MS = 10000L
        private const val PDF = "application/pdf"
        private const val ODT = "application/vnd.oasis.opendocument.text"

        /** Well down the document, and well clear of the last screenful - see the test. */
        private const val READING_POSITION = 0.5f

        /** What the page shows when it reports no page: its webview, scroll, zoom and pages. */
        private const val PAGE_DIAGNOSIS =
            "(function () {" +
                "var pages = document.querySelectorAll('.odr-page');" +
                "function rect(page) {" +
                "  if (!page) return null;" +
                "  var r = page.getBoundingClientRect();" +
                "  return [Math.round(r.top), Math.round(r.bottom), Math.round(r.height)];" +
                "}" +
                "return JSON.stringify({" +
                "  agent: navigator.userAgent.replace(/^.*Chrome\\//, ''), " +
                "  hash: location.hash, count: odr.getPageCount && odr.getPageCount()," +
                "  pages: pages.length, scrollY: window.scrollY, inner: window.innerHeight," +
                "  scrollHeight: document.documentElement.scrollHeight," +
                "  zoom: document.body.style.zoom, single: document.body.hasAttribute('data-odr-page-current')," +
                "  current: document.querySelector('.odr-page-current') &&" +
                "    document.querySelector('.odr-page-current').getAttribute('data-odr-page')," +
                "  first: rect(pages[0]), fourth: rect(pages[3]), last: rect(pages[pages.length - 1])," +
                "  near: document.querySelectorAll('.odr-chunk-near').length" +
                "});" +
                "})()"

        /** How the first paragraph with text that is not above the view begins. */
        private const val TOP_PARAGRAPH =
            "(function () {" +
                "var all = document.querySelectorAll('x-p');" +
                "for (var i = 0; i < all.length; i++) {" +
                "  var text = all[i].textContent.trim();" +
                "  if (text && all[i].getBoundingClientRect().bottom > 4)" +
                "    return text.slice(0, 80);" +
                "}" +
                "return null;" +
                "})()"

        // how long a scroll has to hold before the test counts it as the reading position
        private const val SCROLL_SETTLE_MS = 500L

        /** How long the app may take to learn where the reader is. */
        private const val PLACE_TIMEOUT_MS = 5000L

        private const val DIALOG_TIMEOUT_MS = 10000L

        /** How long a tap's result may take to show before the tap counts as lost. */
        private const val TAP_TIMEOUT_MS = 5000L

        private val testFiles = mutableMapOf<String, File>()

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
