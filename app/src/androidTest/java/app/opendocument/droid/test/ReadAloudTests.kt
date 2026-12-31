package app.opendocument.droid.test

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.droid.R
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.ui.activity.MainActivity
import app.opendocument.droid.ui.document.TtsActionModeCallback
import app.opendocument.droid.ui.widget.PageView
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.hamcrest.Matchers.not
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith

/** Reading aloud, with engines that fail. */
@LargeTest
@RunWith(AndroidJUnit4::class)
class ReadAloudTests : DocumentTests() {

    /** The page says what to speak, and goes on once the voice is done with it. */
    @Test
    fun thePageSendsWhatIsReadAloud() {
        val activity = mainActivityActivityTestRule.activity
        val pageView =
            checkNotNull(loadDocument(activity, requireTestFile("test.odt")).pageView) {
                "no page view"
            }
        val sent = CopyOnWriteArrayList<String>()
        val finished = AtomicBoolean()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            pageView.readAloudListener =
                object : PageView.ReadAloudListener {
                    override fun onReadAloud(id: String, text: String, flush: Boolean) {
                        sent += text
                        pageView.readAloud("done('$id')")
                    }

                    override fun onReadAloudFinished() = finished.set(true)

                    override fun onPageReplaced() = Unit
                }
        }

        // polled: the page may not have its scripts yet
        Assert.assertTrue(
            "no text was sent",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                instrumentation.runOnMainSync { pageView.readAloud("start('start')") }
                SystemClock.sleep(SCROLL_SETTLE_MS)
                sent.isNotEmpty()
            },
        )
        Assert.assertTrue("no end after $sent", waitFor(EDIT_MODE_TIMEOUT_MS) { finished.get() })
        Assert.assertTrue(sent.all { it.isNotBlank() })
    }

    /** Play stays, and starts whatever engine is set up by then. */
    @Test
    fun aSpeechEngineThatDoesNotStartLeadsToTheSettings() {
        val started = AtomicInteger()
        readAloudWith { activity, listener ->
            started.incrementAndGet()
            // as the framework does without any engine: before the constructor returned
            listener.onInit(TextToSpeech.ERROR)
            TextToSpeech(activity) {}
        }

        awaitText(R.string.tts_failed_engine)
        onView(withContentDescription(R.string.action_tts_play)).perform(tapWithoutTouch())
        Assert.assertTrue("Play did not try again", waitFor(10000) { started.get() == 2 })

        awaitText(R.string.tts_failed_engine)
        Intents.intending(hasAction(TtsActionModeCallback.ACTION_TTS_SETTINGS))
            .respondWith(Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null))
        onView(withText(R.string.dialog_network_denied_settings)).perform(click())
        Intents.intended(hasAction(TtsActionModeCallback.ACTION_TTS_SETTINGS))
    }

    @Test
    fun aMissingVoiceLeadsToItsDownload() {
        readAloudWith { activity, listener ->
            SilentEngine(activity, listener, TextToSpeech.ERROR_NOT_INSTALLED_YET)
        }

        awaitText(R.string.tts_failed_voice)
        Intents.intending(hasAction(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
            .respondWith(Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null))
        onView(withText(R.string.tts_download)).perform(click())
        Intents.intended(hasAction(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
    }

    /** Starts, and fails every text with [errorCode]. */
    private class SilentEngine(
        context: Context,
        listener: TextToSpeech.OnInitListener,
        private val errorCode: Int,
    ) : TextToSpeech(context, {}) {

        private var progress: UtteranceProgressListener? = null

        init {
            listener.onInit(SUCCESS)
        }

        override fun setOnUtteranceProgressListener(listener: UtteranceProgressListener?): Int {
            progress = listener
            return SUCCESS
        }

        override fun isLanguageAvailable(loc: Locale?): Int = LANG_NOT_SUPPORTED

        override fun speak(
            text: CharSequence,
            queueMode: Int,
            params: Bundle?,
            utteranceId: String,
        ): Int {
            progress?.onError(utteranceId, errorCode)
            return SUCCESS
        }
    }

    private fun readAloudWith(engine: (MainActivity, TextToSpeech.OnInitListener) -> TextToSpeech) {
        val activity = mainActivityActivityTestRule.activity
        val pageView =
            checkNotNull(loadDocument(activity, requireTestFile("test.odt")).pageView) {
                "no page view"
            }
        Assert.assertTrue(
            "the page does not read aloud",
            waitFor(EDIT_MODE_TIMEOUT_MS) {
                // before the page is complete, its messages do not reach the app yet
                pageAnswers(pageView, "document.readyState === 'complete' && !!odr.readAloud")
            },
        )
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            activity.startSupportActionMode(
                TtsActionModeCallback(activity, pageView, null, CrashManager()) {
                    engine(activity, it)
                }
            )
        }
    }

    private fun awaitText(text: Int) {
        Assert.assertTrue(
            "not shown: " + mainActivityActivityTestRule.activity.getString(text),
            waitFor(10000) { holds { onView(withText(text)).check(matches(isDisplayed())) } },
        )
    }
}
