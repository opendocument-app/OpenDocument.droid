package app.opendocument.droid.ui.widget

import android.content.Context
import android.view.View
import androidx.appcompat.widget.PopupMenu
import app.opendocument.droid.R
import app.opendocument.droid.ui.widget.EditingToolSpecs.INDENTS
import app.opendocument.droid.ui.widget.EditingToolSpecs.LISTS
import app.opendocument.droid.ui.widget.EditingToolSpecs.LIST_TOOL
import app.opendocument.droid.ui.widget.EditingToolSpecs.ListTool
import org.json.JSONObject

/** Bullets, numbers and the indents, and how a list is numbered. */
internal class ListTools(
    private val context: Context,
    private val row: EditingToolRow,
    private val popups: EditingPopups,
    private val actions: ToolActions,
    private val offered: OfferedTools,
) {

    /** By the kind of list. */
    private val lists = mutableMapOf<String, View>()
    private var stylesTool: View? = null
    private var restartTool: View? = null

    private var style = SelectionStyle()

    /**
     * A long press on a list opens how it is numbered or bulleted, which a [wide] strip has tools
     * for.
     */
    fun add(wide: Boolean) {
        if (offered.formats("list")) {
            LISTS.forEach(::addList)
        }
        if (offered.takes("shiftIndent")) {
            for ((icon, label, out) in INDENTS) {
                row.add(icon, label, LIST_TOOL).setOnClickListener {
                    actions.ifOffered(LIST_TOOL) { actions.listener()?.onShiftIndent(out) }
                }
            }
        }
        if (wide && offered.formats("listLabel")) {
            addStyles()
        }
        if (wide && offered.canRestartLists) {
            restartTool =
                row.add(R.drawable.ic_list_restart, R.string.tool_restart_numbering, LIST_TOOL)
                    .apply {
                        setOnClickListener { actions.ifOffered(LIST_TOOL) { restartNumbering() } }
                    }
        }
    }

    fun show(style: SelectionStyle) {
        this.style = style

        for ((kind, tool) in lists) {
            tool.isSelected = !row.isLocked && style.list == kind
        }
        stylesTool?.let { enable(it, style.list != null) }
        restartTool?.let {
            enable(it, style.canRestartList)
            it.isSelected = !row.isLocked && style.canRestartList && style.restartsList
        }
    }

    /** A locked tool stays pressable, as it offers pro. */
    private fun enable(tool: View, isUsable: Boolean) {
        tool.isEnabled = row.isLocked || isUsable
        tool.alpha =
            when {
                row.isLocked -> EditingToolRow.PRO_ALPHA
                isUsable -> 1f
                else -> EditingToolRow.DISABLED_ALPHA
            }
    }

    private fun addList(list: ListTool) {
        val tool = row.add(list.icon, list.label, LIST_TOOL)
        tool.setOnClickListener {
            actions.ifOffered(LIST_TOOL) { actions.listener()?.onToggleStyle(list.property) }
        }
        if (offered.formats("listLabel") || canRestart(list)) {
            row.onLongPress(tool, context.getString(R.string.tool_list_style)) {
                actions.ifOffered(LIST_TOOL) { showStyles(tool, list) }
            }
        }
        lists[list.kind] = tool
    }

    private fun addStyles() {
        val styles =
            row.add(R.drawable.ic_format_list_numbered, R.string.tool_list_style, LIST_TOOL)
        row.showGlyph(styles, GLYPH_LIST_STYLE)
        styles.setOnClickListener {
            actions.ifOffered(LIST_TOOL) {
                showStyles(styles, LISTS.firstOrNull { it.kind == style.list } ?: LISTS.last())
            }
        }
        stylesTool = styles
    }

    private fun canRestart(list: ListTool) = list.kind == "ordered" && offered.canRestartLists

    /** A second press lets the item count on from the one before it. */
    private fun restartNumbering() {
        actions.format("listStart", if (style.restartsList) JSONObject.NULL else 1)
    }

    /** The numbers or the bullets [list] can have. Outside of one, the pick makes it. */
    private fun showStyles(anchor: View, list: ListTool) {
        val inList = style.list == list.kind
        val current = style.listLabel(list.labelKey)
        val menu = PopupMenu(context, anchor)
        val labels = if (offered.formats("listLabel")) list.labels else emptyList()
        for ((index, label) in labels.withIndex()) {
            menu.menu.add(0, index, index, label.second).apply {
                isCheckable = true
                isChecked = inList && label.first == current
            }
        }
        val restarts = inList && style.canRestartList
        if (canRestart(list) && (restarts || labels.isEmpty())) {
            menu.menu.add(0, labels.size, labels.size, R.string.tool_restart_numbering).apply {
                isEnabled = restarts
                isCheckable = true
                isChecked = restarts && style.restartsList
            }
        }
        menu.setOnMenuItemClickListener { item ->
            val label = labels.getOrNull(item.itemId)
            if (label == null) {
                restartNumbering()
            } else {
                val format = JSONObject()
                if (!inList) {
                    format.put("list", list.kind)
                }
                format.put("listLabel", JSONObject().put(list.labelKey, label.first))
                actions.listener()?.onFormat(format)
            }

            true
        }
        popups.show(menu)
    }

    private companion object {
        const val GLYPH_LIST_STYLE = "1.a"
    }
}
