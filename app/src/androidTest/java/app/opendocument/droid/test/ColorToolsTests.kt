package app.opendocument.droid.test

import android.graphics.Color
import android.os.SystemClock
import android.view.View
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.hasSibling
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withParent
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.droid.R
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.ui.widget.EditingTools
import app.opendocument.droid.ui.widget.PageView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.hamcrest.Matcher
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.Assert
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith

/** The colours the tools apply, and the palette they come from. */
@LargeTest
@RunWith(AndroidJUnit4::class)
class ColorToolsTests : DocumentTests() {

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

    private companion object {
        /** The paragraphs of the page that have text. */
        const val TEXT_PARAGRAPHS =
            "Array.from(document.querySelectorAll('x-p'))" +
                ".filter(function(p) { return p.textContent.trim() !== ''; })"
    }
}
