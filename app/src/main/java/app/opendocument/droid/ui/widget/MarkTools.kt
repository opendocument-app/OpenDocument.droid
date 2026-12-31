package app.opendocument.droid.ui.widget

import android.content.Context
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import app.opendocument.droid.R
import app.opendocument.droid.ui.widget.EditingToolSpecs.MARK_COLORS
import app.opendocument.droid.ui.widget.EditingToolSpecs.Mark
import app.opendocument.droid.ui.widget.EditingToolSpecs.SIGNATURE_TOOL
import app.opendocument.droid.ui.widget.EditingTools.Companion.ERASER_TOOL
import app.opendocument.droid.ui.widget.EditingTools.Companion.PEN_TOOL

/** The tools that stay armed: the marks and the signature of a pdf, a document's pen, erasers. */
internal class MarkTools(
    private val context: Context,
    private val row: EditingToolRow,
    private val popups: EditingPopups,
    private val actions: ToolActions,
) {

    private val tools = mutableMapOf<String, View>()

    /** Shows which tool is armed, or none. */
    fun showArmed(tool: String?) {
        for ((name, view) in tools) {
            view.isSelected = name == tool
        }
    }

    fun addMark(mark: Mark) =
        addColored(mark) { color, recolor ->
            actions.listener()?.onMarkTool(mark.tool, color, recolor)
        }

    /** Takes each mark it touches whole. */
    fun addMarkEraser() = addEraser { actions.listener()?.onMarkTool(ERASER_TOOL, 0, false) }

    /** The pen of a document, which stays on until pressed again, and the eraser. */
    fun addDrawing() {
        addColored(PEN) { color, recolor ->
            actions.listener()?.onDrawTool(PEN_TOOL, color, recolor)
        }
        addEraser { actions.listener()?.onDrawTool(ERASER_TOOL, 0, false) }
    }

    /** A tap places the kept signature, a long press draws a new one. */
    fun addSignature() {
        val tool = row.add(R.drawable.ic_signature, R.string.tool_mark_signature, SIGNATURE_TOOL)
        tool.setOnClickListener {
            actions.ifOffered(SIGNATURE_TOOL) { actions.listener()?.onSignatureTool(false) }
        }
        tool.setOnLongClickListener {
            actions.ifOffered(SIGNATURE_TOOL) { actions.listener()?.onSignatureTool(true) }

            true
        }

        ViewCompat.replaceAccessibilityAction(
            tool,
            AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
            context.getString(R.string.signature_draw_new),
            null,
        )

        tools[SIGNATURE_TOOL] = tool
    }

    /** A tool with colours on its long press. [press] gets the colour, and whether it is new. */
    private fun addColored(mark: Mark, press: (color: Int, recolor: Boolean) -> Unit) {
        val tool = row.add(mark.icon, mark.label, mark.tool)
        row.paintBar(tool, actions.colorOf(mark.tool))
        tool.setOnClickListener {
            actions.ifOffered(mark.tool) { press(actions.colorOf(mark.tool), false) }
        }
        actions.openColorsOnLongPress(tool, mark.tool, mark.label) {
            popups.showPalette(tool, MARK_COLORS) { picked ->
                actions.pickColor(mark.tool, tool, picked)

                press(picked, true)
            }
        }

        tools[mark.tool] = tool
    }

    private fun addEraser(press: () -> Unit) {
        val tool = row.add(R.drawable.ic_eraser, R.string.tool_eraser, ERASER_TOOL)
        tool.setOnClickListener { actions.ifOffered(ERASER_TOOL, press) }

        tools[ERASER_TOOL] = tool
    }

    private companion object {
        val PEN = Mark(PEN_TOOL, R.drawable.ic_draw, R.string.tool_mark_draw)
    }
}
