package app.opendocument.droid.test

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.children
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import app.opendocument.droid.R
import app.opendocument.droid.document.IdentifiedFile
import app.opendocument.droid.files.UploadOnCloseProvider
import app.opendocument.droid.library.OpenDocument
import app.opendocument.droid.library.OpenDocuments
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.widget.DocumentAction
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.not
import org.junit.Assert
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith

/** Several documents open at once, one after the other or side by side. */
@LargeTest
@RunWith(AndroidJUnit4::class)
class OpenDocumentsTests : DocumentTests() {

    @Test
    fun anotherFileLeavesTheFirstOneOpenWithItsEdits() {
        val activity = mainActivityActivityTestRule.activity
        val (first, pageView) = openForEditing("test.odt")
        val id = requireNotNull(first.openId)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        // at once: no checkpoint is due yet
        openNext("style-various-1.docx")

        val documents = openDocuments()
        Assert.assertEquals(
            listOf("test.odt", "style-various-1.docx"),
            documents.map { it.file.filename },
        )
        Assert.assertTrue("the first has unsaved edits", documents[0].hasUnsavedEdits)
        Assert.assertFalse(documents[1].hasUnsavedEdits)
        Assert.assertFalse("the edit mode ends", requireNotNull(documentFragment()).isEditing())

        onMain { activity.switcher.show(id) }
        val back = awaitDocumentWith("KEPTWORD")
        Assert.assertTrue(back.hasUnsavedEdits())
        Assert.assertTrue("goes on being edited", awaitEditingTools())

        // opened again it is shown, not opened twice
        openNext("style-various-1.docx")
        onMain { activity.loadUri(uriOf(requireTestFile("test.odt"))) }
        awaitDocumentWith("KEPTWORD")
        Assert.assertEquals(2, openDocuments().size)
    }

    @Test
    fun closingAnOpenDocumentWithEditsAsks() {
        val activity = mainActivityActivityTestRule.activity
        val (first, pageView) = openForEditing("test.odt")
        val id = requireNotNull(first.openId)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        openNext("style-various-1.docx")

        onMain { activity.switcher.close(id) }
        awaitViewWithText(R.string.alert_unsaved_changes)
        Assert.assertEquals("not closed before the answer", 2, openDocuments().size)
        onView(withText(R.string.alert_discard_changes))
            .inRoot(isDialog())
            .perform(tapWithoutTouch())

        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { openDocuments().size == 1 })
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { checkpoints().list().isEmpty() })
        Assert.assertEquals(
            "style-various-1.docx",
            documentFragment()?.lastDocument?.file?.filename,
        )
    }

    @Test
    fun closingTheShownDocumentShowsTheOneBefore() {
        val activity = mainActivityActivityTestRule.activity
        loadDocument(activity, requireTestFile("test.odt"))
        openNext("style-various-1.docx")

        val shown = requireNotNull(documentFragment()?.openId)
        onMain { activity.switcher.close(shown) }
        Assert.assertTrue(
            waitForOnMain(EDIT_MODE_TIMEOUT_MS) {
                documentFragment()?.lastDocument?.file?.filename == "test.odt"
            }
        )
        Assert.assertEquals(1, openDocuments().size)
    }

    @Test
    fun backClosesTheShownDocumentAndLeavesTheOthersOpen() {
        val activity = mainActivityActivityTestRule.activity
        loadDocument(activity, requireTestFile("test.odt"))
        openNext("style-various-1.docx")

        onMain { activity.onBackPressedDispatcher.onBackPressed() }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { documentFragment() == null })
        Assert.assertEquals(listOf("test.odt"), openDocuments().map { it.file.filename })

        awaitViewWithText(R.string.open_document_state)
        onView(withText(R.string.open_document_state)).perform(tapWithoutTouch())
        Assert.assertTrue(
            waitForOnMain(EDIT_MODE_TIMEOUT_MS) {
                documentFragment()?.lastDocument?.file?.filename == "test.odt"
            }
        )
    }

    @Test
    fun theOpenDocumentsAreListed() {
        val activity = mainActivityActivityTestRule.activity
        loadDocument(activity, requireTestFile("test.odt"))
        onView(withId(R.id.document_actions_open)).check(matches(not(isDisplayed())))
        onView(withId(R.id.open_document_tabs)).check(matches(not(isDisplayed())))
        openNext("style-various-1.docx")

        if (activity.isWide) {
            onView(withId(R.id.open_document_tabs)).check(matches(isDisplayed()))
            onView(allOf(withId(R.id.document_tab_name), withText("test.odt"))).tapUntil {
                documentFragment()?.lastDocument?.file?.filename != "style-various-1.docx"
            }
        } else {
            onView(withId(R.id.open_document_tabs)).check(matches(not(isDisplayed())))
            // a slow tap turns into a long press, which goes to the document before
            onView(withId(R.id.document_actions_open)).tapUntil {
                holds { onView(withText(R.string.open_documents)).check(matches(isDisplayed())) }
            }
            onView(allOf(withId(R.id.landing_tile_name), withText("test.odt"))).tapUntil {
                documentFragment()?.lastDocument?.file?.filename != "style-various-1.docx"
            }
        }
        Assert.assertTrue(
            waitForOnMain(EDIT_MODE_TIMEOUT_MS) {
                documentFragment()?.lastDocument?.file?.filename == "test.odt"
            }
        )
    }

    @Test
    fun aMouseOverATabBringsUpItsCross() {
        val activity = mainActivityActivityTestRule.activity
        Assume.assumeTrue(activity.isWide)
        loadDocument(activity, requireTestFile("test.odt"))
        openNext("style-various-1.docx")
        val tabs = activity.findViewById<ViewGroup>(R.id.open_document_tabs)
        fun hidden(): View? =
            tabs.children.firstOrNull {
                it.findViewById<TextView>(R.id.document_tab_name)?.text == "test.odt"
            }
        fun crossShows(): Boolean {
            var shows = false
            onMain {
                shows = hidden()?.findViewById<View>(R.id.document_tab_close)?.isShown == true
            }
            return shows
        }
        // Android 14 crashes on an ACTION_HOVER_ENTER for a pointer that is there already, and
        // makes one out of a move where it is not
        fun hover(view: View, x: Float, action: Int = MotionEvent.ACTION_HOVER_MOVE) {
            val at = IntArray(2)
            view.getLocationOnScreen(at)
            val now = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(now, now, action, at[0] + x, at[1] + view.height / 2f, 0)
            event.source = InputDevice.SOURCE_MOUSE
            instrumentation.uiAutomation.injectInputEvent(event, true)
            event.recycle()
        }
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { hidden()?.let { it.width > 0 && it.isShown } == true }
        )
        val tab = requireNotNull(hidden())
        Assert.assertFalse(crossShows())

        hover(tab, 20f)
        hover(tab, 21f)
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { crossShows() })

        val onCross = tab.width - 10f
        hover(tab, onCross)
        hover(tab, onCross - 1)
        // changes nothing the tabs show
        onMain { OpenDocuments.all(activity).forEach { it.touch() } }
        SystemClock.sleep(200)
        Assert.assertTrue("it stays under the pointer", crossShows())

        val container = activity.findViewById<View>(R.id.document_container)
        hover(container, 50f)
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { !crossShows() })
        hover(container, 50f, MotionEvent.ACTION_HOVER_EXIT)
    }

    /** The page tells of a cell only once it is left. */
    @Test
    fun closingTheShownDocumentAsksAboutAnOpenCell() {
        val activity = mainActivityActivityTestRule.activity
        loadDocument(activity, requireTestFile("test.odt"))
        openNext("spreadsheet-test.ods")
        val id = requireNotNull(documentFragment()?.openId)
        val page = requireNotNull(documentFragment()?.pageView)
        onMain { activity.onDocumentAction(DocumentAction.EDIT) }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(page, EDITABLE_AND_LOADED) })
        evaluateJavascript(
            page,
            "odr.sheet.cellAt(0, 0).dispatchEvent(new MouseEvent('dblclick', {bubbles: true}))",
        )
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(
                    page,
                    "(function(){var e = document.querySelector('.odr-sheet-editor');" +
                        "if (!e) return false; e.value = 'CELLWORD';" +
                        "e.dispatchEvent(new Event('input', {bubbles: true})); return true;})()",
                )
            }
        )
        Assert.assertEquals(false, documentFragment()?.hasUnsavedEdits())

        onMain { activity.switcher.close(id) }
        assertShows(R.string.alert_unsaved_changes)
        Assert.assertEquals(2, openDocuments().size)
        onView(withText(R.string.alert_discard_changes))
            .inRoot(isDialog())
            .perform(tapWithoutTouch())

        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { openDocuments().size == 1 })
        settleCheckpoints()
        Assert.assertTrue(checkpoints().list().isEmpty())
    }

    @Test
    fun aHiddenDocumentIsSavedFromTheQuestion() {
        val activity = mainActivityActivityTestRule.activity
        val target = File.createTempFile("saved", ".odt", activity.cacheDir)
        respondToCreateDocumentWith(target)
        val (first, pageView) = openForEditing("test.odt")
        val id = requireNotNull(first.openId)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        openNext("style-various-1.docx")

        onMain { activity.switcher.close(id) }
        assertShows(R.string.alert_unsaved_changes)
        onView(withText(R.string.action_edit_save)).inRoot(isDialog()).perform(tapWithoutTouch())

        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { target.length() > 0 })
        Assert.assertTrue(contentOf(target).contains("KEPTWORD"))
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { !documentFragment()!!.hasUnsavedEdits() })
    }

    @Test
    fun aCopyOfTheOtherHalfIsOfThatHalf() {
        val activity = mainActivityActivityTestRule.activity
        Assume.assumeTrue(activity.hasRoomForTwo)
        val target = File.createTempFile("copy", ".odt", activity.cacheDir)
        respondToCreateDocumentWith(target)
        val original = copyOf("test.odt", "changing.odt")
        val (_, firstPage) = openForEditing(original)
        placeCaret(firstPage)
        composeText(firstPage, "FIRSTWORD")
        openNext("style-various-1.docx")
        requireTestFile("style-various-1.docx").copyTo(original, overwrite = true)
        onMain { activity.onDocumentAction(DocumentAction.EDIT) }
        val page = requireNotNull(documentFragment()?.pageView)
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(page, EDITABLE_AND_LOADED) })
        placeCaret(page)
        composeText(page, "FOCUSWORD")
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { documentFragment()?.hasUnsavedEdits() == true }
        )

        toggleSideBySide()
        awaitViewWithText(R.string.action_save_copy)
        onView(withText(R.string.action_save_copy)).perform(click())

        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { target.length() > 0 })
        Assert.assertTrue(contentOf(target).contains("FIRSTWORD"))
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { secondFragment()?.hasUnsavedEdits() == false }
        )
        Assert.assertEquals(true, documentFragment()?.hasUnsavedEdits())
        Assert.assertTrue(shows(documentFragment()?.pageView, "FOCUSWORD"))
    }

    /** The document that makes room is the one that was left, wherever the focus went since. */
    @Test
    fun aFocusThatMovesOnDoesNotCostTheOtherHalfItsEdits() {
        val activity = mainActivityActivityTestRule.activity
        Assume.assumeTrue(activity.hasRoomForTwo)
        val (_, firstPage) = openForEditing("test.odt")
        placeCaret(firstPage)
        composeText(firstPage, "KEPTWORD")
        openNext("style-various-1.docx")
        toggleSideBySide()
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { shows(secondFragment()?.pageView, "KEPTWORD") }
        )
        val edited = requireNotNull(secondFragment()?.openId)
        // leaving takes its time only where the page has to be asked
        onMain { activity.onDocumentAction(DocumentAction.EDIT) }
        Assert.assertEquals(true, documentFragment()?.isEditing())

        onMain {
            activity.loadUri(uriOf(requireTestFile("spreadsheet-test.ods")))
            // on screen already, so this only takes the focus there
            activity.loadUri(uriOf(requireTestFile("test.odt")))
        }

        Assert.assertTrue(
            waitForOnMain(EDIT_MODE_TIMEOUT_MS) {
                documentFragment()?.lastDocument?.file?.filename == "spreadsheet-test.ods"
            }
        )
        Assert.assertEquals(edited, secondFragment()?.openId)
        Assert.assertTrue(shows(secondFragment()?.pageView, "KEPTWORD"))
    }

    @Test
    fun closingADocumentLeavesTheOneOfAnotherWindowThere() {
        val activity = mainActivityActivityTestRule.activity
        loadDocument(activity, requireTestFile("test.odt"))
        val elsewhere = requireNotNull(documentFragment()?.openId)
        openNext("style-various-1.docx")
        val closed = requireNotNull(documentFragment()?.openId)
        val wasAsked = AtomicReference(false)
        val other =
            object : OpenDocuments.Window {
                override fun handOver(id: String, discard: Boolean, onLeft: (Boolean) -> Unit) {
                    wasAsked.set(true)
                    onLeft(false)
                }
            }
        onMain { requireNotNull(OpenDocuments.byId(activity, elsewhere)).attach(other) }

        onMain { activity.switcher.close(closed) }

        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { documentFragment() == null })
        Assert.assertFalse(wasAsked.get())
        Assert.assertEquals(listOf(elsewhere), openDocuments().map { it.id })
        onView(withId(R.id.landing_list)).check(matches(isDisplayed()))
    }

    @Test
    fun aFailureOfOneHalfLeavesTheOther() {
        val activity = mainActivityActivityTestRule.activity
        Assume.assumeTrue(activity.hasRoomForTwo)
        val (_, firstPage) = openForEditing("test.odt")
        placeCaret(firstPage)
        composeText(firstPage, "KEPTWORD")
        openNext("style-various-1.docx")
        toggleSideBySide()
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { shows(secondFragment()?.pageView, "KEPTWORD") }
        )

        val other = requireNotNull(secondFragment())
        onMain { other.outcomes.onPageFailed() }

        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { secondFragment() == null })
        Assert.assertEquals(
            "style-various-1.docx",
            documentFragment()?.lastDocument?.file?.filename,
        )
        // the failed one waits in the list with its edits
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                openDocuments().first { it.file.filename == "test.odt" }.checkpoint != null
            }
        )
    }

    @Test
    fun anotherDocumentWaitsForTheSaveUnderWay() {
        val activity = mainActivityActivityTestRule.activity
        val target = copyOf("test.odt", "saved-switch.odt")
        val (first, pageView) = openForEditing(target)
        val id = requireNotNull(first.openId)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        awaitCheckpoint()

        onMain {
            first.prepareSave {
                first.save(uriOf(target))
                activity.loadUri(uriOf(requireTestFile("style-various-1.docx")))
            }
        }

        Assert.assertTrue(
            waitForOnMain(EDIT_MODE_TIMEOUT_MS) {
                documentFragment()?.lastDocument?.file?.filename == "style-various-1.docx"
            }
        )
        Assert.assertTrue(contentOf(target).contains("KEPTWORD"))
        Assert.assertFalse(openDocuments().first { it.id == id }.hasUnsavedEdits)
        settleCheckpoints()
        Assert.assertTrue(checkpoints().list().isEmpty())

        onMain { activity.switcher.show(id) }
        val back = awaitDocumentWith("KEPTWORD")
        Assert.assertFalse(back.hasUnsavedEdits())
        Assert.assertFalse(back.isApartFromOriginal)
    }

    @Test
    fun bothHalvesAreAskedAboutBeforeEitherIsGivenUp() {
        val activity = mainActivityActivityTestRule.activity
        Assume.assumeTrue(activity.hasRoomForTwo)
        val (_, firstPage) = openForEditing("test.odt")
        placeCaret(firstPage)
        composeText(firstPage, "KEPTWORD")
        openNext("style-various-1.docx")
        onMain { activity.onDocumentAction(DocumentAction.EDIT) }
        val page = requireNotNull(documentFragment()?.pageView)
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(page, EDITABLE_AND_LOADED) })
        placeCaret(page)
        composeText(page, "FOCUSWORD")
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { documentFragment()?.hasUnsavedEdits() == true }
        )
        toggleSideBySide()
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { shows(secondFragment()?.pageView, "KEPTWORD") }
        )

        onMain { activity.onDocumentAction(DocumentAction.NIGHT_MODE) }
        for (answer in listOf(android.R.id.button2, android.R.id.button3)) {
            assertShows(R.string.alert_unsaved_changes)
            onView(withId(answer)).inRoot(isDialog()).perform(tapWithoutTouch())
        }

        Assert.assertTrue(waitFor(DIALOG_TIMEOUT_MS) { activity.hasWindowFocus() })
        Assert.assertEquals(true, documentFragment()?.hasUnsavedEdits())
        Assert.assertEquals(true, secondFragment()?.hasUnsavedEdits())
    }

    @Test
    fun aShownDocumentWithEditsSaysThatItsOriginalChanged() {
        val activity = mainActivityActivityTestRule.activity
        val original = copyOf("test.odt", "changing.odt")
        val (_, pageView) = openForEditing(original)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { documentFragment()?.hasUnsavedEdits() == true }
        )
        requireTestFile("style-various-1.docx").copyTo(original, overwrite = true)

        onMain { activity.loadUri(uriOf(original)) }

        assertSaysThatTheOriginalChanged(original.name)
        Assert.assertTrue(shows(documentFragment()?.pageView, "KEPTWORD"))
        Assert.assertTrue("a save asks where to", documentFragment()!!.isApartFromOriginal)
    }

    @Test
    fun aSaveKeepsWhatAnotherAppWrote() {
        val original = copyOf("test.odt", "written-elsewhere.odt")
        val (fragment, pageView) = openForEditing(original)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() })
        requireTestFile("style-various-1.docx").copyTo(original, overwrite = true)
        val written = original.readBytes()

        onMain { fragment.prepareSave { fragment.save(uriOf(original)) } }

        assertSaysThatTheOriginalChanged(original.name)
        Assert.assertArrayEquals(written, original.readBytes())
        Assert.assertTrue(fragment.hasUnsavedEdits())
        Assert.assertTrue("the next save asks where to", fragment.isApartFromOriginal)
    }

    @Test
    fun onlyDocumentsWithoutEditsCloseThemselves() {
        val file = IdentifiedFile(Uri.EMPTY, "a.odt", null, "odt")
        val long = System.currentTimeMillis() - OpenDocuments.MAX_UNSEEN_MS - 1
        onMain {
            OpenDocuments.add(context, OpenDocument(Uri.parse("a:1"), false, file, seen = long))
            OpenDocuments.add(
                context,
                OpenDocument(Uri.parse("a:2"), false, file, seen = long, checkpoint = "kept"),
            )
            OpenDocuments.add(context, OpenDocument(Uri.parse("a:3"), false, file))
            OpenDocuments.expire(context, System.currentTimeMillis())
        }
        Assert.assertEquals(listOf("a:2", "a:3"), openDocuments().map { it.uri.toString() })
    }

    @Test
    fun twoDocumentsShowSideBySide() {
        val activity = mainActivityActivityTestRule.activity
        Assume.assumeTrue(activity.hasRoomForTwo)

        val (first, pageView) = openForEditing("test.odt")
        val firstId = requireNotNull(first.openId)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        openNext("style-various-1.docx")
        toggleSideBySide()

        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                activity.halves.shownIds.size == 2 && secondFragment() != null
            }
        )
        val left = requireNotNull(documentFragment())
        val right = requireNotNull(secondFragment())
        Assert.assertTrue(
            "the other half has the edits",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                right.lastDocument != null &&
                    pageAnswers(
                        requireNotNull(right.pageView),
                        "document.body.textContent.includes('KEPTWORD')",
                    )
            },
        )
        Assert.assertTrue(activity.halves.isFocused(left))
        Assert.assertFalse(right.isEditing())
        Assert.assertTrue(
            "the first is still served",
            pageAnswers(requireNotNull(left.pageView), "document.body.textContent.length > 0"),
        )

        // a touch brings the bar over, and the edit mode the document was left in
        onView(withId(R.id.document_half_second)).perform(click())
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { activity.halves.isFocused(right) })
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { right.isEditing() })
        onView(withId(R.id.document_half_first)).perform(click())
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { activity.halves.isFocused(left) })
        Assert.assertFalse(right.isEditing())
        Assert.assertTrue("nothing is lost on the way", right.hasUnsavedEdits())

        toggleSideBySide()
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { secondFragment() == null })
        val open = openDocuments().first { it.id == firstId }
        Assert.assertTrue("it lives as its checkpoint", open.checkpoint != null)
    }

    @Test
    fun endingSideBySideKeepsTheToolsOfTheEditMode() {
        val activity = mainActivityActivityTestRule.activity
        Assume.assumeTrue(activity.hasRoomForTwo)
        openTwoSideBySide()
        val page = requireNotNull(documentFragment()?.pageView)
        onMain { activity.onDocumentAction(DocumentAction.EDIT) }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(page, EDITABLE_AND_LOADED) })
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { showsTools() })

        toggleSideBySide()

        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { secondFragment() == null })
        Assert.assertEquals(true, documentFragment()?.isEditing())
        Assert.assertTrue("the tools stay", showsTools())
    }

    @Test
    fun aSharedLookChangesInBothHalves() {
        val activity = mainActivityActivityTestRule.activity
        Assume.assumeTrue(activity.hasRoomForTwo)
        openTwoSideBySide()
        val halves = activity.halves.all
        fun allowDarkening() = halves.map { requireNotNull(it.pageView).isDarkeningAllowed }

        val allowed = allowDarkening()
        onMain { activity.onDocumentAction(DocumentAction.DOCUMENT_DARKENING) }
        Assert.assertEquals(allowed.map { !it }, allowDarkening())
        onMain { activity.onDocumentAction(DocumentAction.DOCUMENT_DARKENING) }

        for (action in listOf(DocumentAction.PAGE_MARGINS, DocumentAction.PAGE_BY_PAGE)) {
            // there and back, as both are kept
            repeat(2) {
                val shown = halves.map { it.lastDocument }
                onMain { activity.onDocumentAction(action) }
                Assert.assertTrue(
                    "$action should render both again",
                    waitFor(EDIT_MODE_TIMEOUT_MS) {
                        halves.zip(shown).all { (half, before) -> half.lastDocument !== before }
                    },
                )
            }
        }
    }

    @Test
    fun aDocumentAnotherAppOpensLeadsBackThereAlsoWithItsEdits() {
        val activity = mainActivityActivityTestRule.activity
        val (_, pageView) = openForEditing("test.odt")
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        openNext("style-various-1.docx")
        onMain { activity.onBackPressedDispatcher.onBackPressed() }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { documentFragment() == null })

        val intent = Intent(Intent.ACTION_VIEW, uriOf(requireTestFile("test.odt")))
        onMain {
            instrumentation.callActivityOnNewIntent(activity, intent)
        }
        awaitDocumentWith("KEPTWORD")
        onMain { activity.onBackPressedDispatcher.onBackPressed() }
        assertShows(R.string.alert_unsaved_changes)
        onView(withId(android.R.id.button2)).inRoot(isDialog()).perform(tapWithoutTouch())

        Assert.assertTrue(
            "back leads to the other app",
            waitFor(EDIT_MODE_TIMEOUT_MS) { activity.isFinishing },
        )
    }

    @Test
    fun bothHalvesKeepTheirEditsAsTheScreenIsMadeAnew() {
        val activity = mainActivityActivityTestRule.activity
        Assume.assumeTrue(activity.hasRoomForTwo)

        val (_, firstPage) = openForEditing("test.odt")
        placeCaret(firstPage)
        composeText(firstPage, "FIRSTWORD")
        openNext("style-various-1.docx")
        toggleSideBySide()
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { secondFragment()?.lastDocument != null })
        onView(withId(R.id.document_half_second)).perform(click())
        val otherPage = requireNotNull(secondFragment()?.pageView)
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(otherPage, EDITABLE_AND_LOADED) }
        )
        placeCaret(otherPage)
        composeText(otherPage, "THIRDWORD")
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(otherPage, "document.body.textContent.includes('THIRDWORD')")
            }
        )
        onView(withId(R.id.document_half_first)).perform(click())
        onMain { activity.onDocumentAction(DocumentAction.EDIT) }
        val secondPage = requireNotNull(documentFragment()?.pageView)
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(secondPage, EDITABLE_AND_LOADED) }
        )
        placeCaret(secondPage)
        composeText(secondPage, "SECONDWORD")
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { documentFragment()?.hasUnsavedEdits() == true }
        )

        recreate(activity)
        fun shows(fragment: DocumentFragment?, word: String) =
            fragment?.pageView?.let {
                pageAnswers(it, "document.body.textContent.includes('$word')")
            } == true
        // one question after the other
        Assert.assertTrue(
            waitFor(2 * EDIT_MODE_TIMEOUT_MS) {
                val areRestored =
                    shows(documentFragment(), "SECONDWORD") && shows(secondFragment(), "THIRDWORD")
                if (!areRestored) {
                    holds {
                        onView(withText(R.string.checkpoint_restore))
                            .inRoot(isDialog())
                            .perform(click())
                    }
                }
                areRestored
            }
        )
        Assert.assertEquals(2, openDocuments().size)
    }

    @Test
    fun aChangedOriginalIsNoticedOnTheWayBack() {
        val activity = mainActivityActivityTestRule.activity
        val original = File(requireTestFile("test.odt").parentFile, "changing.odt")
        requireTestFile("test.odt").copyTo(original, overwrite = true)
        val (first, pageView) = openForEditing(original)
        val id = requireNotNull(first.openId)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")

        openNext("dummy.pdf")
        onMain { activity.switcher.show(id) }
        val back = awaitDocumentWith("KEPTWORD")
        Assert.assertFalse(requireNotNull(back.lastRequest).originChanged)

        openNext("dummy.pdf")
        requireTestFile("style-various-1.docx").copyTo(original, overwrite = true)
        onMain { activity.switcher.show(id) }
        val again = awaitDocumentWith("KEPTWORD")
        Assert.assertTrue(
            "a save would overwrite the newer file",
            requireNotNull(again.lastRequest).originChanged,
        )
        assertSaysThatTheOriginalChanged(original.name)
        original.delete()
    }

    @Test
    fun aChangedOriginalIsLoadedAgainWhereNothingWasEdited() {
        val activity = mainActivityActivityTestRule.activity
        val original = File(requireTestFile("test.odt").parentFile, "changing.odt")
        requireTestFile("test.odt").copyTo(original, overwrite = true)
        val id = requireNotNull(loadDocument(activity, original).openId)

        openNext("dummy.pdf")
        requireTestFile("style-various-1.docx").copyTo(original, overwrite = true)
        onMain { activity.switcher.show(id) }
        awaitDocumentWith("Table of Contents")

        // what cannot be read leaves the copy there is
        openNext("dummy.pdf")
        original.delete()
        onMain { activity.switcher.show(id) }
        awaitDocumentWith("Table of Contents")

        openNext("dummy.pdf")
        val bytes = requireTestFile("test.odt").readBytes()
        original.writeBytes(bytes.copyOf(bytes.size / 2))
        onMain { activity.switcher.show(id) }
        val back = awaitDocumentWith("Table of Contents")
        Assert.assertTrue(requireNotNull(back.lastRequest).originChanged)
        original.delete()
    }

    /** As the file manager does with a file that was changed meanwhile. */
    @Test
    fun aShownDocumentIsReadAgainWhenItIsOpenedAgain() {
        val activity = mainActivityActivityTestRule.activity
        val original = File(requireTestFile("test.odt").parentFile, "changing.odt")
        requireTestFile("test.odt").copyTo(original, overwrite = true)
        loadDocument(activity, original)

        requireTestFile("style-various-1.docx").copyTo(original, overwrite = true)
        onMain { activity.loadUri(uriOf(original)) }
        awaitDocumentWith("Table of Contents")
        Assert.assertEquals(1, openDocuments().size)
        original.delete()
    }

    /** Where the provider tells when a file changed, one look at that is enough. */
    @Test
    fun anUnchangedOriginalIsNotReadAgain() {
        val activity = mainActivityActivityTestRule.activity
        val authority = instrumentation.context.packageName + ".uploadonclose"
        val control = Uri.parse("content://$authority.control")
        val uri = Uri.parse("content://$authority/plain/dated.odt")
        fun call(method: String, arg: String?, extras: Bundle?) =
            requireNotNull(context.contentResolver.call(control, method, arg, extras))
        fun put(name: String) =
            call(
                UploadOnCloseProvider.METHOD_PUT,
                "dated.odt",
                Bundle().apply {
                    putByteArray(
                        UploadOnCloseProvider.EXTRA_BYTES,
                        requireTestFile(name).readBytes(),
                    )
                },
            )
        fun reads() =
            call(UploadOnCloseProvider.METHOD_READS, null, null)
                .getInt(UploadOnCloseProvider.EXTRA_RESULT)

        put("test.odt")
        call(
            UploadOnCloseProvider.METHOD_GRANT,
            uri.toString(),
            Bundle().apply { putString(UploadOnCloseProvider.EXTRA_PACKAGE, context.packageName) },
        )
        onMain { activity.loadUri(uri) }
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { documentFragment()?.lastDocument != null }
        )
        val id = requireNotNull(documentFragment()?.openId)

        openNext("dummy.pdf")
        val before = reads()
        onMain { activity.switcher.show(id) }
        awaitDocumentWith("simple test document")
        Assert.assertEquals(before, reads())

        openNext("dummy.pdf")
        put("style-various-1.docx")
        onMain { activity.switcher.show(id) }
        awaitDocumentWith("Table of Contents")
    }

    /** The picker for a new document answers with [target]. */
    private fun respondToCreateDocumentWith(target: File) {
        Intents.intending(hasAction(Intent.ACTION_CREATE_DOCUMENT))
            .respondWith(
                Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uriOf(target)))
            )
    }

    /** Not by a touch, which a slow device turns into a long press. The edit bar has tabs too. */
    private fun showsTools() = holds {
        onView(withId(R.id.editing_tools)).check(matches(isDisplayed()))
    }

    private fun openTwoSideBySide() {
        loadDocument(mainActivityActivityTestRule.activity, requireTestFile("test.odt"))
        openNext("style-various-1.docx")
        toggleSideBySide()
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { secondFragment()?.lastDocument != null })
    }

    private fun toggleSideBySide() {
        onView(allOf(withId(R.id.document_side_by_side), isDisplayed())).perform(tapWithoutTouch())
    }

    private fun secondFragment() = fragmentWithTag("second_document_fragment")
}
