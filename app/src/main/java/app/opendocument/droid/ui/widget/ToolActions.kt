package app.opendocument.droid.ui.widget

import android.content.Context
import android.view.View
import androidx.annotation.ColorInt
import androidx.annotation.StringRes
import app.opendocument.droid.R
import app.opendocument.droid.ui.widget.EditingToolSpecs.STARTING_COLORS
import org.json.JSONObject

/**
 * What the tools of the strip do when pressed: they reach [listener], or offer pro where locked.
 * Keeps the colour of each as the document is edited, which is what its bar shows.
 */
internal class ToolActions(
    private val context: Context,
    private val row: EditingToolRow,
    val listener: () -> EditingTools.Listener?,
) {

    private val colors = STARTING_COLORS.toMutableMap()
    private val picked = mutableSetOf<String>()

    /** What [tool] applies, initially the colour in [STARTING_COLORS]. */
    @ColorInt fun colorOf(tool: String): Int = colors.getValue(tool)

    /** Whether the reader has chosen the colour of [tool]. */
    fun hasPickedColor(tool: String): Boolean = tool in picked

    /** [view] is where [tool] stands in the row. */
    fun pickColor(tool: String, view: View, @ColorInt color: Int) {
        colors[tool] = color
        picked += tool

        row.paintBar(view, color)
    }

    fun ifOffered(tool: String, action: () -> Unit) {
        if (row.isLocked(tool)) {
            listener()?.onLocked()
        } else {
            action()
        }
    }

    fun format(key: String, value: Any) {
        listener()?.onFormat(JSONObject().put(key, value))
    }

    fun requestDocumentColors(callback: (List<Int>) -> Unit) {
        listener()?.requestDocumentColors(callback) ?: callback(emptyList())
    }

    /**
     * Puts the colours of [tool] on the long press of [view]. That is where the name of a tool is
     * otherwise read out, so the screen reader is told what the press does instead.
     */
    fun openColorsOnLongPress(
        view: View,
        tool: String,
        @StringRes label: Int,
        open: () -> Unit,
    ) {
        row.onLongPress(
            view,
            context.getString(R.string.tool_color_of, context.getString(label)),
        ) {
            ifOffered(tool, open)
        }
    }
}
