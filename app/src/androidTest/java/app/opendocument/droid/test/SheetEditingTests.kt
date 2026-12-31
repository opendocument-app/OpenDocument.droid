package app.opendocument.droid.test

import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isPlatformPopup
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.droid.R
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.ui.widget.PageView
import com.google.android.material.tabs.TabLayout
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith

/** Editing the cells, the rows and the sheets of a workbook. */
@LargeTest
@RunWith(AndroidJUnit4::class)
class SheetEditingTests : DocumentTests() {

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

        InstrumentationRegistry.getInstrumentation().runOnMainSync { pageView.editor.undo() }
        Assert.assertTrue(
            "undo should bring it back",
            waitFor(EDIT_MODE_TIMEOUT_MS) { names().firstOrNull() == added },
        )
    }
}
