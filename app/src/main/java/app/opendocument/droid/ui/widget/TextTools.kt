package app.opendocument.droid.ui.widget

import android.content.Context
import android.graphics.Color
import android.view.View
import android.widget.TextView
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.ViewCompat
import app.opendocument.droid.R
import app.opendocument.droid.ui.widget.EditingToolSpecs.ALIGNMENTS
import app.opendocument.droid.ui.widget.EditingToolSpecs.ALIGN_TOOL
import app.opendocument.droid.ui.widget.EditingToolSpecs.FILL_COLOR
import app.opendocument.droid.ui.widget.EditingToolSpecs.FONT_SIZES
import app.opendocument.droid.ui.widget.EditingToolSpecs.FONT_TOOL
import app.opendocument.droid.ui.widget.EditingToolSpecs.HIGHLIGHT_COLOR
import app.opendocument.droid.ui.widget.EditingToolSpecs.Kind
import app.opendocument.droid.ui.widget.EditingToolSpecs.MORE_TOGGLES
import app.opendocument.droid.ui.widget.EditingToolSpecs.SIZE_TOOL
import app.opendocument.droid.ui.widget.EditingToolSpecs.TEXT_COLOR
import app.opendocument.droid.ui.widget.EditingToolSpecs.Toggle
import org.json.JSONObject

/** The tools for how text looks: its colours, toggles, font, size and alignment. */
internal class TextTools(
    private val context: Context,
    private val row: EditingToolRow,
    private val popups: EditingPopups,
    private val actions: ToolActions,
    private val offered: OfferedTools,
) {

    private val isSheet = offered.kind == Kind.SHEET

    /** The highlighter of a document, or the fill of a sheet, named by [groundKey]. */
    private var groundTool: View? = null
    private val groundKey = if (isSheet) FILL_COLOR else HIGHLIGHT_COLOR

    private val toggles = mutableMapOf<String, View>()
    private val alignTools = mutableMapOf<String, View>()
    private var sizeTool: View? = null
    private var fontTool: TextView? = null
    private var stepper: View? = null

    private var style = SelectionStyle()

    fun addColors() {
        if (offered.formats(groundKey)) {
            addGround()
        }
        if (offered.formats(TEXT_COLOR)) {
            addTextColor()
        }
    }

    fun addToggles(toggles: List<Toggle>) {
        for (toggle in toggles) {
            if (!offered.formats(toggle.format)) {
                continue
            }

            val tool = row.add(toggle.icon, toggle.label, toggle.property)
            tool.setOnClickListener {
                actions.ifOffered(toggle.property) {
                    actions.listener()?.onToggleStyle(toggle.property)
                }
            }

            if (toggle.glyph != null) {
                row.showGlyph(tool, toggle.glyph)
            }

            this.toggles[toggle.property] = tool
        }
    }

    /** The tools of the text group. A [wide] strip has room for the font first, and a stepper. */
    fun addGroup(wide: Boolean) {
        addToggles(MORE_TOGGLES)
        if (wide && offered.formats("font")) {
            addFont()
        }
        if (offered.formats("size")) {
            if (wide) addStepper() else addSizeTool()
        }
        if (offered.formats("align")) {
            addAlignments()
        }
        if (!wide && offered.formats("font")) {
            addFont()
        }
    }

    /** Shows what the selection is in. A key the page left out is one its runs disagree on. */
    fun show(style: SelectionStyle) {
        this.style = style

        for ((property, tool) in toggles) {
            tool.isSelected =
                !row.isLocked &&
                    when (property) {
                        "superscript" -> style.position == "super"
                        "subscript" -> style.position == "sub"
                        else -> style.isOn(property)
                    }
        }
        fontTool?.text = style.font ?: context.getString(R.string.tool_font)
        // the free tool works when locked, so it shows what it would take off
        groundTool?.isSelected = !row.isLocked(groundKey) && style.has(groundKey)
        showSize(style.size)
        for ((value, tool) in alignTools) {
            tool.isSelected = !row.isLocked && value == style.align
        }
    }

    /** The caption is the size the text is in; the icon alone means the runs disagree. */
    private fun showSize(size: String?) {
        val spoken = size?.let { context.getString(R.string.tool_font_size_points, it) }
        sizeTool?.let { tool ->
            row.setCaption(tool, size)
            ViewCompat.setStateDescription(tool, spoken)
        }
        stepper?.let {
            val number = it.findViewById<TextView>(R.id.editing_stepper_size)
            number.text = size.orEmpty()
            ViewCompat.setStateDescription(number, spoken)
        }
    }

    /** The highlighter, or a sheet's fill: a tap flips it on the selection, in its bar's colour. */
    private fun addGround() {
        val label = if (isSheet) R.string.tool_fill else R.string.tool_highlight
        val ground =
            row.add(
                if (isSheet) R.drawable.ic_format_color_fill else R.drawable.ic_highlight,
                label,
                groundKey,
            )
        row.paintBar(ground, actions.colorOf(groundKey))
        ground.setOnClickListener {
            actions.ifOffered(groundKey) {
                actions.format(
                    groundKey,
                    if (ground.isSelected) JSONObject.NULL
                    else EditingToolSpecs.hex(actions.colorOf(groundKey)),
                )
            }
        }
        actions.openColorsOnLongPress(ground, groundKey, label) {
            popups.showFormattingPalette(
                label,
                if (isSheet) R.string.color_no_fill else R.string.color_none,
                actions::requestDocumentColors,
            ) { color ->
                if (color == Color.TRANSPARENT) {
                    actions.format(groundKey, JSONObject.NULL)
                } else {
                    applyColor(groundKey, ground, color)
                }
            }
        }
        groundTool = ground
    }

    /**
     * A tap colours the selection in the bar's colour. Where that would show no change it opens the
     * colours: before one is picked, as the bar starts near black, and on text that has it.
     */
    private fun addTextColor() {
        val tool = row.add(R.drawable.ic_text_color, R.string.tool_text_color, TEXT_COLOR)
        row.paintBar(tool, actions.colorOf(TEXT_COLOR))
        val openPalette = {
            popups.showFormattingPalette(
                R.string.tool_text_color,
                null,
                actions::requestDocumentColors,
            ) {
                applyColor(TEXT_COLOR, tool, it)
            }
        }
        tool.setOnClickListener {
            actions.ifOffered(TEXT_COLOR) {
                val color = EditingToolSpecs.hex(actions.colorOf(TEXT_COLOR))
                if (!actions.hasPickedColor(TEXT_COLOR) || style.color == color) {
                    openPalette()
                } else {
                    actions.format(TEXT_COLOR, color)
                }
            }
        }
        actions.openColorsOnLongPress(tool, TEXT_COLOR, R.string.tool_text_color, openPalette)
    }

    private fun applyColor(key: String, tool: View, color: Int) {
        actions.pickColor(key, tool, color)
        actions.format(key, EditingToolSpecs.hex(color))
    }

    /** The family of the selection; a tap opens the families most phones and computers have. */
    private fun addFont() {
        val tool = row.inflate(R.layout.item_editing_tool_font)
        tool.contentDescription = context.getString(R.string.tool_font)
        TooltipCompat.setTooltipText(tool, tool.contentDescription)
        row.markIfPro(tool, FONT_TOOL)
        tool.setOnClickListener {
            actions.ifOffered(FONT_TOOL) {
                popups.showFonts(tool, style.font) { actions.format("font", it) }
            }
        }

        fontTool = tool.findViewById(R.id.editing_tool_font_name)
        row.addView(tool)
    }

    /** The size the text is in, under its icon; a tap opens every size. */
    private fun addSizeTool() {
        val size = row.add(R.drawable.ic_format_size, R.string.tool_font_size, SIZE_TOOL)
        size.setOnClickListener { openSizes() }
        sizeTool = size
    }

    /** Smaller, the size, which opens every size, and larger. */
    private fun addStepper() {
        val stepper = row.inflate(R.layout.item_editing_tool_stepper)
        val smaller = stepper.findViewById<View>(R.id.editing_stepper_smaller)
        val size = stepper.findViewById<View>(R.id.editing_stepper_size)
        val larger = stepper.findViewById<View>(R.id.editing_stepper_larger)

        smaller.setOnClickListener { actions.ifOffered(SIZE_TOOL) { step(-1) } }
        size.setOnClickListener { openSizes() }
        larger.setOnClickListener { actions.ifOffered(SIZE_TOOL) { step(1) } }
        val parts = listOf(smaller, size, larger)
        for (part in parts) {
            TooltipCompat.setTooltipText(part, part.contentDescription)
        }
        row.markIfPro(stepper, SIZE_TOOL, spoken = parts)

        this.stepper = stepper
        row.addView(stepper)
    }

    private fun openSizes() {
        actions.ifOffered(SIZE_TOOL) {
            popups.showSizes(style.size) { actions.format("size", "${it}pt") }
        }
    }

    /** Sets the next of [FONT_SIZES] above or below the selection's size: [direction] 1 or -1. */
    private fun step(direction: Int) {
        val current = style.size?.toFloatOrNull() ?: return
        val next =
            if (direction > 0) FONT_SIZES.firstOrNull { it > current }
            else FONT_SIZES.lastOrNull { it < current }

        next?.let { actions.format("size", "${it}pt") }
    }

    private fun addAlignments() {
        for (alignment in ALIGNMENTS) {
            // a cell has no justify
            if (isSheet && alignment.value == "justify") {
                continue
            }

            val tool = row.add(alignment.icon, alignment.label, ALIGN_TOOL)
            tool.setOnClickListener {
                actions.ifOffered(ALIGN_TOOL) { actions.format("align", alignment.value) }
            }

            alignTools[alignment.value] = tool
        }
    }
}
