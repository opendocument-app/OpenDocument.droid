package app.opendocument.droid.ui.widget

import android.net.Uri
import androidx.annotation.StringRes
import app.opendocument.core.FileType

/** One item of the home screen: a tile of the grid, or a row as wide as it. */
sealed class LandingItem {

    /** The identity an item keeps across refreshes, so DiffUtil can tell a move from a change. */
    abstract val id: String

    /** Whether the item takes a whole row of the grid rather than one tile of it. */
    open val fullWidth: Boolean = true

    /** The first tile. [proDot] in the free app; [locked] once only the purchase opens it. */
    data class New(val proDot: Boolean, val locked: Boolean) : LandingItem() {
        override val id: String = "new"
        override val fullWidth: Boolean = false
    }

    /**
     * A recently opened document. [time] is when it was last opened, or null for an entry stored
     * before that was recorded. [picture] is the path of its picture and when it was taken. An
     * [open] one is not closed yet, and [unsaved] with edits; a [closable] one has a cross.
     */
    data class Document(
        val filename: String,
        val uri: Uri,
        val time: String?,
        val fileType: FileType?,
        val favorite: Boolean,
        val picture: String?,
        val open: String? = null,
        val unsaved: Boolean = false,
        val closable: Boolean = false,
    ) : LandingItem() {
        override val id: String = "document:$uri"
        override val fullWidth: Boolean = false
    }

    /** Ends the row of the favorites, so the other documents start on a new one. */
    data object RowEnd : LandingItem() {
        override val id: String = "row_end"
    }

    /** A row with an icon, a label and [trailing] text, such as the trial's days. */
    data class Action(
        val action: Int,
        @param:StringRes val label: Int,
        val icon: Int,
        val trailing: String? = null,
    ) : LandingItem() {
        override val id: String = "action:$action"
    }

    /** Before the first document: where to find a file, and what the app does. */
    data object Intro : LandingItem() {
        override val id: String = "intro"
    }

    /** A search that matches no document's name. */
    data object NoMatch : LandingItem() {
        override val id: String = "no_match"
    }

    companion object {
        const val ACTION_SUPPORT: Int = 1
    }
}
