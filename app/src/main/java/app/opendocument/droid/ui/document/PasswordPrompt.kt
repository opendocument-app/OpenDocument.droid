package app.opendocument.droid.ui.document

import android.app.Dialog
import android.text.InputType
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import app.opendocument.droid.R
import app.opendocument.droid.document.IdentifiedFile
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.DocumentViewModel

/** Asks for the password of the document that [fragment] is opening. */
class PasswordPrompt(
    private val fragment: DocumentFragment,
    private val state: DocumentViewModel,
) {

    private var dialog: Dialog? = null

    fun ask(load: DocumentViewModel.Load, file: IdentifiedFile) {
        load.encryptedFile = file

        val context = fragment.requireContext()
        val input = EditText(context)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD

        dialog =
            AlertDialog.Builder(context)
                .setTitle(R.string.toast_error_password_protected)
                .setView(input)
                .setPositiveButton(android.R.string.ok) { dialog, _ ->
                    if (!fragment.isAdded || state.pending !== load) return@setPositiveButton
                    // close dialog before progress is shown again
                    dialog.dismiss()
                    fragment.opening.goOnWithPassword(load, file, input.text.toString())
                }
                .setNegativeButton(android.R.string.cancel) { dialog, _ -> dialog.cancel() }
                .show()
    }

    /** Asks once more, where that was cancelled or the view is a new one. */
    fun askAgain() {
        val load = state.pending ?: return
        val file = load.encryptedFile ?: return
        if (dialog?.isShowing != true) {
            ask(load, file)
        }
    }

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
    }
}
