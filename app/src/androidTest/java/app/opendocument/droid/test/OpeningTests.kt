package app.opendocument.droid.test

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withClassName
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.core.Odr
import app.opendocument.droid.R
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.ui.SnackbarHelper
import app.opendocument.droid.ui.widget.DocumentAction
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.not
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith

/** Opening a document, and the ones that do not open. */
@LargeTest
@RunWith(AndroidJUnit4::class)
class OpeningTests : DocumentTests() {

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
            open.forgetPassword()
            activity.switcher.show(id)
        }
        assertShows(R.string.toast_error_password_protected)
        onView(withId(android.R.id.button2)).inRoot(isDialog()).perform(tapWithoutTouch())
        Assert.assertTrue(waitFor(DIALOG_TIMEOUT_MS) { activity.hasWindowFocus() })

        onMain { activity.switcher.show(id) }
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
                activity.onDocumentAction(DocumentAction.SAVE)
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

    private companion object {
        /** Marks the first run of text, inside one paragraph as lite's scope wants it. */
        const val HIGHLIGHT_FIRST_RUN =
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
    }
}
