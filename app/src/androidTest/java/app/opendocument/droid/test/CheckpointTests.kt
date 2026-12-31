package app.opendocument.droid.test

import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.core.Odr
import app.opendocument.droid.R
import app.opendocument.droid.library.Checkpoint
import app.opendocument.droid.library.Checkpoints
import app.opendocument.droid.settings.PaginationSetting
import app.opendocument.droid.ui.SnackbarHelper
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.MainActivity
import app.opendocument.droid.ui.widget.DocumentAction
import app.opendocument.droid.ui.widget.PageView
import java.io.File
import java.net.URL
import java.util.concurrent.atomic.AtomicReference
import org.hamcrest.Matchers.not
import org.json.JSONObject
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith

/** Unsaved edits that outlive the page, the screen or the app. */
@LargeTest
@RunWith(AndroidJUnit4::class)
class CheckpointTests : DocumentTests() {

    /** A workbook gets a sheet, moves it and deletes it, and its tabs follow; undo too. */
    @Test
    fun editsAreKeptAndRestoredAfterTheAppIsGone() {
        val (_, pageView) = openForEditing("test.odt")
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        val kept = awaitCheckpoint()
        Assert.assertEquals("test.odt", kept.filename)

        startAgain()
        restoreFromDialog()

        val fragment = awaitDocumentWith("KEPTWORD")
        Assert.assertTrue("it is not saved yet", fragment.hasUnsavedEdits())
        Assert.assertTrue("and goes on being edited", awaitEditingTools())
        Assert.assertFalse(requireNotNull(fragment.lastRequest).originChanged)

        // saved without another edit
        val target = File(requireTestFile("test.odt").parentFile, "restored.odt")
        target.writeText("")
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            fragment.prepareSave { fragment.save(uriOf(target)) }
        }
        Assert.assertTrue(
            "a save should remove the checkpoint",
            waitFor(EDIT_MODE_TIMEOUT_MS) { checkpoints().list().isEmpty() },
        )
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { !fragment.hasUnsavedEdits() })
        Assert.assertTrue("with the edits in it", contentOf(target).contains("KEPTWORD"))
        target.delete()
    }

    @Test
    fun aRestoredDocumentSaysThatItsOriginalChanged() {
        val original = File(requireTestFile("test.odt").parentFile, "changing.odt")
        requireTestFile("test.odt").copyTo(original, overwrite = true)
        val (_, pageView) = openForEditing(original)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        awaitCheckpoint()

        requireTestFile("style-various-1.docx").copyTo(original, overwrite = true)
        startAgain()
        restoreFromDialog()

        val fragment = awaitDocumentWith("KEPTWORD")
        Assert.assertTrue(requireNotNull(fragment.lastRequest).originChanged)
        assertSaysThatTheOriginalChanged(requireNotNull(fragment.lastFilename))
        original.delete()
    }

    @Test
    fun editsAreKeptAsTheScreenIsMadeAnew() {
        val (_, pageView) = openForEditing("test.odt")
        placeCaret(pageView)
        composeText(pageView, "FIRSTWORD")
        recreate(mainActivityActivityTestRule.activity)
        restoreFromDialog()

        val restored = requireNotNull(awaitDocumentWith("FIRSTWORD").pageView)
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(restored, EDITABLE_AND_LOADED) }
        )
        placeCaret(restored)
        composeText(restored, "SECONDWORD")
        recreate(requireNotNull(resumedMainActivity()))
        restoreFromDialog()

        awaitDocumentWith("SECONDWORD")
        Assert.assertEquals("one checkpoint for one document", 1, checkpoints().list().size)
    }

    /** Its timer may be due by then, and what it kept would take the place of what is offered. */
    @Test
    fun aPageThatIsLeftKeepsItsEditsOnlyOnce() {
        val (_, pageView) = openForEditing("test.odt")
        placeCaret(pageView)
        composeText(pageView, "FIRSTWORD")
        recreate(mainActivityActivityTestRule.activity)
        restoreFromDialog()

        val restored = requireNotNull(awaitDocumentWith("FIRSTWORD").pageView)
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(restored, EDITABLE_AND_LOADED) }
        )
        placeCaret(restored)
        composeText(restored, "SECONDWORD")
        onMain { restored.evaluateJavascript(BUSY_FOR_A_WHILE, null) }
        recreate(requireNotNull(resumedMainActivity()))
        restoreFromDialog()

        awaitDocumentWith("SECONDWORD")
    }

    @Test
    fun undoingALaterEditLeavesTheRestoredOnes() {
        val (_, pageView) = openForEditing("test.odt")
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        val first = awaitCheckpoint()
        startAgain()
        restoreFromDialog()

        val fragment = awaitDocumentWith("KEPTWORD")
        val restored = requireNotNull(fragment.pageView)
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(restored, EDITABLE_AND_LOADED) }
        )
        placeCaret(restored)
        composeText(restored, "LATERWORD")
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                checkpoints()
                    .read(first.id)
                    ?.let { contentOf(it.document) }
                    ?.contains("LATERWORD") == true
            }
        )
        // the checkpoint it came from is replaced, and the page still has its document
        Assert.assertFalse(first.document.exists())
        val served = URL(requireNotNull(pageUrl(restored))).readText()
        Assert.assertTrue(served.contains("KEPTWORD"))

        waitFor(EDIT_MODE_TIMEOUT_MS) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { restored.editor.undo() }
            pageAnswers(restored, "document.body.innerText.indexOf('LATERWORD') < 0")
        }
        Assert.assertTrue(
            "the checkpoint should go back to what was restored",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                checkpoints()
                    .read(first.id)
                    ?.let { contentOf(it.document) }
                    ?.let {
                        it.contains("KEPTWORD") && !it.contains("LATERWORD")
                    } == true
            },
        )
        Assert.assertTrue(fragment.hasUnsavedEdits())
    }

    @Test
    fun aRefusedCheckpointIsToldOnceAndTriedAgain() {
        val (_, pageView) = openForEditing("test.odt")
        // a file where the folder belongs refuses every write
        val folder = File(mainActivityActivityTestRule.activity.noBackupFilesDir, "checkpoints")
        folder.deleteRecursively()
        folder.writeText("")
        try {
            placeCaret(pageView)
            composeText(pageView, "KEPTWORD")
            assertSaysThatEditsAreNotKept()
        } finally {
            folder.delete()
        }
        // without another edit
        awaitCheckpoint(EDIT_MODE_TIMEOUT_MS * 2)

        folder.deleteRecursively()
        folder.writeText("")
        try {
            composeText(pageView, "OTHERWORD")
            assertSaysThatEditsAreNotKept()
        } finally {
            folder.delete()
        }
    }

    private fun assertSaysThatEditsAreNotKept() {
        Assert.assertTrue(
            "it should offer to save a copy",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                holds { onView(withText(R.string.action_save_copy)).check(matches(isDisplayed())) }
            },
        )
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            SnackbarHelper.dismiss(mainActivityActivityTestRule.activity)
        }
    }

    @Test
    fun discardedEditsAreNotKept() {
        val (fragment, pageView) = openForEditing("test.odt")
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        awaitCheckpoint()

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            fragment.forgetDiscardedEdits()
        }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { checkpoints().list().isEmpty() })
    }

    /** Edits test.odt, leaves without an answer and restores the edits. */
    private fun restoredWith(text: String, file: File = requireTestFile("test.odt")): PageView {
        val (_, pageView) = openForEditing(file)
        placeCaret(pageView)
        composeText(pageView, text)
        awaitCheckpoint()
        startAgain()
        restoreFromDialog()
        val restored = requireNotNull(awaitDocumentWith(text).pageView)
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(restored, EDITABLE_AND_LOADED) }
        )

        return restored
    }

    @Test
    fun aSaveThatFailsLeavesTheCheckpoint() {
        val document = grantedFormulaSheet("refuses-write/kept.ods")
        typeSevenIntoA1(document)
        val activity = mainActivityActivityTestRule.activity
        val fragment = requireNotNull(waitForDocumentFragment(activity, 10000))
        val kept = awaitCheckpoint()
        onMain { activity.onDocumentAction(DocumentAction.SAVE) }

        assertShows(R.string.toast_error_save_failed)
        settleCheckpoints()
        Assert.assertTrue(fragment.hasUnsavedEdits())
        Assert.assertNotNull(checkpoints().read(kept.id))
    }

    /** The page went with its edits: what is written after that must not be a file without them. */
    @Test
    fun aRendererThatDiesLeavesTheCheckpoint() {
        val target = copyOf("test.odt", "died.odt")
        val (fragment, pageView) = openForEditing(target)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        awaitCheckpoint()
        onMain {
            pageView.destroy()
            fragment.prepareSave { fragment.save(uriOf(target)) }
            fragment.outcomes.onPageFailed()
        }

        settleCheckpoints()
        Assert.assertFalse(contentOf(target).contains("KEPTWORD"))
        Assert.assertTrue(contentOf(checkpoints().list().single().document).contains("KEPTWORD"))
        // the question is over what is said about the failure
        awaitViewWithText(R.string.checkpoint_restore)
        onView(withText(R.string.checkpoint_restore)).inRoot(isDialog()).perform(tapWithoutTouch())
        onView(withId(R.id.dialog_broken_file_ok)).inRoot(isDialog()).perform(tapWithoutTouch())
        awaitDocumentWith("KEPTWORD")
        target.delete()
    }

    @Test
    fun aPdfWithoutAMarkIsNotKept() {
        val activity = mainActivityActivityTestRule.activity
        val fragment = loadDocument(activity, requireTestFile("dummy.pdf"))
        onMain { activity.onDocumentAction(DocumentAction.EDIT) }
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                fragment.pageView?.let { pageAnswers(it, "!!(window.odr && odr.annotation)") } ==
                    true
            }
        )
        startAgain()
        settleCheckpoints()
        Assert.assertTrue(checkpoints().list().isEmpty())
    }

    /** The copy that is rendered again has the restored edits. */
    @Test
    fun discardedEditsStayAwayInAnotherLayout() {
        restoredWith("KEPTWORD")
        val activity = requireNotNull(resumedMainActivity())
        val fragment = requireNotNull(waitForDocumentFragment(activity, 10000))
        val margins = PaginationSetting.isEnabled(activity)
        val before = fragment.lastDocument
        try {
            onMain { activity.onDocumentAction(DocumentAction.PAGE_MARGINS) }
            onView(withText(R.string.alert_discard_changes))
                .inRoot(isDialog())
                .perform(tapWithoutTouch())
            Assert.assertTrue(
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    fragment.lastDocument.let { it != null && it !== before }
                }
            )
            awaitDocumentWith("simple test document")
            Assert.assertFalse(shows(fragment.pageView, "KEPTWORD"))
            Assert.assertFalse(fragment.hasUnsavedEdits())
        } finally {
            PaginationSetting.setEnabled(activity, margins)
        }
    }

    @Test
    fun discardedEditsStayAwayInAnotherTheme() {
        restoredWith("KEPTWORD")
        val activity = requireNotNull(resumedMainActivity())
        onMain {
            requireNotNull(waitForDocumentFragmentNow(activity)).forgetDiscardedEdits()
        }
        recreate(activity)
        awaitDocumentWith("simple test document")
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                waitForDocumentFragmentNow(requireNotNull(resumedMainActivity()))?.pageView.let {
                    shows(it, "simple test document") && !shows(it, "KEPTWORD")
                }
            }
        )
    }

    private fun waitForDocumentFragmentNow(activity: MainActivity): DocumentFragment? =
        activity.supportFragmentManager.findFragmentByTag("document_fragment") as DocumentFragment?

    /** The question covers the restored edits too: the newer ones were made on top of them. */
    @Test
    fun discardingNewerEditsOpensTheOriginal() {
        val restored = restoredWith("FIRSTWORD")
        placeCaret(restored)
        composeText(restored, "SECONDWORD")
        recreate(requireNotNull(resumedMainActivity()))
        awaitViewWithText(R.string.checkpoint_restore)
        // an answer it needs: the next edit would replace the newer checkpoint
        pressBack()
        onView(withText(R.string.alert_discard_changes))
            .inRoot(isDialog())
            .perform(tapWithoutTouch())

        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                val fragment = waitForDocumentFragmentNow(requireNotNull(resumedMainActivity()))
                fragment?.hasUnsavedEdits() == false &&
                    shows(fragment.pageView, "simple test document") &&
                    !shows(fragment.pageView, "FIRSTWORD")
            }
        )
        settleCheckpoints()
        Assert.assertTrue(checkpoints().list().isEmpty())
    }

    /** Never as if the user's file were broken. */
    @Test
    fun aCheckpointThatCannotBeReadIsSaid() {
        val (_, pageView) = openForEditing("test.odt")
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        val kept = awaitCheckpoint()
        startAgain()
        settleCheckpoints()
        checkpoints().list().single().document.let {
            it.writeBytes(it.readBytes().copyOf(it.length().toInt() / 2))
        }
        restoreFromDialog()

        assertShows(R.string.checkpoint_gone)
        onView(withText(R.string.dialog_broken_file_title)).check(doesNotExist())
        Assert.assertNotNull(checkpoints().read(kept.id))
    }

    @Test
    fun aDocumentWithoutItsOriginalIsRestored() {
        val original = copyOf("test.odt", "missing.odt")
        val (_, pageView) = openForEditing(original)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        awaitCheckpoint()
        startAgain()
        original.delete()
        restoreFromDialog()

        val request = requireNotNull(awaitDocumentWith("KEPTWORD").lastRequest)
        Assert.assertTrue("Save asks for a place", request.originMissing)
        Assert.assertFalse(request.originChanged)
        Assert.assertFalse(SnackbarHelper.isShowing())
    }

    @Test
    fun aCheckpointInUseStays() {
        restoredWith("KEPTWORD")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val kept = checkpoints().list().single()
        val description = File(kept.document.parentFile, "checkpoint.json")
        description.writeText(JSONObject(description.readText()).put("time", 1L).toString())
        onMain {
            Checkpoints.expire(context)
            // as another window would, which has offered it before
            Checkpoints.delete(context, kept.id)
        }
        settleCheckpoints()
        Assert.assertNotNull(checkpoints().read(kept.id))
    }

    @Test
    fun aPdfLeftWithoutAMarkIsNotUnsaved() {
        val id = requireNotNull(openPdfForMarking().openId)
        openNext("test.odt")

        Assert.assertFalse(openDocuments().first { it.id == id }.hasUnsavedEdits)
        settleCheckpoints()
        Assert.assertTrue(checkpoints().list().isEmpty())
    }

    @Test
    fun aCheckpointThatCannotBeOpenedLeavesTheDocument() {
        val activity = mainActivityActivityTestRule.activity
        val (first, pageView) = openForEditing("test.odt")
        val id = requireNotNull(first.openId)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        openNext("style-various-1.docx")
        settleCheckpoints()
        val kept = checkpoints().list().first().document
        kept.writeBytes(kept.readBytes().copyOf(200))

        onMain { activity.switcher.show(id) }

        assertShows(R.string.checkpoint_gone)
        val back = awaitDocumentWith("simple test document")
        Assert.assertFalse(shows(back.pageView, "KEPTWORD"))
        Assert.assertFalse(back.hasUnsavedEdits())
    }

    @Test
    fun aCheckpointThatIsGoneIsTold() {
        val activity = mainActivityActivityTestRule.activity
        val (first, pageView) = openForEditing("test.odt")
        val id = requireNotNull(first.openId)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        openNext("dummy.pdf")

        checkpoints().clear()
        onMain { activity.switcher.show(id) }
        awaitDocumentWith("simple test document")
        assertShows(R.string.checkpoint_gone)
        Assert.assertFalse(openDocuments().first { it.id == id }.hasUnsavedEdits)
    }

    @Test
    fun theCheckpointOfAPasswordFileIsEncrypted() {
        val activity = mainActivityActivityTestRule.activity
        val fragment = loadDocument(activity, requireTestFile("test.odt"))
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            fragment.opening.load(
                uriOf(requireTestFile("password-test.odt")),
                persistentUri = false,
                password = "passwort",
            )
        }
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                fragment.lastDocument?.file?.filename == "password-test.odt"
            }
        )
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            activity.onDocumentAction(DocumentAction.EDIT)
        }
        val pageView = requireNotNull(fragment.pageView)
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(pageView, EDITABLE_AND_LOADED) }
        )
        placeCaret(pageView)
        composeText(pageView, "SECRETWORD")
        val kept = awaitCheckpoint()

        Assert.assertTrue(kept.encrypted)
        Odr.open(kept.document.path).use { Assert.assertTrue(it.passwordEncrypted()) }
        Assert.assertTrue(contentOf(kept.document, "passwort").contains("SECRETWORD"))

        // edits that cannot be applied would be left as text, were it not for the password
        Assert.assertNotNull(keepPayload(kept, fragment, UNREADABLE).error)
        val folder = requireNotNull(kept.document.parentFile)
        Assert.assertEquals(
            listOf("checkpoint.json", kept.document.name).sorted(),
            folder.list().orEmpty().sorted(),
        )

        val wide = "SECRETWORD".toCharArray().joinToString(0.toChar().toString())
        val clear =
            activity.dataDir
                .walk()
                .filter { it.isFile }
                .filter {
                    val content = it.readBytes().toString(Charsets.ISO_8859_1)
                    content.contains("SECRETWORD") || content.contains(wide)
                }
        Assert.assertEquals(emptyList<File>(), clear.toList())
    }

    @Test
    fun editsThatCannotBeAppliedLeaveTheLastCheckpoint() {
        val (fragment, pageView) = openForEditing("test.odt")
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        val kept = awaitCheckpoint()

        Assert.assertNotNull("it should be told", keepPayload(kept, fragment, UNREADABLE).error)
        Assert.assertEquals(kept.time, requireNotNull(checkpoints().read(kept.id)).time)
        Assert.assertTrue(contentOf(kept.document).contains("KEPTWORD"))
        Assert.assertTrue(File(kept.document.parentFile, "payload.json").isFile)
    }

    /** One refused edit must not end the protection of all the others. */
    @Test
    fun aRefusedEditLeavesTheOthersInTheCheckpoint() {
        val (fragment, pageView) = openForEditing("test.odt")
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        val kept = awaitCheckpoint()
        settleCheckpoints()

        val payload = AtomicReference<String?>()
        onMain {
            pageView.editor.requestEditPayload(requireNotNull(fragment.lastDocument).editing) {
                payload.set(it)
            }
        }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { payload.get() != null })
        val edits = JSONObject(requireNotNull(payload.get()))
        edits
            .getJSONArray("ops")
            .put(
                JSONObject(
                    """{"op":"setTextStyle","id":99999999,"from":{"bold":false},"style":{"bold":true}}"""
                )
            )

        Assert.assertNotNull(
            "it should be told",
            keepPayload(kept, fragment, edits.toString()).error,
        )
        val partial = requireNotNull(checkpoints().read(kept.id))
        Assert.assertNotEquals(kept.document, partial.document)
        Assert.assertTrue(contentOf(partial.document).contains("KEPTWORD"))
        Assert.assertTrue(File(partial.document.parentFile, "payload.json").isFile)
    }

    /** As if the page had handed over [payload]. */
    private fun keepPayload(
        kept: Checkpoint,
        fragment: DocumentFragment,
        payload: String,
    ): Checkpoints.Outcome {
        val activity = mainActivityActivityTestRule.activity
        val done = AtomicReference<Checkpoints.Outcome>()
        Checkpoints.keep(
            activity,
            Checkpoints.Session(kept.id),
            requireNotNull(fragment.lastDocument),
            payload,
            null,
            activity.crashManager,
        ) {
            done.set(it)
        }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { done.get() != null })

        return done.get()
    }

    /** The screen has the focus again once the question, and any after it, is answered. */
    private fun restoreFromDialog() {
        awaitViewWithText(R.string.checkpoint_restore)
        onView(withText(R.string.checkpoint_restore)).inRoot(isDialog()).perform(tapWithoutTouch())
    }

    private fun pageUrl(pageView: PageView): String? {
        val url = AtomicReference<String?>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync { url.set(pageView.url) }
        return url.get()
    }

    private companion object {
        /** Cut off, so that nothing of it can be applied. */
        const val UNREADABLE = "{\"version\":3,\"ops\":["

        /** Longer than the edits rest before they are kept. */
        const val BUSY_FOR_A_WHILE =
            "(function () { var end = Date.now() + 1000; while (Date.now() < end); })()"
    }
}
