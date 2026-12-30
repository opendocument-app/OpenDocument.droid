package app.opendocument.droid.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import app.opendocument.droid.background.RecentDocumentsUtil

/** The system's picker for a document to open. Made with the activity, before it starts. */
class OpenDocumentPicker(private val activity: ComponentActivity, onPicked: (Uri) -> Unit) {

    private val launcher =
        activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            OpenFileIdling.decrement()

            val uri = it.data?.data
            if (it.resultCode == Activity.RESULT_OK && uri != null) {
                onPicked(uri)
            }
        }

    /** Throws [ActivityNotFoundException] on a device without a picker. */
    fun launch() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        // no EXTRA_MIME_TYPES: the picker leaves out what fails the filter rather than greying it,
        // and providers report types the core's table does not spell, so documents went missing
        intent.type = "*/*"

        lastPicked(activity)?.let { intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }

        intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        OpenFileIdling.increment()
        try {
            launcher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            OpenFileIdling.decrement()

            throw e
        }
    }

    /**
     * The newest recent document the picker can be pointed at, so it opens in that folder rather
     * than in Recent. Only a document uri works; one handed over by ACTION_VIEW does not.
     */
    private fun lastPicked(context: Context): Uri? =
        RecentDocumentsUtil.getRecentDocuments(context)
            .map { Uri.parse(it.uri) }
            .firstOrNull { DocumentsContract.isDocumentUri(context, it) }
}

/**
 * The system's picker for a place to save to. Made with the activity, before it starts. [onPicked]
 * hears of which copy it was asked for, which outlives the activity, and of the place.
 */
class SaveDocumentPicker(
    activity: ComponentActivity,
    private val onPicked: (copy: Uri?, target: Uri) -> Unit,
    private val onCancelled: () -> Unit,
) {

    /** The copy of the document a place is being picked for. */
    var savingCopy: Uri? = null
        private set

    private val launcher =
        activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            val copy = savingCopy
            savingCopy = null
            val target = it.data?.data
            if (it.resultCode == Activity.RESULT_OK && target != null) {
                onPicked(copy, target)
            } else {
                onCancelled()
            }
        }

    /** Throws [ActivityNotFoundException] on a device without a picker. */
    fun launch(copy: Uri?, mimeType: String?, filename: String?) {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)

        intent.type = mimeType

        // the picker opens with an empty name field otherwise, and what the user wants to
        // call the copy is almost always what the document is already called
        filename?.let { intent.putExtra(Intent.EXTRA_TITLE, it) }

        savingCopy = copy
        try {
            launcher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            savingCopy = null

            throw e
        }
    }

    fun saveState(outState: Bundle) {
        savingCopy?.let { outState.putParcelable(SAVED_KEY_SAVING_FILE, it) }
    }

    fun restoreState(savedInstanceState: Bundle) {
        @Suppress("DEPRECATION") // the typed getParcelable overload needs API 33
        savingCopy = savedInstanceState.getParcelable(SAVED_KEY_SAVING_FILE)
    }

    private companion object {
        const val SAVED_KEY_SAVING_FILE = "SAVING_FILE"
    }
}
