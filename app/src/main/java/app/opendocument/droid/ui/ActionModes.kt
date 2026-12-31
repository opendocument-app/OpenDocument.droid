package app.opendocument.droid.ui

import androidx.appcompat.view.ActionMode
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.MainActivity
import app.opendocument.droid.ui.document.EditActionModeCallback
import app.opendocument.droid.ui.document.TtsActionModeCallback

/** The bar at the top that takes over while a document is edited or read aloud. */
class ActionModes(private val activity: MainActivity) {

    private var current: ActionMode? = null
    private var readingAloud: TtsActionModeCallback? = null

    var editing: EditActionModeCallback? = null
        private set

    /** Counts overlapping ones: selecting text in the page raises one of the framework's too. */
    private var count = 0

    val isAnyOpen: Boolean
        get() = count > 0

    /** Whether one of ours is. */
    val isOpen: Boolean
        get() = current != null

    val isReadingAloud: Boolean
        get() = readingAloud != null

    fun edit(fragment: DocumentFragment) {
        // the button stands on the core's answer, and every edition opens what it
        // names: what lite does not sell is the tool, which says so in the strip
        if (!Features.offersEditing(fragment.editingKind)) {
            return
        }

        val mode = EditActionModeCallback(activity, fragment)
        editing = mode
        current = activity.startSupportActionMode(mode)
    }

    fun readAloud(fragment: DocumentFragment) {
        val pageView = fragment.pageView ?: return
        val mode = TtsActionModeCallback(activity, pageView, fragment.locale, activity.crashManager)
        readingAloud = mode
        current = activity.startSupportActionMode(mode)
    }

    fun pauseReading() {
        readingAloud?.pause()
    }

    fun finish() {
        current?.finish()
    }

    /** Ends the edit mode without a question: the document keeps its edits. */
    fun finishKeepingEdits() {
        editing?.asksAboutEdits = false
        finish()
    }

    fun onStarted() {
        count++
    }

    fun onFinished() {
        count--
    }

    /** One of ours is over. */
    fun forget() {
        current = null
        readingAloud = null
        editing = null
    }
}
