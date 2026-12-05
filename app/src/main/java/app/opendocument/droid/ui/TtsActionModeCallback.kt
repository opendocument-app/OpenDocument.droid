package app.opendocument.droid.ui

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Menu
import android.view.MenuItem
import android.widget.TextView
import androidx.appcompat.view.ActionMode
import app.opendocument.droid.R
import app.opendocument.droid.ui.widget.PageView
import java.util.Locale

/**
 * Speaks what the page's `odr.readAloud` sends, and tells it where the voice is. [locale] is the
 * document's language as a BCP 47 tag, read in where a voice has it.
 */
class TtsActionModeCallback(
    private val context: Context,
    private val pageView: PageView,
    private val locale: String?,
) : ActionMode.Callback, TextToSpeech.OnInitListener, PageView.ReadAloudListener {

    private class Utterance(val id: String, val text: String)

    private lateinit var textToSpeech: TextToSpeech
    private lateinit var menu: Menu
    private lateinit var statusView: TextView

    /** What the page sent and the voice has not finished, the one being spoken first. */
    private val queue = ArrayDeque<Utterance>()

    /** Whether the page has a reading under way, paused or not. */
    private var started = false
    private var playing = false

    /** Paused, or the bar closed, before the voice was ready: then it does not start by itself. */
    private var held = false

    override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
        statusView = TextView(context)
        statusView.setText(R.string.tts_status_initializing)
        mode.customView = statusView

        mode.menuInflater.inflate(R.menu.tts, menu)
        this.menu = menu

        pageView.readAloudListener = this

        textToSpeech = TextToSpeech(context, this)

        return true
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            textToSpeech.setOnUtteranceProgressListener(progressListener)

            // otherwise the engine's own language, which is the phone's rather than the document's
            locale
                ?.let { Locale.forLanguageTag(it) }
                ?.takeIf { textToSpeech.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE }
                ?.let { textToSpeech.setLanguage(it) }

            menu.findItem(R.id.tts_play_pause).isEnabled = true
            menu.findItem(R.id.tts_previous).isEnabled = true
            menu.findItem(R.id.tts_next).isEnabled = true

            // Read aloud was tapped to be heard
            if (!held) {
                play()
            }
        } else {
            statusView.setText(R.string.tts_status_failed)

            // TODO: download voices?
        }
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
        setPlaying()

        if (started) {
            textToSpeech.stop()
            pageView.readAloud(call)
        } else {
            start()
        }
    }

    private fun start() {
        started = true
        pageView.readAloud("start('selection', {continuous: true})") { reads ->
            // the page has not loaded its scripts
            if (!reads) {
                reset(R.string.tts_status_failed)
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
        textToSpeech.stop()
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
            textToSpeech.stop()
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
        textToSpeech.speak(utterance.text, TextToSpeech.QUEUE_ADD, null, utterance.id)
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
            override fun onError(utteranceId: String) {
                pageView.post {
                    if (playing && queue.firstOrNull()?.id == utteranceId) {
                        halt(R.string.tts_status_failed)
                    }
                }
            }
        }

    override fun onDestroyActionMode(mode: ActionMode) {
        held = true
        pageView.readAloudListener = null
        pageView.readAloud("stop()")

        textToSpeech.stop()
        textToSpeech.shutdown()
    }
}
