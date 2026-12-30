package app.opendocument.droid.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Menu
import android.view.MenuItem
import android.widget.TextView
import androidx.appcompat.view.ActionMode
import app.opendocument.droid.R
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.ui.widget.PageView
import java.util.Locale

/**
 * Speaks what the page's `odr.readAloud` sends, and tells it where the voice is. [locale] is the
 * document's language as a BCP 47 tag, read in where a voice has it.
 */
class TtsActionModeCallback(
    private val activity: Activity,
    private val pageView: PageView,
    private val locale: String?,
    private val crashManager: CrashManager,
    private val newEngine: (TextToSpeech.OnInitListener) -> TextToSpeech = {
        TextToSpeech(activity, it)
    },
) : ActionMode.Callback, PageView.ReadAloudListener {

    private class Utterance(val id: String, val text: String)

    /** Null once it failed, as another one may be set up by the next Play, and once closed. */
    private var textToSpeech: TextToSpeech? = null
    private lateinit var menu: Menu
    private lateinit var statusView: TextView

    /** What the page sent and the voice has not finished, the one being spoken first. */
    private val queue = ArrayDeque<Utterance>()

    /** Whether the page has a reading under way, paused or not. */
    private var started = false
    private var playing = false

    /** Paused, or the bar closed, before the voice was ready: then it does not start by itself. */
    private var held = false

    private var failureShown = false
    private var closed = false

    override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
        statusView = TextView(activity)
        mode.customView = statusView

        mode.menuInflater.inflate(R.menu.tts, menu)
        this.menu = menu

        pageView.readAloudListener = this

        startEngine()

        return true
    }

    private fun startEngine() {
        statusView.setText(R.string.tts_status_initializing)
        setControlsEnabled(false)

        var engine: TextToSpeech? = null
        // posted: without any engine this is called before the constructor returns
        engine = newEngine { status ->
            pageView.post {
                val started = engine
                if (started != null && started === textToSpeech) {
                    onEngineStarted(started, status)
                }
            }
        }
        textToSpeech = engine
    }

    private fun onEngineStarted(engine: TextToSpeech, status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            crashManager.log("text-to-speech did not start: $status")
            failEngine(activity.getString(R.string.tts_failed_engine))
            return
        }

        engine.setOnUtteranceProgressListener(progressListener)

        // otherwise the engine's own language, which is the phone's rather than the document's
        locale
            ?.let { Locale.forLanguageTag(it) }
            ?.takeIf { engine.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE }
            ?.let { engine.setLanguage(it) }

        setControlsEnabled(true)

        // Read aloud was tapped to be heard
        if (held) {
            statusView.setText(R.string.tts_status_paused)
        } else {
            play()
        }
    }

    private fun setControlsEnabled(enabled: Boolean) {
        for (id in listOf(R.id.tts_previous, R.id.tts_play_pause, R.id.tts_next)) {
            menu.findItem(id).isEnabled = enabled
        }
    }

    /** Drops the engine and leaves Play, which starts the one set up by then. */
    private fun failEngine(message: String, missingVoice: Boolean = false) {
        val enginePackage = textToSpeech?.defaultEngine
        halt(R.string.tts_status_failed)
        textToSpeech?.shutdown()
        textToSpeech = null

        setControlsEnabled(false)
        menu.findItem(R.id.tts_play_pause).isEnabled = true

        showFailure(
            message,
            if (missingVoice) R.string.tts_download else R.string.dialog_network_denied_settings,
        ) {
            val download =
                Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).setPackage(enginePackage)
            val opened = missingVoice && open(download)
            if (!opened && !open(Intent(ACTION_TTS_SETTINGS))) {
                open(Intent(Settings.ACTION_SETTINGS))
            }
        }
    }

    private fun showFailure(message: String, button: Int, action: Runnable?) {
        failureShown = true
        SnackbarHelper.show(
            activity,
            activity.getString(button),
            message,
            action,
            isIndefinite = true,
            isError = true,
        )
    }

    private fun dismissFailure() {
        if (failureShown) {
            failureShown = false
            SnackbarHelper.dismiss(activity)
        }
    }

    private fun open(intent: Intent): Boolean =
        try {
            activity.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            crashManager.log(e)
            false
        }

    override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false

    override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.tts_previous -> skip("previous()")
            R.id.tts_play_pause -> if (playing) pause() else play()
            R.id.tts_next -> skip("next()")
            else -> return false
        }

        return true
    }

    private fun play() {
        if (playing) {
            return
        }

        dismissFailure()
        if (textToSpeech == null) {
            held = false
            startEngine()
            return
        }

        setPlaying()

        if (started) queue.forEach(::speak) else start()
    }

    fun pause() {
        held = true
        if (playing) {
            halt(R.string.tts_status_paused)
        }
    }

    private fun skip(call: String) {
        dismissFailure()
        setPlaying()

        if (started) {
            textToSpeech?.stop()
            pageView.readAloud(call)
        } else {
            start()
        }
    }

    private fun start() {
        started = true
        pageView.readAloud("start('selection', {continuous: true})") { reads ->
            // the page has not loaded its scripts
            if (!reads && !closed) {
                crashManager.log("the page does not read aloud")
                reset(R.string.tts_status_failed)
                showFailure(
                    activity.getString(R.string.tts_failed_page),
                    android.R.string.ok,
                    action = null,
                )
            }
        }
    }

    private fun setPlaying() {
        playing = true
        statusView.setText(R.string.tts_status_reading)
        showPlayPause()
    }

    private fun halt(status: Int) {
        playing = false
        textToSpeech?.stop()
        statusView.setText(status)
        showPlayPause()
    }

    private fun showPlayPause() {
        menu.findItem(R.id.tts_play_pause).apply {
            setIcon(if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow)
            setTitle(if (playing) R.string.action_tts_pause else R.string.action_tts_play)
        }
    }

    private fun reset(status: Int) {
        started = false
        queue.clear()
        halt(status)
    }

    override fun onReadAloud(id: String, text: String, flush: Boolean) {
        if (flush) {
            queue.clear()
            textToSpeech?.stop()
        }

        val utterance = Utterance(id, text)
        queue += utterance
        if (playing) {
            speak(utterance)
        }
    }

    override fun onReadAloudFinished() = reset(R.string.tts_status_finished)

    override fun onPageReplaced() {
        if (started) {
            reset(R.string.tts_status_paused)
        }
    }

    private fun speak(utterance: Utterance) {
        val engine = textToSpeech ?: return
        val result = engine.speak(utterance.text, TextToSpeech.QUEUE_ADD, null, utterance.id)
        if (result != TextToSpeech.SUCCESS) {
            onSpeakingFailed(result)
        }
    }

    private fun onSpeakingFailed(errorCode: Int) {
        crashManager.log("text-to-speech failed: $errorCode")

        val missingVoice = errorCode == TextToSpeech.ERROR_NOT_INSTALLED_YET
        failEngine(
            if (missingVoice) activity.getString(R.string.tts_failed_voice)
            else activity.getString(R.string.tts_failed_speaking, errorCode),
            missingVoice,
        )
    }

    /** Called on a thread of the engine's. Stopping reports onStop, which needs no answer. */
    private val progressListener =
        object : UtteranceProgressListener() {

            override fun onStart(utteranceId: String) = Unit

            override fun onRangeStart(utteranceId: String, start: Int, end: Int, frame: Int) {
                pageView.post { pageView.readAloud("progress('$utteranceId', $start, $end)") }
            }

            override fun onDone(utteranceId: String) {
                pageView.post {
                    if (queue.firstOrNull()?.id == utteranceId) {
                        queue.removeFirst()
                        pageView.readAloud("done('$utteranceId')")
                    }
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String) = onError(utteranceId, TextToSpeech.ERROR)

            override fun onError(utteranceId: String, errorCode: Int) {
                pageView.post {
                    if (playing && queue.firstOrNull()?.id == utteranceId) {
                        onSpeakingFailed(errorCode)
                    }
                }
            }
        }

    override fun onDestroyActionMode(mode: ActionMode) {
        closed = true
        held = true
        pageView.readAloudListener = null
        pageView.readAloud("stop()")

        textToSpeech?.stop()
        textToSpeech?.shutdown()
        textToSpeech = null
        dismissFailure()
    }

    companion object {
        /** The phone's text-to-speech settings, for which the SDK has no constant. */
        const val ACTION_TTS_SETTINGS = "com.android.settings.TTS_SETTINGS"
    }
}
