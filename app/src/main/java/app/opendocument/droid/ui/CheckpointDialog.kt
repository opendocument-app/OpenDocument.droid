package app.opendocument.droid.ui

import android.app.Activity
import androidx.appcompat.app.AlertDialog
import app.opendocument.droid.R
import app.opendocument.droid.library.Checkpoint
import app.opendocument.droid.ui.document.CheckpointTime

/**
 * Asks what to do with edits an earlier run left behind. Closing the question keeps them, and they
 * are asked about again at the next start.
 */
class CheckpointDialog(private val activity: Activity) {

    private var dialog: AlertDialog? = null
    private var next: (() -> Unit)? = null

    val isShowing: Boolean
        get() = dialog?.isShowing == true

    fun show(
        checkpoint: Checkpoint,
        isCancelable: Boolean,
        restore: () -> Unit,
        discard: () -> Unit,
    ) {
        dialog =
            AlertDialog.Builder(activity)
                .setTitle(checkpoint.filename)
                .setMessage(
                    activity.getString(
                        R.string.checkpoint_offer,
                        CheckpointTime.format(activity, checkpoint.time),
                    )
                )
                .setPositiveButton(R.string.checkpoint_restore) { _, _ ->
                    restore()
                }
                .setNegativeButton(R.string.alert_discard_changes) { _, _ ->
                    discard()
                }
                .setOnDismissListener {
                    val next = this.next
                    this.next = null
                    // posted: the answer to this one comes first
                    activity.window.decorView.post { next?.invoke() }
                }
                .setCancelable(isCancelable)
                .show()
    }

    /** Calls [next] once the question that is up is closed. */
    fun afterwards(next: () -> Unit) {
        this.next = next
    }

    /** Takes it down with its window. */
    fun close() {
        next = null
        dialog?.dismiss()
        dialog = null
    }
}
