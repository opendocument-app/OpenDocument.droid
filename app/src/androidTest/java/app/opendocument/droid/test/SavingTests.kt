package app.opendocument.droid.test

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.SystemClock
import android.widget.TextView
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.VerificationModes.times
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.droid.R
import app.opendocument.droid.files.UploadOnCloseProvider
import app.opendocument.droid.library.Checkpoints
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.ui.widget.DocumentAction
import java.io.File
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

    /** A new paragraph shifts what comes after it, in the file and not yet in the page. */
    @Test
    fun anEditAfterASavedParagraphGoesToItsPlace() {
        Assume.assumeTrue(Features.advancedEditing)
        val target = copyOf("style-various-1.docx", "later.docx")
        val (fragment, pageView) = openForEditing(target)
        placeCaret(pageView)
        Assert.assertTrue(
            pageAnswers(pageView, "document.execCommand('insertParagraph')") ||
                waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() }
        )
        val first = fragment.lastDocument
        onMain { fragment.prepareSave { fragment.save(uriOf(target)) } }
        Assert.assertTrue(
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                fragment.lastDocument.let { it != null && it !== first } &&
                    fragment.pageView?.let { pageAnswers(it, EDITABLE_AND_LOADED) } == true
            }
        )

        val page = requireNotNull(fragment.pageView)
        val words = "document.querySelectorAll('x-s')[40].textContent"
        val before = requireNotNull(evaluateJavascript(page, words)).trim('"')
        placeCaret(page)
        Assert.assertTrue(
            pageAnswers(
                page,
                "(function(){var run = document.querySelectorAll('x-s')[40];" +
                    "getSelection().collapse(run.firstChild, 0); return true;})()",
            )
        )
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
        val settled = CountDownLatch(1)
        onMain { Checkpoints.settle { settled.countDown() } }
        Assert.assertTrue(settled.await(EDIT_MODE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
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

            InstrumentationRegistry.getInstrumentation().runOnMainSync {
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
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val document = grantedFormulaSheet("files/writable.ods")
        val control = uploadOnCloseControl

        typeSevenIntoA1(document)
        val activity = mainActivityActivityTestRule.activity
        val fragment = checkNotNull(waitForDocumentFragment(activity, 10000))
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() })
        val edited = fragment.lastDocument

        instrumentation.runOnMainSync {
            fragment.setEditing(false)
            activity.onDocumentAction(DocumentAction.SAVE)
        }

        val written =
            instrumentation.targetContext.contentResolver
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
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        typeSevenIntoA1(grantedFormulaSheet("refuses-write/readonly.ods"))
        val activity = mainActivityActivityTestRule.activity
        val fragment = checkNotNull(waitForDocumentFragment(activity, 10000))
        Assert.assertTrue(waitFor(EDIT_MODE_TIMEOUT_MS) { fragment.hasUnsavedEdits() })

        Intents.intending(hasAction(Intent.ACTION_CREATE_DOCUMENT))
            .respondWith(Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null))

        instrumentation.runOnMainSync {
            fragment.setEditing(false)
            activity.onDocumentAction(DocumentAction.SAVE)
        }

        val failed = activity.getString(R.string.toast_error_save_failed)
        Assert.assertTrue(
            "the refused write was not reported",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                val shown = AtomicReference<CharSequence?>()
                instrumentation.runOnMainSync {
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

        instrumentation.runOnMainSync { activity.onDocumentAction(DocumentAction.SAVE) }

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
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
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

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            activity.onDocumentAction(DocumentAction.SAVE)
        }

        // a plain wait: this asserts something does not happen, after a web view round trip
        // that nothing idles on
        SystemClock.sleep(3000)
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()

        Intents.intended(hasAction(Intent.ACTION_CREATE_DOCUMENT), times(1))
        Assert.assertSame(
            "a cancelled picker must not save or reload",
            original,
            document.lastDocument,
        )
    }
}
