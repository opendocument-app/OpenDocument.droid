package app.opendocument.droid.ui

import android.app.Activity
import androidx.appcompat.app.AlertDialog
import app.opendocument.droid.R

object UnsavedEditsDialog {

    /** [name] says which document it is about, where that is not the one on screen. */
    fun show(
        activity: Activity,
        name: String?,
        save: () -> Unit,
        discard: () -> Unit,
    ) {
        val question = activity.getString(R.string.alert_save_now)
        AlertDialog.Builder(activity)
            .setTitle(R.string.alert_unsaved_changes)
            .setMessage(if (name == null) question else name + "\n\n" + question)
            .setPositiveButton(R.string.action_edit_save) { _, _ ->
                save()
            }
            .setNegativeButton(R.string.alert_discard_changes) { _, _ ->
                discard()
            }
            .setNeutralButton(android.R.string.cancel, null)
            .show()
    }
}
