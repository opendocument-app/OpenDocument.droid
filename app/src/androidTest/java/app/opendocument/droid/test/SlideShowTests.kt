package app.opendocument.droid.test

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.droid.settings.ReviewInvitation
import app.opendocument.droid.ui.widget.DocumentAction
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith

/** Presenting a document. */
@LargeTest
@RunWith(AndroidJUnit4::class)
class SlideShowTests : DocumentTests() {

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
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, showsSlide(1)) })

        // a show that started again would be back at the first slide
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
            activity.onDocumentAction(DocumentAction.PRESENT)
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
}
