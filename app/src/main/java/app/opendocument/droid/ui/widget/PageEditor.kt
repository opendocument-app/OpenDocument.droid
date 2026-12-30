package app.opendocument.droid.ui.widget

import android.graphics.Color
import android.util.Base64
import app.opendocument.droid.background.EditingKind
import app.opendocument.droid.background.InsertedPicture
import org.json.JSONArray
import org.json.JSONObject

/** The edit mode of [page], what its tools do, and the edits a save takes from it. */
class PageEditor(private val page: PageView, private val script: PageScript) {

    private var kind = EditingKind.NONE

    var isEditing = false
        private set

    /** Turns the page's edit mode on or off. A pdf has no mode, so leaving only disarms. */
    fun setEditing(kind: EditingKind, editing: Boolean) {
        this.kind = kind
        isEditing = editing

        apply()
    }

    /** Again for every page that loads. */
    fun apply() {
        page.evaluateJavascript(
            when {
                kind == EditingKind.ANNOTATION ->
                    if (isEditing) "void 0"
                    else "window.odr && odr.annotation && odr.annotation.setTool(null)"
                isEditing -> script.call("enableEditing")
                else -> "window.odr && odr.editing && odr.editing.disable()"
            },
            null,
        )
    }

    fun undo() {
        page.evaluateJavascript(
            if (kind == EditingKind.ANNOTATION)
                "window.odr && odr.annotation && odr.annotation.undo()"
            else "window.odr && odr.editing && odr.editing.undo()",
            null,
        )
    }

    fun redo() {
        page.evaluateJavascript(
            if (kind == EditingKind.ANNOTATION)
                "window.odr && odr.annotation && odr.annotation.redo()"
            else "window.odr && odr.editing && odr.editing.redo()",
            null,
        )
    }

    /** Flips `bold`, `italic`, `underline` or `strikethrough` on the selection. */
    fun toggleStyle(property: String) {
        page.evaluateJavascript("odr.editing.toggle(${JSONObject.quote(property)})", null)
    }

    /** States [style] on the selection, in the keys `odr.editing.format` takes. */
    fun formatStyle(style: JSONObject) {
        page.evaluateJavascript("odr.editing.format($style)", null)
    }

    /** Colours authored on the current rendered page, without applying its night theme. */
    fun requestDocumentColors(callback: (List<Int>) -> Unit) {
        if (!page.showsOwnContent) {
            callback(emptyList())
            return
        }
        val url = page.url
        val script = "window.odr && odr.editing ? {colors: odr.editing.documentColors()} : null"
        page.evaluateJavascript(script) { answer ->
            if (!page.showsOwnContent || page.url != url) {
                callback(emptyList())
                return@evaluateJavascript
            }
            callback(
                PageScript.strings(PageScript.json(answer)?.optJSONArray("colors"))
                    .take(MOST_COLORS)
                    .filter { it.matches(Regex("#[0-9a-fA-F]{6}")) }
                    .map { Color.parseColor(it) }
            )
        }
    }

    /**
     * Calls [function] of `odr.editing`, such as `insertRows`, on the selected rows or columns. In
     * a text it is the call for the table the caret is in.
     */
    fun editStructure(function: String, where: String?) {
        val argument = where?.let { JSONObject.quote(it) } ?: ""
        val after = where == "below" || where == "right"
        page.evaluateJavascript(
            when {
                kind != EditingKind.DOCUMENT -> "odr.editing.$function($argument)"
                function == "insertRows" -> "odr.editing.insertTableRow({after: $after})"
                function == "insertColumns" -> "odr.editing.insertTableColumn({after: $after})"
                function == "deleteRows" -> "odr.editing.removeTableRow()"
                else -> "odr.editing.removeTableColumn()"
            },
            null,
        )
    }

    /** Moves the selected paragraphs in, or [out]; items of a list by a level. */
    fun shiftIndent(out: Boolean) {
        page.evaluateJavascript("odr.editing.shiftIndent($out)", null)
    }

    fun insertTable() {
        page.evaluateJavascript("odr.editing.insertTable({rows: 3, columns: 3})", null)
    }

    fun removeTable() {
        page.evaluateJavascript("odr.editing.removeTable()", null)
    }

    /** Whether the page has a caret for an insert. Without one, an armed pen goes down. */
    fun askForCaret(callback: (hasCaret: Boolean) -> Unit) {
        page.evaluateJavascript(script.call("hasCaret")) { callback(it == "true") }
    }

    /** Remembers the selection, which a picker or a dialog over the page can take away. */
    fun keepSelection() {
        page.evaluateJavascript(script.call("keepSelection"), null)
    }

    /** Puts [picture] at the kept selection, or in the middle of the current slide. */
    fun insertPicture(picture: InsertedPicture) {
        val request =
            JSONObject()
                .put("data", Base64.encodeToString(picture.data, Base64.NO_WRAP))
                .put("type", picture.type)
                .put("width", picture.width)
                .put("height", picture.height)
        val function =
            if (kind == EditingKind.PRESENTATION) "insertPictureOnCurrentSlide"
            else "insertPictureAtSelection"
        page.evaluateJavascript(script.call(function, request), null)
    }

    /** Puts a comment at the kept selection. The page takes one line without tabs. */
    fun insertComment(text: String, author: String) {
        val comment = JSONObject().put("text", text).put("author", author)
        page.evaluateJavascript(script.call("insertCommentAtSelection", comment), null)
    }

    /**
     * Arms `pen` or `eraser`, or puts it down where it is armed. With [recolor] the pen only takes
     * [color]. [callback] gets the tool left armed.
     */
    fun pressDrawTool(
        tool: String,
        color: Int,
        recolor: Boolean,
        callback: (armed: String?) -> Unit,
    ) {
        val pen =
            JSONObject()
                .put("color", String.format("#%06x", color and 0xffffff))
                .put("width", "2pt")
                .takeIf { tool == EditingTools.PEN_TOOL }
        page.evaluateJavascript(script.call("pressDrawTool", tool, pen, recolor)) {
            callback(PageScript.string(it))
        }
    }

    /**
     * A marking tool pressed, or given a new colour; [callback] gets the tool left armed. The page
     * marks a standing selection, and arms where there is none.
     */
    fun pressMarkTool(
        tool: String,
        color: Int,
        width: Float,
        recolor: Boolean,
        callback: (armed: String?) -> Unit,
    ) {
        val method = if (recolor) "recolor" else "press"

        page.evaluateJavascript(
            "window.odr && odr.annotation ? odr.annotation.$method(" +
                "${JSONObject.quote(tool)}, {color: ${PageScript.rgb(color)}, width: $width}) : null"
        ) {
            callback(PageScript.string(it))
        }
    }

    /**
     * Arms the stamp tool with [strokes], `[[x0, y0, x1, y1, ...], ...]`: a tap places them as ink
     * of [color] and [width]. [toggle] disarms it instead where it is armed already, as the other
     * tools do. [callback] gets the tool left armed.
     */
    fun armStamp(
        strokes: JSONArray,
        color: Int,
        width: Float,
        toggle: Boolean,
        callback: (armed: String?) -> Unit,
    ) {
        page.evaluateJavascript(
            script.call("armStamp", strokes, PageScript.rgb(color), width, toggle)
        ) {
            callback(PageScript.string(it))
        }
    }

    /** What a save hands the core: the page's operations, or a pdf's marks. Null if none. */
    fun requestEditPayload(kind: EditingKind, callback: (String?) -> Unit) {
        val expression =
            if (kind == EditingKind.ANNOTATION) {
                "window.odr && odr.annotation ? odr.annotation.getAnnotations() : null"
            } else {
                "window.odr && odr.editing ? odr.editing.getOperations() : null"
            }

        page.evaluateJavascript("(function(){return $expression;})()") {
            callback(PageScript.string(it))
        }
    }

    /**
     * Like [requestEditPayload], but answers null while a word is composed or a line drawn, unless
     * [evenIfBusy]. Only reads: the caret and an open cell editor stay as they are.
     */
    fun requestEditsToKeep(
        kind: EditingKind,
        evenIfBusy: Boolean,
        callback: (String?) -> Unit,
    ) {
        page.evaluateJavascript(script.call("isTakingInput")) { busy ->
            if (busy == "true" && !evenIfBusy) callback(null)
            else requestEditPayload(kind, callback)
        }
    }

    private companion object {
        const val MOST_COLORS = 32
    }
}
