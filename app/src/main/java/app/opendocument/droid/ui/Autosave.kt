package app.opendocument.droid.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.opendocument.droid.background.Checkpoints
import app.opendocument.droid.background.LoadedDocument
import app.opendocument.droid.background.ReadingPosition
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

        schedule(minOf(now + QUIET_MS, since + LONGEST_MS))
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
        if (document == null || pageView == null || session == null || !mayHoldEdits) {
            onKept(null, null)
            return
        }

        var isAnswered = false
        val answer = { id: String?, error: Throwable? ->
            if (!isAnswered) {
                isAnswered = true
                if (error != null) {
                    source.onNotKept(session.lastGood)
                }
                onKept(id, error)
            }
        }
        handler.postDelayed({ answer(null, IOException("the page does not answer")) }, ANSWER_MS)

        val position = source.position
        pageView.requestEditsToKeep(document.editing, evenIfBusy = true) { payload ->
            val isEmpty = payload?.endsWith(NO_OPERATIONS) == true
            when {
                payload == null && !source.isDirty -> answer(null, null)
                payload == null -> answer(null, IOException("the page has no answer"))
                isEmpty && !session.isRestored -> answer(null, null)
                // as it was restored, which its checkpoint still holds
                isEmpty && unkeptSince == null -> answer(session.id, null)
                else ->
                    Checkpoints.keep(context, session, document, payload, position, crashManager) {
                        answer(session.id.takeIf { _ -> it.error == null }, it.error)
                    }
            }
        }
    }

    /** Destroys [pageView], once it has handed over the edits it was asked for on leaving. */
    fun destroy(pageView: PageView) {
        val left = onLeft
        if (left == null) {
            pageView.destroy()
            return
        }

        onLeft = {
            left()
            pageView.destroy()
        }
        handler.postDelayed({ endLeaving() }, LEAVE_MS)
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
        pageView.requestEditsToKeep(document.editing, evenIfBusy = leaving) { payload ->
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
                        schedule(now + QUIET_MS)
                    }
                } else if (source.session === session) {
                    unkeptSince = unkeptSince ?: now
                    schedule(now + LONGEST_MS)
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
        private const val QUIET_MS = 5_000L
        private const val LONGEST_MS = 30_000L
        private const val BUSY_MS = 1_000L

        /** How long a page that is gone from the screen may take to hand over its edits. */
        const val LEAVE_MS = 5_000L

        /** How long another document waits for the edits of this one. */
        const val ANSWER_MS = 20_000L
        const val NO_OPERATIONS = "\"ops\":[]}"
        private const val NO_ANNOTATIONS = "\"annotations\":[]}"

        /** Ten: a checkpoint takes at most about a tenth of the time. */
        private const val SHARE = 10

        /** Whether the page handed over no edits, or no marks. */
        fun isEmpty(payload: String): Boolean =
            payload.endsWith(NO_OPERATIONS) || payload.endsWith(NO_ANNOTATIONS)
    }
}
