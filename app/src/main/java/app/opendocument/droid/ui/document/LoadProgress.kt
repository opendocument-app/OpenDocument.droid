package app.opendocument.droid.ui.document

import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.widget.ProgressDialogFragment

/** The dialog that stands over [fragment] while its document loads. */
class LoadProgress(
    private val fragment: DocumentFragment,
    private val crashManager: CrashManager,
) {

    private var dialog: ProgressDialogFragment? = null

    /** Each half waits for a document of its own. */
    private val dialogTag: String
        get() = ProgressDialogFragment.FRAGMENT_TAG + fragment.tag

    fun show() {
        // parentFragmentManager throws without an activity
        if (!fragment.isAdded) {
            return
        }

        findDialog()
        if (dialog != null) {
            return
        }

        try {
            dialog =
                ProgressDialogFragment().also {
                    it.show(fragment.parentFragmentManager, dialogTag)
                }
        } catch (e: IllegalStateException) {
            // sometimes called while activity is in background
            crashManager.log(e)
        }
    }

    fun dismiss() {
        if (fragment.isAdded) {
            findDialog()
        }

        try {
            dialog?.dismiss()
        } catch (e: IllegalStateException) {
            // sometimes called while activity is in background
            crashManager.log(e)
        }

        dialog = null
    }

    /** The one of the screen before a configuration change is still up. */
    private fun findDialog() {
        dialog =
            dialog
                ?: fragment.parentFragmentManager.findFragmentByTag(dialogTag)
                    as ProgressDialogFragment?
    }
}
