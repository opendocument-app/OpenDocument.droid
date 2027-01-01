package app.opendocument.droid.test

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Parcel
import android.os.SystemClock
import android.widget.TextView
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.VerificationModes.times
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import app.opendocument.droid.R
import app.opendocument.droid.document.InsertedPicture
import app.opendocument.droid.files.UploadOnCloseProvider
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.MainActivity
import app.opendocument.droid.ui.widget.DocumentAction
import app.opendocument.droid.ui.widget.PageView
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.hamcrest.Matchers.not
import org.junit.Assert
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith

/** Saving, and what is typed meanwhile. */
@LargeTest
@RunWith(AndroidJUnit4::class)
class SavingTests : DocumentTests() {

    /** Between the page handing over its edits and the file being written, more is typed. */
    @Test
    fun whatIsTypedDuringASaveIsStillUnsaved() {
        val target = copyOf("test.odt", "during.odt")
        val (fragment, pageView) = openForEditing(target)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() })
        val saved = fragment.lastDocument
        val handedOver = CountDownLatch(1)
        onMain { fragment.prepareSave { handedOver.countDown() } }
        Assert.assertTrue(handedOver.await(EDIT_MODE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
        composeText(pageView, "KEPTWORDLATERWORD")
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { shows(pageView, "LATERWORD") })
        onMain { fragment.save(uriOf(target)) }

        Assert.assertTrue(
            "the document goes on from what was saved",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                fragment.lastDocument.let { it != null && it !== saved } &&
                    shows(fragment.pageView, "LATERWORD")
            },
        )
        Assert.assertTrue(shows(fragment.pageView, "KEPTWORD"))
        Assert.assertFalse("only the first was saved", contentOf(target).contains("LATERWORD"))
        Assert.assertTrue(fragment.hasUnsavedEdits())
        Assert.assertFalse(requireNotNull(fragment.lastRequest).originChanged)
        val kept = checkpoints().list().single()
        Assert.assertEquals(uriOf(target), kept.uri)
        Assert.assertTrue(contentOf(kept.document).contains("LATERWORD"))

        onMain { fragment.prepareSave { fragment.save(uriOf(target)) } }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { isSaved(target, "LATERWORD") })
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { !fragment.hasUnsavedEdits() })
        Assert.assertTrue(contentOf(target).contains("KEPTWORD"))
        settleCheckpoints()
        Assert.assertTrue(checkpoints().list().isEmpty())
        target.delete()
    }

    /** A page that cannot tell what it has may have more than was saved. */
    @Test
    fun aPageThatDoesNotAnswerAfterASaveStaysUnsaved() {
        val target = copyOf("test.odt", "silent.odt")
        val (fragment, pageView) = openForEditing(target)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() })
        val saved = fragment.lastDocument
        val handedOver = CountDownLatch(1)
        onMain { fragment.prepareSave { handedOver.countDown() } }
        Assert.assertTrue(handedOver.await(EDIT_MODE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
        composeText(pageView, "KEPTWORDLATERWORD")
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { shows(pageView, "LATERWORD") })
        evaluateJavascript(pageView, "void (window.hidden = window.odr, window.odr = null)")
        onMain { fragment.save(uriOf(target)) }

        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { isSaved(target, "KEPTWORD") })
        SystemClock.sleep(SCROLL_SETTLE_MS * 2)
        Assert.assertSame("the page stays", saved, fragment.lastDocument)
        Assert.assertTrue(fragment.hasUnsavedEdits())

        evaluateJavascript(pageView, "void (window.odr = window.hidden)")
        Assert.assertTrue(shows(pageView, "LATERWORD"))
        onMain { fragment.prepareSave { fragment.save(uriOf(target)) } }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { isSaved(target, "LATERWORD") })
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { !fragment.hasUnsavedEdits() })
        target.delete()
    }

    @Test
    fun whatIsUndoneDuringASaveIsStillUnsaved() {
        val target = copyOf("test.odt", "undone.odt")
        val (fragment, pageView) = openForEditing(target)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() })
        val saved = fragment.lastDocument
        val handedOver = CountDownLatch(1)
        onMain { fragment.prepareSave { handedOver.countDown() } }
        Assert.assertTrue(handedOver.await(EDIT_MODE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                onMain { fragment.undo() }
                SystemClock.sleep(SCROLL_SETTLE_MS)
                !fragment.hasUnsavedEdits()
            }
        )
        onMain { fragment.save(uriOf(target)) }

        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                fragment.lastDocument.let { it != null && it !== saved } &&
                    shows(fragment.pageView, "simple test document")
            }
        )
        Assert.assertTrue(contentOf(target).contains("KEPTWORD"))
        Assert.assertFalse(shows(fragment.pageView, "KEPTWORD"))
        Assert.assertTrue(fragment.hasUnsavedEdits())
        target.delete()
    }

    @Test
    fun twoSavesAtOnceAreOne() {
        val target = copyOf("test.odt", "twice.odt")
        val (fragment, pageView) = openForEditing(target)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() })
        val saved = fragment.lastDocument
        onMain {
            repeat(2) { fragment.prepareSave { fragment.save(uriOf(target)) } }
        }

        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                fragment.lastDocument.let { it != null && it !== saved } &&
                    shows(fragment.pageView, "KEPTWORD")
            }
        )
        Assert.assertEquals(2, contentOf(target).split("KEPTWORD").size)
        Assert.assertFalse(fragment.hasUnsavedEdits())
        settleCheckpoints()
        Assert.assertTrue(checkpoints().list().isEmpty())
        target.delete()
    }

    /** A new table shifts what comes after it, in the file and not yet in the page. */
    @Test
    fun anEditAfterASavedTableGoesToItsPlace() {
        Assume.assumeTrue(Features.advancedEditing)
        val target = copyOf("style-various-1.docx", "later.docx")
        val (fragment, pageView) = openForEditing(target)
        placeCaret(pageView)
        onMain { pageView.editor.insertTable() }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() })
        val first = fragment.lastDocument
        onMain { fragment.prepareSave { fragment.save(uriOf(target)) } }
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                fragment.lastDocument.let { it != null && it !== first } &&
                    fragment.pageView?.let { pageAnswers(it, EDITABLE_AND_LOADED) } == true
            }
        )

        val page = requireNotNull(fragment.pageView)
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(page, IS_LAID_OUT) })
        // the headers have runs too, which take no text
        val run =
            "Array.prototype.filter.call(document.querySelectorAll('x-s'), function (e) {" +
                " return !e.closest('.odr-pagination-header'); })[40]"
        val words = "$run.textContent"
        val before = requireNotNull(evaluateJavascript(page, words)).trim('"')
        placeCaret(page)
        Assert.assertTrue(
            pageAnswers(
                page,
                "(function(){var run = $run;" +
                    "getSelection().collapse(run.firstChild, 0); return true;})()",
            )
        )
        awaitCaretBefore(page, before)
        composeText(page, "LATERWORD")
        val kept = awaitCheckpoint()
        Assert.assertTrue(contentOf(kept.document).contains("LATERWORD$before"))
        onMain { fragment.prepareSave { fragment.save(uriOf(target)) } }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { isSaved(target, "LATERWORD$before") })
        target.delete()
    }

    @Test
    fun anEditModeWithoutEditsLeavesNothingUnsaved() {
        openForEditing("test.odt")
        startAgain()

        Assert.assertTrue(
            "the window is gone",
            waitFor(EDIT_MODE_TIMEOUT_MS) { openDocuments().all { it.window == null } },
        )
        settleCheckpoints()
        Assert.assertFalse(openDocuments().single().hasUnsavedEdits)
    }

    /** Not yet where [file] is half written and cannot be read. */
    private fun isSaved(file: File, text: String): Boolean = holds {
        Assert.assertTrue(contentOf(file).contains(text))
    }

    @Test
    fun theReaderSavesEditsLeftOnThePage() {
        typeSevenIntoA1()
        val activity = mainActivityActivityTestRule.activity
        val fragment = checkNotNull(waitForDocumentFragment(activity, 10000))
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() })

        val target = File.createTempFile("saved", ".ods", activity.cacheDir)
        val uri = uriOf(target)
        try {
            Intents.intending(hasAction(Intent.ACTION_CREATE_DOCUMENT))
                .respondWith(
                    Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uri))
                )

            onMain {
                fragment.setEditing(false)
                activity.onDocumentAction(DocumentAction.SAVE)
            }

            Assert.assertTrue(
                "saved file never reopened",
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    fragment.lastDocument?.request?.uri == uri
                },
            )
            val saved = checkNotNull(fragment.pageView)
            Assert.assertTrue(
                "Save copied the original cell",
                waitFor(EDIT_MODE_TIMEOUT_MS) {
                    pageAnswers(saved, "odr.sheet.cellAt(0, 0).textContent.trim() === '7'")
                },
            )
        } finally {
            target.delete()
        }
    }

    @Test
    fun editsAreSavedBackIntoADocumentThatCanBeWritten() {
        val document = grantedFormulaSheet("files/writable.ods")
        val control = uploadOnCloseControl

        typeSevenIntoA1(document)
        val activity = mainActivityActivityTestRule.activity
        val fragment = checkNotNull(waitForDocumentFragment(activity, 10000))
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() })
        val edited = fragment.lastDocument

        onMain {
            fragment.setEditing(false)
            activity.onDocumentAction(DocumentAction.SAVE)
        }

        val written =
            context.contentResolver
                .call(
                    control,
                    UploadOnCloseProvider.METHOD_AWAIT_CLOSE,
                    document.lastPathSegment,
                    null,
                )!!
                .getString(UploadOnCloseProvider.EXTRA_RESULT)
        Assert.assertEquals(UploadOnCloseProvider.UPLOADED, written)
        Intents.intended(hasAction(Intent.ACTION_CREATE_DOCUMENT), times(0))

        Assert.assertTrue(
            "the saved document never reopened",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                fragment.lastDocument.let { it != null && it !== edited }
            },
        )
        val saved = checkNotNull(fragment.pageView)
        Assert.assertTrue(
            "the edit did not reach the document",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(saved, "odr.sheet.cellAt(0, 0).textContent.trim() === '7'")
            },
        )
    }

    @Test
    fun aDocumentThatRefusedItsEditsIsSavedElsewhereNextTime() {
        typeSevenIntoA1(grantedFormulaSheet("refuses-write/readonly.ods"))
        val activity = mainActivityActivityTestRule.activity
        val fragment = checkNotNull(waitForDocumentFragment(activity, 10000))
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() })

        Intents.intending(hasAction(Intent.ACTION_CREATE_DOCUMENT))
            .respondWith(Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null))

        onMain {
            fragment.setEditing(false)
            activity.onDocumentAction(DocumentAction.SAVE)
        }

        val failed = activity.getString(R.string.toast_error_save_failed)
        Assert.assertTrue(
            "the refused write was not reported",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                val shown = AtomicReference<CharSequence?>()
                onMain {
                    shown.set(
                        activity
                            .findViewById<TextView>(com.google.android.material.R.id.snackbar_text)
                            ?.text
                    )
                }
                shown.get()?.toString() == failed
            },
        )
        Intents.intended(hasAction(Intent.ACTION_CREATE_DOCUMENT), times(0))

        onMain { activity.onDocumentAction(DocumentAction.SAVE) }

        Assert.assertTrue(
            "the second save did not ask where",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                try {
                    Intents.intended(hasAction(Intent.ACTION_CREATE_DOCUMENT), times(1))
                    true
                } catch (e: AssertionError) {
                    false
                }
            },
        )
    }

    @Test
    fun aFailedSaveIsSaidOverTheNextDocumentToo() {
        val activity = mainActivityActivityTestRule.activity
        val fragment = loadDocument(activity, requireTestFile("test.odt"))
        val saved = checkNotNull(fragment.lastDocument)

        loadRemembered(fragment, requireTestFile("dummy.pdf"))
        onMain {
            activity.halves.loaderOf(fragment).saveListener!!.onSaveError(saved, null)
        }

        onView(withText(R.string.toast_error_save_failed)).check(matches(isDisplayed()))
    }

    /** A full save needs no diff from the page, and must not ask for one and then save twice. */
    @Test
    fun testSaveOpensOneCreateDocumentPicker() {
        val activity = mainActivityActivityTestRule.activity
        val document = loadDocument(activity, requireTestFile("test.odt"))
        val original = document.lastDocument

        // cancelled: how many pickers were opened is the whole question, not what came back
        Intents.intending(hasAction(Intent.ACTION_CREATE_DOCUMENT))
            .respondWith(
                Instrumentation.ActivityResult(
                    Activity.RESULT_CANCELED,
                    Intent().setData(uriOf(requireTestFile("test.odt"))),
                )
            )

        onMain {
            activity.onDocumentAction(DocumentAction.SAVE)
        }

        // a plain wait: this asserts something does not happen, after a web view round trip
        // that nothing idles on
        SystemClock.sleep(3000)
        instrumentation.waitForIdleSync()

        Intents.intended(hasAction(Intent.ACTION_CREATE_DOCUMENT), times(1))
        Assert.assertSame(
            "a cancelled picker must not save or reload",
            original,
            document.lastDocument,
        )
    }

    @Test
    fun aPhotoStaysOutOfTheSavedState() {
        val fragment = openWithPhoto()
        prepareSave(fragment)

        val saved = Bundle()
        onMain {
            instrumentation.callActivityOnSaveInstanceState(
                mainActivityActivityTestRule.activity,
                saved,
            )
        }
        val parcel = Parcel.obtain()
        saved.writeToParcel(parcel, 0)
        val size = parcel.dataSize()
        parcel.recycle()
        Assert.assertTrue("the system takes about 1 MB, not $size", size < PHOTO_BYTES / 2)
    }

    @Test
    fun aPhotoIsSavedAfterTheProcessEndedUnderThePicker() {
        val fragment = openWithPhoto()
        awaitCheckpoint()
        prepareSave(fragment)
        val stale = comeBackWithoutTheProcess(fragment)

        val target = emptyTarget()
        onMain { stale.save(uriOf(target)) }

        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { stale.lastDocument?.request?.uri == uriOf(target) }
        )
        Assert.assertTrue("the photo is saved", target.length() > PHOTO_BYTES)
        Assert.assertFalse(stale.hasUnsavedEdits())
        settleCheckpoints()
        Assert.assertTrue(checkpoints().list().isEmpty())
        target.delete()
    }

    /** Anything else would be a file without the photo, said to be saved. */
    @Test
    fun aPhotoThatWasNotKeptIsNotSaidToBeSaved() {
        val fragment = openWithPhoto()
        awaitCheckpoint()
        prepareSave(fragment)
        val stale = comeBackWithoutTheProcess(fragment)
        settleCheckpoints()
        checkpoints().clear()

        val target = emptyTarget()
        onMain { stale.save(uriOf(target)) }

        assertShows(R.string.toast_error_save_failed)
        Assert.assertEquals(0, target.length())
        target.delete()
    }

    /** As the system changes to the dark theme. The new page never had what was handed over. */
    @Test
    fun aSaveGoesOnInANewActivity() {
        val fragment = openWithPhoto()
        prepareSave(fragment)
        val activity = recreate(mainActivityActivityTestRule.activity)
        val again = requireNotNull(waitForDocumentFragment(requireNotNull(activity), 10000))

        val target = emptyTarget()
        onMain { again.save(uriOf(target)) }

        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { again.lastDocument?.request?.uri == uriOf(target) }
        )
        Assert.assertTrue("the photo is saved", target.length() > PHOTO_BYTES)
        Assert.assertFalse("what is on screen is what was saved", again.hasUnsavedEdits())
        target.delete()
    }

    @Test
    fun whatIsSavedInANewActivityIsNotAskedAbout() {
        val (activity, fragment) = comeBackInANewActivity()

        val target = emptyTarget()
        onMain {
            activity.saves.restoreState(Bundle())
            fragment.save(uriOf(target))
        }

        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.lastDocument?.request?.uri == uriOf(target) }
        )
        Assert.assertTrue(contentOf(target).contains("KEPTWORD"))
        Assert.assertTrue(
            "nothing is left to ask about",
            waitFor(EDIT_MODE_TIMEOUT_MS) { checkpoints().list().isEmpty() },
        )
        onView(withText(R.string.checkpoint_restore)).check(doesNotExist())
        target.delete()
    }

    @Test
    fun aSaveGivenUpInANewActivityAsksAboutTheEdits() {
        val (activity, _) = comeBackInANewActivity()

        onMain {
            activity.saves.restoreState(Bundle())
            activity.saves.onFailed(uriOf(emptyTarget()))
        }

        restoreFromDialog()
        awaitDocumentWith("KEPTWORD")
    }

    @Test
    fun anOriginalThatChangedIsKeptFromANewActivity() {
        val original = copyOf("test.odt", "written-elsewhere.odt")
        val (activity, fragment) = comeBackInANewActivity(original)
        requireTestFile("style-various-1.docx").copyTo(original, overwrite = true)
        val written = original.readBytes()

        onMain {
            activity.saves.restoreState(Bundle())
            fragment.save(uriOf(original))
        }

        // the page does not have the edits, which "Save a copy" would leave out
        restoreFromDialog()
        val restored = awaitDocumentWith("KEPTWORD")
        Assert.assertTrue(restored.isApartFromOriginal)
        Assert.assertArrayEquals(written, original.readBytes())
        original.delete()
    }

    @Test
    fun anOriginalThatChangedIsKeptAfterTheProcessEnded() {
        val original = copyOf("test.odt", "written-elsewhere.odt")
        val (fragment, pageView) = openForEditing(original)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        awaitCheckpoint()
        prepareSave(fragment)
        val stale = comeBackWithoutTheProcess(fragment)
        requireTestFile("style-various-1.docx").copyTo(original, overwrite = true)
        val written = original.readBytes()

        onMain {
            requireNotNull(resumedMainActivity()).saves.restoreState(Bundle())
            stale.save(uriOf(original))
        }

        restoreFromDialog()
        awaitDocumentWith("KEPTWORD")
        Assert.assertArrayEquals(written, original.readBytes())
        original.delete()
    }

    /** Edits of a page without the saved ones would take their place with the next save. */
    @Test
    fun editingWaitsForASaveOfAnEarlierPage() {
        val (activity, fragment) = comeBackInANewActivity()

        val target = emptyTarget()
        var startedEarly = true
        onMain {
            activity.saves.restoreState(Bundle())
            fragment.save(uriOf(target))
            activity.onDocumentAction(DocumentAction.EDIT)
            startedEarly = fragment.isEditing()
        }
        Assert.assertFalse("the page lacks what is being saved", startedEarly)

        Assert.assertTrue(
            "the saved document goes on being edited",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                fragment.lastDocument?.request?.uri == uriOf(target) &&
                    fragment.pageView?.let { pageAnswers(it, EDITABLE_AND_LOADED) } == true
            },
        )
        Assert.assertTrue(shows(fragment.pageView, "KEPTWORD"))
        target.delete()
    }

    @Test
    fun aNewPageThatIsStillLoadingGivesWayToWhatWasSaved() {
        val (activity, fragment) = comeBackInANewActivity()
        val page = requireNotNull(fragment.pageView)
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(page, "document.readyState === 'complete' && !!window.odr")
            }
        )
        evaluateJavascript(page, "void (window.odr = null)")

        val target = emptyTarget()
        onMain {
            activity.saves.restoreState(Bundle())
            fragment.save(uriOf(target))
        }

        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                fragment.lastDocument?.request?.uri == uriOf(target) &&
                    shows(fragment.pageView, "KEPTWORD")
            }
        )
        target.delete()
    }

    @Test
    fun anOriginalThatWasNotWrittenToStillTakesItsEdits() {
        val original = grantedFormulaSheet("documents/original.ods")
        typeSevenIntoA1(original)
        val page = page()
        typeIntoA1(page, "'x'.repeat(70000)")
        val fragment = requireNotNull(documentFragment())
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                checkpoints().list().firstOrNull()?.payloadMark != null
            }
        )
        prepareSave(fragment)
        val stale = comeBackWithoutTheProcess(fragment)
        settleCheckpoints()
        checkpoints().clear()
        onMain {
            requireNotNull(resumedMainActivity()).saves.restoreState(Bundle())
            stale.save(original)
        }
        assertShows(R.string.toast_error_save_failed)

        Assert.assertTrue(
            "the original is loaded again",
            waitFor(EDIT_MODE_TIMEOUT_MS) { !stale.isStale && stale.isShowingDocument() },
        )
        onMain {
            requireNotNull(resumedMainActivity()).onDocumentAction(DocumentAction.EDIT)
        }
        val again = requireNotNull(stale.pageView)
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { pageAnswers(again, EDITABLE_AND_LOADED) })
        typeIntoA1(again, "'8'")
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { stale.hasUnsavedEdits() })
        prepareSave(stale)
        val place = AtomicReference<Uri?>()
        onMain { place.set(stale.writableOriginal()) }
        Assert.assertEquals(original, place.get())
    }

    /** [value] is a script. */
    private fun typeIntoA1(page: PageView, value: String) {
        evaluateJavascript(
            page,
            "odr.sheet.cellAt(0, 0)" +
                ".dispatchEvent(new MouseEvent('dblclick', {bubbles: true}))",
        )
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                pageAnswers(page, "document.querySelector('.odr-sheet-editor') !== null")
            }
        )
        evaluateJavascript(
            page,
            "(function(){var e=document.querySelector('.odr-sheet-editor');e.value=$value;" +
                "e.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));})()",
        )
    }

    /** As the system changes to the dark theme while a place is being picked. */
    private fun comeBackInANewActivity(
        file: File = requireTestFile("test.odt")
    ): Pair<MainActivity, DocumentFragment> {
        val (fragment, pageView) = openForEditing(file)
        placeCaret(pageView)
        composeText(pageView, "KEPTWORD")
        awaitCheckpoint()
        prepareSave(fragment)
        val activity = mainActivityActivityTestRule.activity
        onMain {
            activity.saves.restoreState(
                Bundle().apply { putParcelable("SAVING_FILE", fragment.cacheUri) }
            )
        }
        val recreated = requireNotNull(recreate(activity))
        val again = requireNotNull(waitForDocumentFragment(recreated, 10000))
        settleCheckpoints()
        onView(withText(R.string.checkpoint_restore)).check(doesNotExist())

        return recreated to again
    }

    /** Opens a document and inserts a photo of more than [PHOTO_BYTES]. */
    private fun openWithPhoto(): DocumentFragment {
        Assume.assumeTrue(Features.advancedEditing)
        val (fragment, pageView) = openForEditing("test.odt")
        placeCaret(pageView)
        val random = Random(1)
        val noise = IntArray(1000 * 1000) { random.nextInt() or (0xff shl 24) }
        val photo = ByteArrayOutputStream()
        Bitmap.createBitmap(noise, 1000, 1000, Bitmap.Config.ARGB_8888)
            .compress(Bitmap.CompressFormat.JPEG, 100, photo)
        Assert.assertTrue(photo.size() > PHOTO_BYTES)
        onMain { pageView.editor.insertPicture(InsertedPicture(photo.toByteArray(), "image/jpeg")) }
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() })

        return fragment
    }

    private fun prepareSave(fragment: DocumentFragment) {
        val handedOver = CountDownLatch(1)
        onMain { fragment.prepareSave { handedOver.countDown() } }
        Assert.assertTrue(handedOver.await(EDIT_MODE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
    }

    /** Only the saved state is left of [fragment], for whose document a place is being picked. */
    private fun comeBackWithoutTheProcess(fragment: DocumentFragment): DocumentFragment {
        val activity = mainActivityActivityTestRule.activity
        onMain {
            activity.saves.restoreState(
                Bundle().apply { putParcelable("SAVING_FILE", fragment.cacheUri) }
            )
            fragment.viewModelStore.clear()
        }
        val recreated = requireNotNull(recreate(activity))
        val stale = requireNotNull(waitForDocumentFragment(recreated, 10000))
        Assert.assertTrue(stale.isStale)

        return stale
    }

    private fun emptyTarget(): File =
        File(requireTestFile("test.odt").parentFile, "picked.odt").apply { writeText("") }

    private companion object {
        const val PHOTO_BYTES = 1_000_000
    }
}
