package app.opendocument.droid.ui.widget

import app.opendocument.droid.ui.widget.EditingToolSpecs.FOLD_ORDER
import app.opendocument.droid.ui.widget.EditingToolSpecs.Group
import app.opendocument.droid.ui.widget.EditingToolSpecs.INSERTS
import app.opendocument.droid.ui.widget.EditingToolSpecs.Kind
import app.opendocument.droid.ui.widget.EditingToolSpecs.LOCKED_GESTURES
import app.opendocument.droid.ui.widget.EditingToolSpecs.LOCKED_IN_DRAWING
import app.opendocument.droid.ui.widget.EditingToolSpecs.TEXT_COLOR
import app.opendocument.droid.ui.widget.EditingToolSpecs.TEXT_FORMATS

/**
 * Which tools there are for a page of [kind], by what it takes: [offers], or everything where that
 * is null. [isDrawing] is a drawing's page, which takes less than a text does. [isInTable] is where
 * the caret of a text is.
 */
internal data class OfferedTools(
    val kind: Kind,
    val offers: EditingTools.Offers?,
    val isLocked: Boolean,
    val isDrawing: Boolean,
    val isInTable: Boolean,
) {

    /** A locked page names none of its structure edits; they are offered as pro all the same. */
    fun takes(gesture: String): Boolean {
        val offers = offers ?: return true

        return gesture in offers.gestures ||
            (isLocked &&
                TEXT_COLOR in offers.formats &&
                gesture in (if (isDrawing) LOCKED_IN_DRAWING else LOCKED_GESTURES[kind].orEmpty()))
    }

    fun formats(key: String): Boolean = offers?.formats?.contains(key) ?: true

    /** The lists of a slide always count through. */
    val canRestartLists: Boolean
        get() = formats("listStart") && kind == Kind.DOCUMENT

    /** A slide has the text box among the slide tools. */
    val insertsTextBox: Boolean
        get() = kind == Kind.DOCUMENT && offers != null && takes("insertTextBox")

    /** In the order of the strip, those with a tool the page takes. */
    val groups: List<Group>
        get() =
            when (kind) {
                Kind.DOCUMENT -> listOf(Group.TEXT, Group.LISTS, Group.TABLE, Group.INSERT)
                Kind.SHEET -> listOf(Group.TEXT, Group.TABLE, Group.DRAW)
                Kind.PRESENTATION -> listOf(Group.TEXT, Group.LISTS, Group.SLIDES, Group.INSERT)
                Kind.PDF -> listOf(Group.LINES)
            }.filter(::hasToolsIn)

    /** The [groups], the first to fold first. */
    val foldOrder: List<Group>
        get() = FOLD_ORDER.filter { it in groups }

    private fun hasToolsIn(group: Group): Boolean =
        when (group) {
            Group.TEXT -> TEXT_FORMATS.any(::formats)
            Group.LISTS -> formats("list") || takes("shiftIndent")
            Group.INSERT -> INSERTS.any { takes(it.gesture) } || takes("setTool")
            Group.TABLE ->
                if (kind == Kind.SHEET) takes("insertRows")
                else isInTable && takes("insertTableRow")
            Group.DRAW -> takes("setTool")
            Group.SLIDES -> takes("insertSlide")
            Group.LINES -> true
        }
}
