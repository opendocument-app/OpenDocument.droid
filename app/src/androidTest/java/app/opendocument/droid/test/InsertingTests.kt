package app.opendocument.droid.test

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.SystemClock
import android.util.Base64
import android.view.View
import android.widget.ListView
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.isDescendantOfA
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import app.opendocument.droid.R
import app.opendocument.droid.document.InsertedPicture
import app.opendocument.droid.nonfree.Features
import java.io.File
import org.hamcrest.Matcher
import org.hamcrest.Matchers.anyOf
import org.hamcrest.Matchers.not
import org.junit.Assert
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith

/** What the tools put into a document: slides, lists, tables, pictures and comments. */
@LargeTest
@RunWith(AndroidJUnit4::class)
class InsertingTests : DocumentTests() {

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
        onMain { pageView.editor.insertPicture(InsertedPicture(ONE_PIXEL, "image/png")) }
        Assert.assertTrue("a picture should be added", wrote("insertImage"))

        // a dialog can take the selection away, and the page still knows where it was
        pageAnswers(pageView, CARET_IN_FIRST_RUN)
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, "odr.editing.hasCaret()") }
        )
        SystemClock.sleep(300)
        pageAnswers(pageView, "(getSelection().removeAllRanges(), true)")
        onMain { pageView.editor.insertComment("a\nremark", "Somebody") }
        Assert.assertTrue("a comment should be added", wrote("a remark"))
        Assert.assertTrue("edits should be unsaved", documentFragment.hasUnsavedEdits())
    }

    /** The pen takes the selection away, and the page still knows where the caret was. */
    @Test
    fun anInsertPutsThePenDown() {
        Assume.assumeTrue(Features.advancedEditing)
        val (_, pageView) = openForEditing("test.odt")
        pageAnswers(pageView, CARET_IN_FIRST_RUN)
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, "odr.editing.hasCaret()") }
        )
        SystemClock.sleep(300)
        pageAnswers(pageView, "odr.editing.setTool('pen')")

        onView(withTool(R.string.tool_group_insert))
            .withFailureHandler { _, _ -> }
            .perform(scrollTo(), tapWithoutTouch())
        onView(withTool(R.string.tool_insert_table)).perform(scrollTo(), tapWithoutTouch())

        Assert.assertTrue(
            "a table should be added",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(pageView, "odr.editing.getOperations().indexOf('insertTable') >= 0")
            },
        )
        Assert.assertTrue(pageAnswers(pageView, "odr.editing.getTool() === null"))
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
        /** The smallest png. */
        val ONE_PIXEL =
            Base64.decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAA" +
                    "AABJRU5ErkJggg==",
                Base64.DEFAULT,
            )
    }
}
