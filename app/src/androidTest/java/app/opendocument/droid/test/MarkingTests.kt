package app.opendocument.droid.test

import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.espresso.matcher.ViewMatchers.isNotSelected
import androidx.test.espresso.matcher.ViewMatchers.isSelected
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.droid.R
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.ui.widget.DocumentAction
import app.opendocument.droid.ui.widget.EditingTools
import app.opendocument.droid.ui.widget.PageView
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.junit.Assert
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith

/** The tools that mark a pdf, sign it, and draw in a document. */
@LargeTest
@RunWith(AndroidJUnit4::class)
class MarkingTests : DocumentTests() {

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
}
