package app.opendocument.droid.test

import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.droid.R
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.settings.PaginationSetting
import app.opendocument.droid.ui.widget.DocumentAction
import java.io.File
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith

/** The edit mode: how it starts, how far an edit reaches, and what becomes of it. */
@LargeTest
@RunWith(AndroidJUnit4::class)
class EditingTests : DocumentTests() {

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
}
