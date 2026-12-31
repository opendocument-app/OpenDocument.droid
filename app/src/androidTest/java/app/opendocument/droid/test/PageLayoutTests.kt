package app.opendocument.droid.test

import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.droid.R
import app.opendocument.droid.document.ReadingPosition
import app.opendocument.droid.library.RecentDocumentsUtil
import app.opendocument.droid.settings.PageByPageSetting
import app.opendocument.droid.settings.PaginationSetting
import app.opendocument.droid.settings.ReviewInvitation
import app.opendocument.droid.ui.widget.DocumentAction
import app.opendocument.droid.ui.widget.PageView
import com.google.android.material.tabs.TabLayout
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.hamcrest.Matchers.not
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith

/** Margins, one page at a time, printing, and the place the reader is at. */
@LargeTest
@RunWith(AndroidJUnit4::class)
class PageLayoutTests : DocumentTests() {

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
                activity.onDocumentAction(DocumentAction.PAGE_MARGINS)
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
                activity.onDocumentAction(DocumentAction.PAGE_MARGINS)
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
                activity.onDocumentAction(DocumentAction.PAGE_MARGINS)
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
                fragment.display.renderAgain()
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
                activity.onDocumentAction(DocumentAction.PAGE_BY_PAGE)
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
                pageView.pages.show(2)
                pageView.pages.show(1)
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

    private fun forgetRecent(vararg testFiles: File) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (testFile in testFiles) {
            RecentDocumentsUtil.removeRecentDocument(context, uriOf(testFile))
        }
    }

    /** Scrolls to the middle and answers the paragraph at the top, once that stands still. */
    private fun readToTheMiddle(pageView: PageView): String {
        var top: String? = null
        val scrolled =
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                evaluateJavascript(
                    pageView,
                    "window.scrollTo(0, $MIDDLE); $CUT_THE_TOP_LINE_IN_HALF",
                )
                SystemClock.sleep(SCROLL_SETTLE_MS)
                top = evaluateJavascript(pageView, TOP_PARAGRAPH)
                SystemClock.sleep(SCROLL_SETTLE_MS)
                top?.startsWith("\"") == true &&
                    evaluateJavascript(pageView, IS_LAID_OUT) == "true" &&
                    evaluateJavascript(pageView, TOP_PARAGRAPH) == top &&
                    evaluateJavascript(pageView, IS_IN_THE_MIDDLE) == "true"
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

    private companion object {
        // a document already in the cache, translated a second time
        const val RELOAD_TIMEOUT_MS = 10000L

        const val PDF = "application/pdf"

        const val ODT = "application/vnd.oasis.opendocument.text"

        /** Well down the document, and well clear of the last screenful - see the test. */
        const val MIDDLE = "(document.documentElement.scrollHeight - window.innerHeight) / 2"

        /** No more so where the text was laid out after the scroll. */
        const val IS_IN_THE_MIDDLE =
            "window.scrollY > 100 &&" +
                " Math.abs(window.scrollY - $MIDDLE) < window.innerHeight / 2"

        /** Until then, text further down than the laid out pages still moves. */
        const val IS_LAID_OUT = "!document.querySelector('[aria-busy]')"

        /** What the page shows when it reports no page: its webview, scroll, zoom and pages. */
        const val PAGE_DIAGNOSIS =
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

        /** The first paragraph with text that is not above the view. */
        const val TOP_ELEMENT =
            "Array.from(document.querySelectorAll('x-p')).find(function (p) {" +
                "  return p.textContent.trim() && p.getBoundingClientRect().bottom > 4;" +
                "})"

        /** How it begins. */
        const val TOP_PARAGRAPH =
            "(function () {" +
                "var top = $TOP_ELEMENT;" +
                "return top ? top.textContent.trim().slice(0, 80) : null;" +
                "})()"

        /** At the edge of a line, a part of a pixel decides which one is at the top. */
        const val CUT_THE_TOP_LINE_IN_HALF =
            "(function () {" +
                "var top = $TOP_ELEMENT;" +
                "if (!top) return;" +
                "var box = top.getBoundingClientRect();" +
                "window.scrollBy(0, box.top + box.height / 2);" +
                "})()"

        /** How long the app may take to learn where the reader is. */
        const val PLACE_TIMEOUT_MS = 5000L
    }
}
