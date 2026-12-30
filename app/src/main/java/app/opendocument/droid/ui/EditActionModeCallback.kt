package app.opendocument.droid.ui

import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.content.res.AppCompatResources
import androidx.appcompat.view.ActionMode
import app.opendocument.droid.R
import app.opendocument.droid.background.EditingKind
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.MainActivity

/**
 * The edit mode: the bar with undo, redo and save. The tools that change the text itself are
 * `EditingTools`, in the strip under the bar. In a wide window undo and redo are at the end of the
 * strip, and Save and Done are words.
 */
class EditActionModeCallback(
    private val activity: MainActivity,
    private val documentFragment: DocumentFragment,
) : ActionMode.Callback {

    private var annotating = false

    /** Off where the document only makes room for another and its edits stay. */
    var asksAboutEdits = true

    private var undoItem: MenuItem? = null
    private var redoItem: MenuItem? = null
    private var saveItem: MenuItem? = null
    private var doneItem: MenuItem? = null

    private var canUndo = false
    private var canRedo = false

    override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
        annotating = documentFragment.editingKind == EditingKind.ANNOTATION

        // the name of the mode, not a sentence: three buttons leave a phone's bar no room for one
        mode.setTitle(if (annotating) R.string.menu_annotate else R.string.menu_edit)
        // with several documents their tabs stand where the name does
        mode.customView = activity.newTabsForBar()

        mode.menuInflater.inflate(R.menu.edit, menu)

        undoItem = menu.findItem(R.id.edit_undo)
        redoItem = menu.findItem(R.id.edit_redo)
        saveItem = menu.findItem(R.id.edit_save)
        doneItem = menu.findItem(R.id.edit_done)
        layOut()

        setUndoState(canUndo = false, canRedo = false)

        documentFragment.setEditing(true)

        if (annotating) {
            // what the strip cannot say: a mark goes on the text that is selected
            SnackbarHelper.show(
                activity,
                R.string.action_annotate_banner,
                null,
                isIndefinite = false,
                isError = false,
            )
        }

        return true
    }

    override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false

    /** Moves what a wide window has elsewhere, or as words. Again whenever that changes. */
    fun layOut() {
        val wide = activity.isWide
        val inStrip = documentFragment.showsHistoryInStrip

        undoItem?.isVisible = !inStrip
        redoItem?.isVisible = !inStrip
        doneItem?.isVisible = wide
        // without an icon the bar shows the title
        saveItem?.icon =
            if (wide) null else AppCompatResources.getDrawable(activity, R.drawable.ic_save)
    }

    /** What the page says can be taken back and put back. */
    fun setUndoState(canUndo: Boolean, canRedo: Boolean) {
        this.canUndo = canUndo
        this.canRedo = canRedo

        undoItem?.let { setUsable(it, canUndo) }
        redoItem?.let { setUsable(it, canRedo) }
    }

    /** A bar item is not dimmed by being disabled, so its icon is dimmed here. */
    private fun setUsable(item: MenuItem, usable: Boolean) {
        item.isEnabled = usable
        item.icon?.alpha = if (usable) OPAQUE else DISABLED_ALPHA
    }

    override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.edit_undo -> {
                activity.analyticsManager.report("menu_edit_undo")

                documentFragment.undo()
            }

            R.id.edit_redo -> {
                activity.analyticsManager.report("menu_edit_redo")

                documentFragment.redo()
            }

            R.id.edit_save -> {
                // OpenDocument.ios' name for this; menu_save is the button on the document itself
                activity.analyticsManager.report("menu_edit_save")

                documentFragment.prepareSave { activity.requestSave(documentFragment) }
            }

            R.id.edit_done -> mode.finish()

            else -> return false
        }

        return true
    }

    override fun onDestroyActionMode(mode: ActionMode) {
        undoItem = null
        redoItem = null
        saveItem = null
        doneItem = null

        documentFragment.setEditing(false)

        // the page keeps its edits with the mode off. not when the document is being closed: that
        // asked already
        if (asksAboutEdits && documentFragment.isAdded && documentFragment.hasUnsavedEdits()) {
            activity.confirmLeavingEdits(listOf(documentFragment)) {
                documentFragment.discardEdits()
            }
        }
    }

    companion object {

        private const val OPAQUE = 255

        /** Material's opacity for a disabled icon, 38%. */
        private const val DISABLED_ALPHA = 97
    }
}
