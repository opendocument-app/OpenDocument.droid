package app.opendocument.droid.ui

import android.app.Activity
import app.opendocument.droid.library.Checkpoints
import app.opendocument.droid.library.OpenDocument
import app.opendocument.droid.library.OpenDocuments
import app.opendocument.droid.nonfree.AnalyticsManager
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.document.DocumentHalves

/**
 * Puts open documents on screen and takes them off it, each with the edits it has: in the focused
 * half, side by side, or handed over from and to another window.
 */
class OpenDocumentSwitcher(
    private val activity: Activity,
    private val host: Host,
    private val halves: DocumentHalves,
    private val analyticsManager: AnalyticsManager,
) {

    /** The window the documents are in. */
    interface Host : OpenDocuments.Window {

        fun focus(fragment: DocumentFragment)

        /** Puts up the half [open] is about to be loaded into. */
        fun prepareToShow(open: OpenDocument): DocumentFragment

        /** Lays out the halves after one came or went. */
        fun showHalves()

        fun endModeOf(fragment: DocumentFragment)

        /** Asks about the edits of [fragments] that are [isEdited], and then runs [leave]. */
        fun confirmLeavingEdits(
            fragments: List<DocumentFragment>,
            isEdited: (DocumentFragment) -> Boolean = { it.hasUnsavedEdits() },
            leave: () -> Unit,
        )

        /** Closes the focused document, for the other half or else the home screen. */
        fun closeFocused()

        fun showLanding()
    }

    /** The document on screen is being left, and what comes after it. */
    private var isLeaving = false
    private var afterLeaving: (() -> Unit)? = null

    /** An open document to save as soon as it is shown. */
    private var saveWhenShown: String? = null

    /** The document on screen makes room, unless there are edits that could not be kept. */
    fun leaveShown(then: () -> Unit) {
        if (isLeaving) {
            afterLeaving = then

            return
        }

        val fragment = halves.focused
        if (fragment == null) {
            then()

            return
        }

        isLeaving = true
        afterLeaving = then
        fragment.leave { left ->
            isLeaving = false
            val next = afterLeaving
            afterLeaving = null
            if (!left) {
                saveWhenShown = null
            } else if (next != null && !activity.isFinishing && !activity.isDestroyed) {
                if (fragment in halves.all) {
                    // the other half may have been touched meanwhile, and was not left
                    host.focus(fragment)
                    next()
                } else {
                    leaveShown(next)
                }
            }
        }
    }

    /** Shows the open document [id], in place of the one on screen where it is not itself there. */
    fun show(id: String) {
        val open = OpenDocuments.byId(activity, id) ?: return
        val shown = halves.all.firstOrNull { it.openId == id }
        if (shown != null) {
            host.focus(shown)
            shown.passwordPrompt.askAgain()

            return
        }

        if (!isFree(open, tryAgain = { show(id) }, onRefused = { saveWhenShown = null })) {
            return
        }

        analyticsManager.report("open_document_shown")
        leaveShown { host.prepareToShow(open).opening.reopen(open) }
    }

    fun showPrevious() {
        previous()?.let { show(it.id) }
    }

    /** Whether the document [id], shown now, is to be saved. Answers so only once. */
    fun takeSaveRequest(id: String?): Boolean {
        if (id == null || saveWhenShown != id) {
            return false
        }
        saveWhenShown = null

        return true
    }

    /**
     * Whether [open] can be shown here now. Where another window has to hand it over first, or it
     * still waits for the edits of the one that went, [tryAgain] is called once it can.
     */
    private fun isFree(
        open: OpenDocument,
        tryAgain: () -> Unit,
        onRefused: () -> Unit = {},
    ): Boolean {
        val window = open.window
        if (window != null && window !== host) {
            window.handOver(open.id, discard = false) { left ->
                if (left) {
                    open.release()
                    tryAgain()
                } else {
                    onRefused()
                }
            }

            return false
        }
        if (open.isSettling) {
            Checkpoints.settle { if (!activity.isDestroyed) tryAgain() }

            return false
        }

        return true
    }

    /** The one shown before, of those that are not on screen. One in another window comes last. */
    private fun previous(): OpenDocument? =
        OpenDocuments.all(activity)
            .filter { it.id !in halves.shownIds }
            .maxWithOrNull(compareBy<OpenDocument> { it.window == null }.thenBy { it.seen })

    /** Closes the open document [id], which asks about edits no save has written. */
    fun close(id: String) {
        val open = OpenDocuments.byId(activity, id) ?: return
        analyticsManager.report("open_document_closed")

        val shown = halves.all.firstOrNull { it.openId == id }
        if (shown != null) {
            host.focus(shown)
            shown.askForEdits { isEdited ->
                host.confirmLeavingEdits(listOf(shown), { isEdited }) { closeShown(shown) }
            }

            return
        }

        if (!open.hasUnsavedEdits) {
            discard(open)

            return
        }

        UnsavedEditsDialog.show(
            activity,
            analyticsManager,
            open.file.filename,
            save = {
                saveWhenShown = id
                show(id)
            },
            discard = { discard(open) },
        )
    }

    private fun discard(open: OpenDocument) {
        val checkpoint = open.checkpoint ?: open.session
        val window = open.window
        OpenDocuments.remove(activity, open.id)
        if (window != null) {
            window.handOver(open.id, discard = true) {}
        } else if (checkpoint != null) {
            Checkpoints.settle { Checkpoints.delete(activity.applicationContext, checkpoint) }
        }
    }

    /** The document shown before takes the place of the closed one. */
    private fun closeShown(fragment: DocumentFragment) {
        // not one that another window shows, which would be left without it
        val previous = previous()?.takeIf { it.window == null }
        if (halves.other != null || previous == null) {
            host.closeFocused()

            return
        }

        OpenDocuments.remove(activity, fragment.openId)
        fragment.letGo()
        show(previous.id)
    }

    /** Another window shows [id], or discards it - see [OpenDocuments.Window]. */
    fun handOver(id: String, discard: Boolean, onLeft: (Boolean) -> Unit) {
        val fragment = halves.all.firstOrNull { it.openId == id }
        if (fragment == null) {
            onLeft(true)

            return
        }
        if (discard) {
            fragment.letGo()
            removeHalf(fragment)
            onLeft(true)

            return
        }

        fragment.leave { left ->
            if (left && !activity.isDestroyed) {
                removeHalf(fragment)
            }
            onLeft(left)
        }
    }

    /** Takes [fragment] off the screen; the other half fills it, or else the home screen. */
    fun removeHalf(fragment: DocumentFragment) {
        val other = halves.all.firstOrNull { it !== fragment }
        if (other == null) {
            host.showLanding()

            return
        }

        host.endModeOf(fragment)
        halves.remove(fragment)
        halves.focused = null
        host.focus(other)
        host.showHalves()
    }

    fun leaveHalf(fragment: DocumentFragment) {
        fragment.leave { left ->
            if (left && !activity.isDestroyed) {
                removeHalf(fragment)
            }
        }
    }

    /** Next to the document on screen goes the one shown before it. */
    fun toggleSideBySide() {
        val other = halves.other
        analyticsManager.report(if (other == null) "side_by_side" else "side_by_side_end")
        if (other != null) {
            leaveHalf(other)

            return
        }

        if (halves.focused == null) {
            return
        }
        val open = previous() ?: return
        if (!isFree(open, tryAgain = { toggleSideBySide() })) {
            return
        }

        halves.add().opening.reopen(open)
        host.showHalves()
    }
}
