package app.opendocument.droid.test

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.SystemClock
import android.util.Base64
import android.view.View
import android.widget.ListView
import androidx.annotation.StringRes
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.intent.Intents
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
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withEffectiveVisibility
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withParent
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.droid.R
import app.opendocument.droid.document.InsertedPicture
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.settings.PaginationSetting
import app.opendocument.droid.ui.SnackbarHelper
import app.opendocument.droid.ui.widget.DocumentAction
import app.opendocument.droid.ui.widget.EditingTools
import app.opendocument.droid.ui.widget.PageView
import com.google.android.material.tabs.TabLayout
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.hamcrest.Matcher
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.anyOf
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.json.JSONArray
import org.junit.Assert
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith

/** The edit mode and its tools. */
@LargeTest
@RunWith(AndroidJUnit4::class)
class EditingTests : DocumentTests() {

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
            page.editor.requestDocumentColors {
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
            pageView.editor.keepSelection()
            pageView.editor.insertPicture(InsertedPicture(ONE_PIXEL, "image/png", "1cm", "1cm"))
        }
        Assert.assertTrue("a picture should be added", wrote("insertImage"))

        pageAnswers(pageView, CARET_IN_FIRST_RUN)
        instrumentation.runOnMainSync {
            pageView.editor.keepSelection()
            pageView.editor.insertComment("a remark", "Somebody")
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
            onMain { activity.onDocumentAction(DocumentAction.EDIT) }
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

    /** What is taken back in a pdf can be put back, and the bar offers what the page can. */
    @Test
    fun aMarkIsUndoneAndRedone() {
        val activity = mainActivityActivityTestRule.activity
        val fragment = loadDocument(activity, requireTestFile("dummy.pdf"))
        val pageView = checkNotNull(fragment.pageView)
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, "odr.annotation") })
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            activity.onDocumentAction(DocumentAction.EDIT)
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
                activity.onDocumentAction(DocumentAction.PAGE_MARGINS)
            }
            onView(withText(android.R.string.cancel)).inRoot(isDialog()).perform(tapWithoutTouch())
            Assert.assertEquals(margins, PaginationSetting.isEnabled(activity))
            Assert.assertSame(original, fragment.lastDocument)
            Assert.assertTrue(fragment.hasUnsavedEdits())
        } finally {
            PaginationSetting.setEnabled(activity, margins)
        }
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

    private companion object {
        /** The paragraphs of the page that have text. */
        const val TEXT_PARAGRAPHS =
            "Array.from(document.querySelectorAll('x-p'))" +
                ".filter(function(p) { return p.textContent.trim() !== ''; })"

        /** The smallest png. */
        val ONE_PIXEL =
            Base64.decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAA" +
                    "AABJRU5ErkJggg==",
                Base64.DEFAULT,
            )
    }
}
