package app.opendocument.droid.ui.document

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import app.opendocument.droid.document.LoadedDocument
import app.opendocument.droid.document.ReadingPosition
import app.opendocument.droid.library.Checkpoints
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.ui.widget.PageView
import java.io.IOException

/**
 * Decides when the edits of the open document are kept as a checkpoint: soon after the last one,
 * now and then while they go on, and as the app is left.
 */
class Autosave(
    private val context: Context,
    private val crashManager: CrashManager,
    private val source: Source,
) {

    interface Source {
        val document: LoadedDocument?
        val pageView: PageView?
        val position: ReadingPosition?

        /** Whether there are edits no save has written. */
        val isDirty: Boolean

        /** Whether the page itself has some, and not only the document it shows. */
        val isPageDirty: Boolean

        val session: Checkpoints.Session?

        /** The edits since [time] are only on the page. Told once until one is kept again. */
        fun onNotKept(time: Long)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val run = Runnable { keep(leaving = false) }

    /** When the oldest edit that is not kept was made, or null where there is none. */
    private var unkeptSince: Long? = null
    private var isKeeping = false

    /** The session whose failure was told, until a checkpoint works again. */
    private var toldFor: Checkpoints.Session? = null

    /** Called once the page has handed over its last edits, or null where it owes none. */
    private var onLeft: (() -> Unit)? = null

    /** Large files take long: the next one waits until this is a small part of the time. */
    private var notBefore = 0L

    fun onEdited() {
        val now = SystemClock.uptimeMillis()
        val since = unkeptSince ?: now.also { unkeptSince = it }

        schedule(minOf(now + quietMs, since + longestMs))
    }

    /**
     * The app goes to the background, or the document is left with its edits. Asks the page also
     * where it told of no edit: an open cell editor may hold the first one, or it was just made.
     */
    fun onLeave() {
        if (unkeptSince != null || source.document?.request?.editable == true) {
            keep(leaving = true)
        }
    }

    /**
     * Another document takes the place of this one, whose page goes on to [onKept] with the
     * checkpoint of its edits: null where there are none, and an error where they are not kept.
     */
    fun keepNow(onKept: (String?, Throwable?) -> Unit) {
        val document = source.document
        val pageView = source.pageView
        val session = source.session
        // an open cell editor may hold the first edit, of which the page has not told
        val mayHoldEdits = source.isDirty || document?.request?.editable == true
        if (document == null || pageView == null || !mayHoldEdits) {
            onKept(null, null)
            return
        }

        val answer = { id: String?, error: Throwable? ->
            if (error != null) {
                source.onNotKept(session?.lastGood ?: System.currentTimeMillis())
            }
            onKept(id, error)
        }
        if (session == null) {
            answer(null, IOException("there is nowhere to keep the edits"))
            return
        }
        keepNow(document, pageView, session, kept = null, answer)
    }

    /** Asks the page again until it has nothing newer than what was [kept]. */
    private fun keepNow(
        document: LoadedDocument,
        pageView: PageView,
        session: Checkpoints.Session,
        kept: String?,
        answer: (String?, Throwable?) -> Unit,
    ) {
        var isAnswered = false
        val timeout = Runnable {
            isAnswered = true
            answer(null, IOException("the page does not answer"))
        }
        handler.postDelayed(timeout, ANSWER_MS)

        val position = source.position
        val keep = { payload: String ->
            Checkpoints.keep(context, session, document, payload, position, crashManager) {
                if (it.error == null) keepNow(document, pageView, session, payload, answer)
                else answer(null, it.error)
            }
        }
        pageView.editor.requestEditsToKeep(document.editing, evenIfBusy = true) { payload ->
            if (isAnswered) {
                return@requestEditsToKeep
            }
            handler.removeCallbacks(timeout)

            when {
                payload == null && !source.isDirty -> answer(null, null)
                payload == null || (source.isPageDirty && isEmpty(payload)) ->
                    answer(null, IOException("the page has lost its edits"))
                payload == kept -> answer(session.id, null)
                isEmpty(payload) && !session.isRestored -> answer(null, null)
                // as it was restored, which its checkpoint still holds
                isEmpty(payload) && unkeptSince == null && kept == null ->
                    Checkpoints.isKept(context, session.id) { isKept ->
                        if (isKept) answer(session.id, null) else keep(payload)
                    }
                else -> keep(payload)
            }
        }
    }

    /** Destroys [pageView], once it has handed over the edits it was asked for on leaving. */
    fun destroy(pageView: PageView) {
        // the next page may go on with the same checkpoint, which this one must not replace
        handler.removeCallbacks(run)
        val left = onLeft
        if (left == null) {
            pageView.destroy()
            return
        }

        onLeft = {
            left()
            pageView.destroy()
        }
        handler.postDelayed({ endLeaving() }, ANSWER_MS)
    }

    private fun endLeaving() {
        val left = onLeft
        onLeft = null
        left?.invoke()
    }

    /** Another page takes over, or the edits are saved or given up. */
    fun reset() {
        handler.removeCallbacks(run)
        unkeptSince = null
        notBefore = 0
    }

    private fun schedule(at: Long) {
        handler.removeCallbacks(run)
        handler.postAtTime(run, maxOf(at, notBefore))
    }

    private fun keep(leaving: Boolean) {
        val document = source.document
        val pageView = source.pageView
        val session = source.session
        if (
            document == null || pageView == null || session == null || (!source.isDirty && !leaving)
        ) {
            reset()
            return
        }
        if (isKeeping && !leaving) {
            schedule(SystemClock.uptimeMillis() + BUSY_MS)
            return
        }

        val start = SystemClock.uptimeMillis()
        val position = source.position
        if (leaving && onLeft == null) {
            onLeft = Checkpoints.expectOne()
        }
        pageView.editor.requestEditsToKeep(document.editing, evenIfBusy = leaving) { payload ->
            // the screen may be a new one by now, which has let go of this session
            val isGone = source.session !== session || source.document !== document
            if (isGone && !(leaving && onLeft != null)) {
                return@requestEditsToKeep
            }
            if (payload == null || (source.isPageDirty && isEmpty(payload))) {
                // a word is being composed or a line drawn, or the page has lost its edits
                if (leaving) endLeaving() else schedule(SystemClock.uptimeMillis() + BUSY_MS)
                return@requestEditsToKeep
            }

            handler.removeCallbacks(run)
            // a restored document goes back to nothing but its restored edits
            val isEdited = unkeptSince != null
            unkeptSince = null
            if (isEmpty(payload) && !isEdited) {
                if (leaving) endLeaving()
                return@requestEditsToKeep
            }

            isKeeping = true
            Checkpoints.keep(context, session, document, payload, position, crashManager) {
                isKeeping = false
                val now = SystemClock.uptimeMillis()
                notBefore = now + (now - start) * SHARE
                if (it.error == null) {
                    toldFor = null
                    if (unkeptSince != null) {
                        schedule(now + quietMs)
                    }
                } else if (source.session === session) {
                    unkeptSince = unkeptSince ?: now
                    schedule(now + longestMs)
                    if (toldFor !== session) {
                        toldFor = session
                        source.onNotKept(session.lastGood)
                    }
                }
            }
            if (leaving) endLeaving()
        }
    }

    companion object {
        /** How long the edits rest before they are kept. */
        @VisibleForTesting var quietMs = 5_000L

        /** The longest that edits wait while they go on, or after they could not be kept. */
        @VisibleForTesting var longestMs = 30_000L
        private const val BUSY_MS = 1_000L

        /** How long a page may take to hand over its edits, before they are given up. */
        private const val ANSWER_MS = 20_000L
        private const val NO_OPERATIONS = "\"ops\":[]}"
        private const val NO_ANNOTATIONS = "\"annotations\":[]}"

        /** Ten: a checkpoint takes at most about a tenth of the time. */
        private const val SHARE = 10

        /** Whether the page handed over no edits, or no marks. */
        fun isEmpty(payload: String): Boolean =
            payload.endsWith(NO_OPERATIONS) || payload.endsWith(NO_ANNOTATIONS)
    }
}
