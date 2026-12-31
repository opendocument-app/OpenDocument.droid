package app.opendocument.droid.test

import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.droid.R
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.ui.widget.DocumentAction
import java.util.concurrent.atomic.AtomicReference
import org.hamcrest.Matcher
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.not
import org.junit.Assert
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith

/** All pages, slides or sheets at once. */
@LargeTest
@RunWith(AndroidJUnit4::class)
class OverviewTests : DocumentTests() {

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
            activity.onDocumentAction(DocumentAction.EDIT)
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
            activity.onDocumentAction(DocumentAction.OVERVIEW)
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

    private companion object {
        /** Decoding a file a second time and drawing its first page, on a slow emulator. */
        const val PICTURE_TIMEOUT_MS = 30000L
    }
}
