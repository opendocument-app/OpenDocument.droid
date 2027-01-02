package app.opendocument.droid.ui

import app.opendocument.droid.library.Checkpoint
import app.opendocument.droid.library.Checkpoints
import app.opendocument.droid.library.OpenDocuments
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.MainActivity

/** Offers the edits an earlier run or screen left behind. [restore] opens them. */
class CheckpointOffers(
    private val activity: MainActivity,
    private val restore: (Checkpoint) -> Unit,
) {

    private val dialog = CheckpointDialog(activity, activity.analyticsManager)

    /**
     * Asks what to do with them. Closing the question keeps them, and asks again at the next start.
     * [fragment] is the half that shows the document, if one does.
     */
    fun offer(checkpoint: Checkpoint, fragment: DocumentFragment? = null) {
        if (activity.isFinishing || activity.isDestroyed) {
            return
        }
        if (dialog.isShowing) {
            // the other half has lost edits too
            if (fragment != null) {
                dialog.afterwards { offer(checkpoint, fragment) }
            }

            return
        }

        dialog.show(
            checkpoint,
            // the next edit on an older state would replace the newer one
            isCancelable = (fragment ?: activity.halves.focused)?.shows(checkpoint) != true,
            restore = {
                if (fragment != null) {
                    activity.focus(fragment)
                }
                restore(checkpoint)
            },
            discard = { discard(checkpoint, fragment ?: activity.halves.focused) },
        )
    }

    /** Offers the edits of any document, once in a run. Those of the open ones wait in the list. */
    fun offerAny() {
        Checkpoints.find(activity, except = OpenDocuments.checkpoints(activity)) {
            if (activity.halves.focused == null && offered.add(it.id)) {
                offer(it)
            }
        }
    }

    /** Whether a window that was closed has left edits since. */
    fun hasNew(): Boolean =
        OpenDocuments.all(activity).any { it.isLost && it.checkpoint !in offered }

    /** Takes the question down with its window. */
    fun close() = dialog.close()

    private fun discard(checkpoint: Checkpoint, fragment: DocumentFragment?) {
        if (fragment?.shows(checkpoint) == true) {
            // the page shows an older state of these edits
            fragment.forgetDiscardedEdits()
            fragment.opening.discardEdits()
        } else {
            Checkpoints.delete(activity, checkpoint.id)
        }
        OpenDocuments.forgetCheckpoint(activity, checkpoint.id)
    }

    private companion object {
        /** The ones this run has asked about on the home screen. */
        val offered = mutableSetOf<String>()
    }
}
