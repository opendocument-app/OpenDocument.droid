package app.opendocument.droid.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.Bundle
import app.opendocument.droid.R
import app.opendocument.droid.library.PersistedUriPermissions
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.MainActivity

/**
 * Finds the place a document is saved to: where it came from, where it went before, or where the
 * user picks. Made with the [activity], before it starts. [onPicking] hears that the picker takes
 * the screen, and [onOver] that a save came to nothing.
 */
class SaveRequests(
    private val activity: MainActivity,
    private val onPicking: () -> Unit,
    private val onOver: () -> Unit,
) {

    private val picker = SaveDocumentPicker(activity, ::saveTo, onCancelled = onOver)

    /** The place picked for the focused document, for its next save. */
    private var pickedPlace: Uri? = null

    /** The copy of the document a place is being picked for. */
    val savingCopy: Uri?
        get() = picker.savingCopy

    /**
     * Saves the document of [fragment], with what its page holds. [asCopy] asks for a place also
     * where the edits could go back into the document.
     */
    fun save(fragment: DocumentFragment, asCopy: Boolean = false) {
        fragment.prepareSave { savePrepared(fragment, asCopy) }
    }

    private fun savePrepared(fragment: DocumentFragment, asCopy: Boolean) {
        // edits go back into the document they were made in, where it can be written. not kept
        // as the picked place: once that write fails, the next save asks where instead
        val place =
            pickedPlace?.takeIf {
                activity.halves.isFocused(fragment) && !fragment.isApartFromOriginal
            } ?: fragment.writableOriginal()
        if (place != null && !asCopy) {
            fragment.save(place)

            return
        }

        try {
            onPicking()
            picker.launch(fragment.cacheUri, fragment.lastFileType, fragment.lastFilename)
        } catch (e: ActivityNotFoundException) {
            // a device with nothing handling ACTION_CREATE_DOCUMENT - there is nowhere to save to
            activity.crashManager.log(e)
        }
    }

    /** Another document has the focus. */
    fun forgetPlace() {
        pickedPlace = null
    }

    fun onFailed(target: Uri) {
        // the next save asks where to instead
        if (pickedPlace == target) {
            forgetPlace()
        }
        onOver()
    }

    fun saveState(outState: Bundle) = picker.saveState(outState)

    fun restoreState(savedInstanceState: Bundle) = picker.restoreState(savedInstanceState)

    /** The place picked for the document that has [copy]. */
    private fun saveTo(copy: Uri?, target: Uri) {
        PersistedUriPermissions.takeRead(activity, target)

        // another app can have opened another document over the picker
        val fragment = activity.halves.all.firstOrNull { copy != null && it.cacheUri == copy }
        if (fragment == null) {
            onFailed(target)
            SnackbarHelper.show(
                activity,
                R.string.toast_error_save_failed,
                isIndefinite = true,
                isError = true,
            )
            return
        }

        if (activity.halves.isFocused(fragment)) {
            pickedPlace = target
        }
        fragment.save(target)
    }
}
