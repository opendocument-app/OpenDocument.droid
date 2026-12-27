package app.opendocument.droid.ui.widget

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup.MarginLayoutParams
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.children
import app.opendocument.droid.R
import org.json.JSONObject

/**
 * Formatting and annotation tools below the edit bar. A narrow strip shows the tools used most and
 * a button per group of the rest, which swaps the strip for that group; a wide one shows every
 * group in one row. Long-press opens colors; page callbacks update selection. Locked editions offer
 * only [FREE_TOOLS]. The free app marks the rest with a dot, during the trial too.
 */
class EditingTools(context: Context, attributeSet: AttributeSet?) :
    HorizontalScrollView(context, attributeSet) {

    interface Listener {

        /** Flip `bold`, `italic`, `underline` or `strikethrough` on the selection. */
        fun onToggleStyle(property: String)

        /** State [style] on the selection, in the keys `odr.editing.format` takes. */
        fun onFormat(style: JSONObject)

        /** Call [function] of `odr.editing` on the selected rows or columns, with [where]. */
        fun onEditStructure(function: String, where: String?)

        /** Add, delete or move the slide being edited, or put a text box on it. */
        fun onEditSlide(edit: SlideEdit)

        /** A marking tool was pressed, or given a new [color] where [recolor]. */
        fun onMarkTool(tool: String, @ColorInt color: Int, recolor: Boolean)

        /** The signature tool: places the kept signature, or [drawNew] opens the pad first. */
        fun onSignatureTool(drawNew: Boolean)

        /** Authored colours available on the displayed document page or sheet. */
        fun requestDocumentColors(callback: (List<Int>) -> Unit)

        /** A tool of pro's was tapped in a build without it, or the badge was. */
        fun onLocked()
    }

    /** What the slide tools do to the selected slide, else the one in the middle of the screen. */
    enum class SlideEdit {
        ADD,
        DELETE,
        EARLIER,
        LATER,
        TEXT_BOX,
    }

    private enum class Kind {
        DOCUMENT,
        SHEET,
        PRESENTATION,
        PDF,
    }

    private enum class Group {
        TEXT,
        TABLE,
        SLIDES,
    }

    var listener: Listener? = null

    private val colorPicker = EditingColorPicker(context)

    private val row: LinearLayout

    /** What the strip is showing tools for, or null while it is hidden. */
    private var kind: Kind? = null

    /** The group a narrow strip has swapped in, or null for the strip itself. */
    private var group: Group? = null

    /** Whether pro's tools only offer pro, rather than doing anything - see [showFormatting]. */
    private var locked = false

    /** The trial's days left, while pro's tools work but are still marked. */
    private var trialDays: Int? = null

    /** Whether the strip counts the trial's days. */
    val showsTrial: Boolean
        get() = trialDays != null

    /** Whether pro's tools carry the dot and the badge leads: locked, or in the trial. */
    private val marked: Boolean
        get() = locked || trialDays != null

    /** The tools that share out the width the strip has, see [fitTools]. */
    private val tools = mutableListOf<View>()
    private val toggles = mutableMapOf<String, View>()
    private val alignTools = mutableMapOf<String, View>()
    private val markTools = mutableMapOf<String, View>()

    /** What each tool applies, which is what its bar shows. Kept as the document is edited. */
    private val toolColors = STARTING_COLORS.toMutableMap()
    private var textColorPicked = false

    /** The highlighter of a document, or the fill of a sheet, named by [groundKey]. */
    private var groundTool: View? = null
    private var groundKey = HIGHLIGHT_COLOR
    private var sizeTool: View? = null
    private var stepper: View? = null
    private var popup: PopupWindow? = null

    /** The selection's style as the page last reported it, kept for a strip laid out again. */
    private var style = JSONObject()
    private var armedTool: String? = null

    init {
        LayoutInflater.from(context).inflate(R.layout.view_editing_tools, this, true)

        row = findViewById(R.id.editing_tools_row)

        isFillViewport = true
        isHorizontalScrollBarEnabled = false
        visibility = View.GONE
    }

    override fun onDetachedFromWindow() {
        dismissPopups()
        super.onDetachedFromWindow()
    }

    // a new width can fit every group in one row, or no longer fit them
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)

        if (w != oldw && kind != null) {
            post { build() }
        }
    }

    fun hide() {
        dismissPopups()
        kind = null
        visibility = View.GONE
    }

    /**
     * The formatting tools. A [sheet] takes a fill where a document takes a highlight, no
     * `justify`, and the table's tools. [locked] adds pro's badge, and makes every tool but the
     * free one offer pro. [trialDays] marks them the same way, and the badge counts the days. A
     * [presentation] adds the slide tools.
     */
    fun showFormatting(
        sheet: Boolean,
        locked: Boolean,
        trialDays: Int?,
        presentation: Boolean = false,
    ) {
        val kind =
            when {
                sheet -> Kind.SHEET
                presentation -> Kind.PRESENTATION
                else -> Kind.DOCUMENT
            }
        show(kind, locked, trialDays)
    }

    /** The five marking tools of a pdf, each with a colour of its own, and the signature. */
    fun showMarking(locked: Boolean, trialDays: Int?) {
        show(Kind.PDF, locked, trialDays)
    }

    private fun show(kind: Kind, locked: Boolean, trialDays: Int?) {
        this.kind = kind
        this.locked = locked
        this.trialDays = trialDays
        group = null
        style = JSONObject()
        armedTool = null

        build()

        visibility = View.VISIBLE
    }

    /** Shows which of the toggles the selection has on, and the size it is set in. */
    fun setSelectionStyle(style: JSONObject) {
        this.style = style

        showStyle()
    }

    /** Shows which marking tool is armed, or none. */
    fun setArmedTool(tool: String?) {
        armedTool = tool

        for ((name, view) in markTools) {
            view.isSelected = name == tool
        }
    }

    /** Lays the strip out for [kind], as wide as it fits. */
    private fun build() {
        val kind = kind ?: return
        dismissPopups()

        if (kind == Kind.PDF) {
            fill { addMarks() }
        } else {
            val sheet = kind == Kind.SHEET

            val fitsWide =
                width > 0 &&
                    fill { addWide(sheet) }
                        .let {
                            row.measure(UNSPECIFIED, UNSPECIFIED)
                            row.measuredWidth <= width
                        }
            if (!fitsWide) {
                fill { addNarrow(sheet) }
            }
        }

        fitTools()
        showStyle()
        setArmedTool(armedTool)
        scrollTo(0, 0)
    }

    private fun fill(add: () -> Unit) {
        row.removeAllViews()
        tools.clear()
        toggles.clear()
        alignTools.clear()
        markTools.clear()
        groundTool = null
        sizeTool = null
        stepper = null

        add()
    }

    /** The tools used most, then a button per group of the rest. */
    private fun addNarrow(sheet: Boolean) {
        when (group) {
            null -> {
                addBadge()
                addGround(sheet)
                addTextColor()
                addToggles(BASIC_TOGGLES)
                addGroupButton(
                    Group.TEXT,
                    R.drawable.ic_format_size,
                    R.string.tool_group_text,
                    GLYPH_TEXT_GROUP,
                )
                if (sheet) {
                    addGroupButton(Group.TABLE, R.drawable.ic_table_edit, R.string.tool_group_table)
                }
                if (kind == Kind.PRESENTATION) {
                    addGroupButton(Group.SLIDES, R.drawable.ic_slides, R.string.tool_group_slides)
                }
            }
            Group.TEXT -> {
                addBack()
                addToggles(listOf(STRIKETHROUGH))
                addSizeTool()
                addAlignments(sheet)
            }
            Group.TABLE -> {
                addBack()
                addStructureEdits()
            }
            Group.SLIDES -> {
                addBack()
                addSlideEdits()
            }
        }
    }

    /** Every group opened out, with a line between them. */
    private fun addWide(sheet: Boolean) {
        addBadge()
        addGround(sheet)
        addTextColor()
        addDivider()
        addToggles(BASIC_TOGGLES + STRIKETHROUGH)
        addDivider()
        addStepper()
        addAlignments(sheet)
        if (sheet) {
            addDivider()
            addStructureEdits()
        }
        if (kind == Kind.PRESENTATION) {
            addDivider()
            addSlideEdits()
        }
    }

    /** Pro's badge, in front of a marked row, saying whose the dotted tools are. */
    private fun addBadge() {
        if (!marked) {
            return
        }

        val badge =
            LayoutInflater.from(context).inflate(R.layout.item_editing_tool_badge, row, false)
                as TextView
        val days = trialDays
        badge.text =
            if (days != null) {
                resources.getQuantityString(R.plurals.tool_pro_badge_trial, days, days)
            } else {
                context.getString(R.string.tool_pro_badge)
            }
        badge.isSelected = true
        badge.setOnClickListener { listener?.onLocked() }
        row.addView(badge)
    }

    /** The highlighter, or a sheet's fill: a tap flips it on the selection, in its bar's colour. */
    private fun addGround(sheet: Boolean) {
        groundKey = if (sheet) FILL_COLOR else HIGHLIGHT_COLOR
        val label = if (sheet) R.string.tool_fill else R.string.tool_highlight
        val ground =
            addTool(
                if (sheet) R.drawable.ic_format_color_fill else R.drawable.ic_highlight,
                label,
                groundKey,
            )
        paintBar(ground, groundKey)
        ground.setOnClickListener {
            ifOffered(groundKey) {
                listener?.onFormat(
                    JSONObject()
                        .put(
                            groundKey,
                            if (ground.isSelected) JSONObject.NULL else hex(colorOf(groundKey)),
                        )
                )
            }
        }
        addColorPress(ground, groundKey, label) {
            showFormattingPalette(
                label,
                if (sheet) R.string.color_no_fill else R.string.color_none,
            ) { color ->
                if (color == Color.TRANSPARENT) {
                    listener?.onFormat(JSONObject().put(groundKey, JSONObject.NULL))

                    return@showFormattingPalette
                }

                setToolColor(groundKey, ground, color)

                listener?.onFormat(JSONObject().put(groundKey, hex(color)))
            }
        }
        groundTool = ground
    }

    /** The text colour of the selection as last reported, empty where it has several. */
    internal val selectionColor: String
        get() = style.optString(TEXT_COLOR)

    /**
     * A tap colours the selection in the bar's colour. Where that would show no change it opens the
     * colours: before one is picked, as the bar starts near black, and on text that has it.
     */
    private fun addTextColor() {
        val tool = addTool(R.drawable.ic_text_color, R.string.tool_text_color, TEXT_COLOR)
        paintBar(tool, TEXT_COLOR)
        val openPalette = {
            showFormattingPalette(R.string.tool_text_color) { color ->
                setToolColor(TEXT_COLOR, tool, color)
                textColorPicked = true

                listener?.onFormat(JSONObject().put(TEXT_COLOR, hex(color)))
            }
        }
        tool.setOnClickListener {
            ifOffered(TEXT_COLOR) {
                val color = colorOf(TEXT_COLOR)
                if (!textColorPicked || selectionColor == hex(color)) {
                    openPalette()
                } else {
                    listener?.onFormat(JSONObject().put(TEXT_COLOR, hex(color)))
                }
            }
        }
        addColorPress(tool, TEXT_COLOR, R.string.tool_text_color, openPalette)
    }

    private fun addToggles(toggles: List<Toggle>) {
        for (toggle in toggles) {
            val tool = addTool(toggle.icon, toggle.label, toggle.property)
            tool.setOnClickListener {
                ifOffered(toggle.property) { listener?.onToggleStyle(toggle.property) }
            }

            this.toggles[toggle.property] = tool
        }
    }

    /**
     * Swaps the strip for [group]. Opens even where its tools are locked, so that the free app sees
     * what pro holds. [glyph] is drawn in place of [icon].
     */
    private fun addGroupButton(
        group: Group,
        @DrawableRes icon: Int,
        @StringRes label: Int,
        glyph: String? = null,
    ) {
        val tool = addTool(icon, label, null)
        if (glyph != null) {
            tool.findViewById<View>(R.id.editing_tool_icon).visibility = View.GONE
            tool.findViewById<TextView>(R.id.editing_tool_glyph).apply {
                text = glyph
                visibility = View.VISIBLE
            }
        }
        tool.findViewById<View>(R.id.editing_tool_group_mark).visibility = View.VISIBLE
        tool.setOnClickListener { swapTo(group) }
    }

    private fun addBack() {
        addTool(R.drawable.ic_chevron_left, R.string.tool_group_back, null).setOnClickListener {
            swapTo(null)
        }
    }

    private fun swapTo(group: Group?) {
        this.group = group
        build()

        // the button that was pressed is gone, so the screen reader starts on the new row
        row.getChildAt(0)
            ?.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
    }

    /** The size the text is in, under its icon; a tap opens every size. */
    private fun addSizeTool() {
        val size = addTool(R.drawable.ic_format_size, R.string.tool_font_size, SIZE_TOOL)
        size.setOnClickListener { ifOffered(SIZE_TOOL) { showSizes() } }
        sizeTool = size
    }

    /** Smaller, the size, which opens every size, and larger. */
    private fun addStepper() {
        val stepper =
            LayoutInflater.from(context).inflate(R.layout.item_editing_tool_stepper, row, false)

        stepper.findViewById<View>(R.id.editing_stepper_smaller).setOnClickListener {
            ifOffered(SIZE_TOOL) { step(-1) }
        }
        stepper.findViewById<View>(R.id.editing_stepper_size).setOnClickListener {
            ifOffered(SIZE_TOOL) { showSizes() }
        }
        stepper.findViewById<View>(R.id.editing_stepper_larger).setOnClickListener {
            ifOffered(SIZE_TOOL) { step(1) }
        }
        val parts = STEPPER_PARTS.map { stepper.findViewById<View>(it) }
        for (part in parts) {
            TooltipCompat.setTooltipText(part, part.contentDescription)
        }
        markIfPro(stepper, SIZE_TOOL, spoken = parts)

        this.stepper = stepper
        row.addView(stepper)
    }

    /** Sets the next of [FONT_SIZES] above or below the selection's size: [direction] 1 or -1. */
    private fun step(direction: Int) {
        val current = selectionSize()?.toFloatOrNull() ?: return
        val next =
            if (direction > 0) FONT_SIZES.firstOrNull { it > current }
            else FONT_SIZES.lastOrNull { it < current }

        next?.let { listener?.onFormat(JSONObject().put("size", "${it}pt")) }
    }

    private fun addAlignments(sheet: Boolean) {
        for (alignment in ALIGNMENTS) {
            // a cell has no justify
            if (sheet && alignment.value == "justify") {
                continue
            }

            val tool = addTool(alignment.icon, alignment.label, ALIGN_TOOL)
            tool.setOnClickListener {
                ifOffered(ALIGN_TOOL) {
                    listener?.onFormat(JSONObject().put("align", alignment.value))
                }
            }

            alignTools[alignment.value] = tool
        }
    }

    private fun addStructureEdits() {
        for (edit in STRUCTURE_EDITS) {
            addTool(edit.icon, edit.label, STRUCTURE_TOOL).setOnClickListener {
                ifOffered(STRUCTURE_TOOL) { listener?.onEditStructure(edit.function, edit.where) }
            }
        }
    }

    private fun addSlideEdits() {
        for (edit in SLIDE_EDITS) {
            addTool(edit.icon, edit.label, SLIDE_TOOL).setOnClickListener {
                ifOffered(SLIDE_TOOL) { listener?.onEditSlide(edit.edit) }
            }
        }
    }

    private fun addMarks() {
        addBadge()

        for (mark in MARKS) {
            val tool = addTool(mark.icon, mark.label, mark.tool)
            paintBar(tool, mark.tool)
            tool.setOnClickListener {
                ifOffered(mark.tool) { listener?.onMarkTool(mark.tool, colorOf(mark.tool), false) }
            }
            addColorPress(tool, mark.tool, mark.label) {
                showPalette(tool, MARK_COLORS) { picked ->
                    setToolColor(mark.tool, tool, picked)

                    listener?.onMarkTool(mark.tool, picked, true)
                }
            }

            markTools[mark.tool] = tool
        }

        addSignature()
    }

    /** After Draw: a tap places the kept signature, a long press draws a new one. */
    private fun addSignature() {
        val tool = addTool(R.drawable.ic_signature, R.string.tool_mark_signature, SIGNATURE_TOOL)
        tool.setOnClickListener { ifOffered(SIGNATURE_TOOL) { listener?.onSignatureTool(false) } }
        tool.setOnLongClickListener {
            ifOffered(SIGNATURE_TOOL) { listener?.onSignatureTool(true) }

            true
        }

        ViewCompat.replaceAccessibilityAction(
            tool,
            AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
            context.getString(R.string.signature_draw_new),
            null,
        )

        markTools[SIGNATURE_TOOL] = tool
    }

    private fun addDivider() {
        LayoutInflater.from(context).inflate(R.layout.item_editing_tool_divider, row, true)
    }

    /**
     * Shares the width the badge leaves out between the tools: no wider than a tool is drawn, and
     * no narrower than [MIN_TOOL_DP]. Below that the strip scrolls.
     */
    private fun fitTools() {
        val available = width - row.paddingStart - row.paddingEnd
        if (available <= 0 || tools.isEmpty()) {
            return
        }

        var others = 0
        for (child in row.children) {
            if (child !in tools) {
                child.measure(UNSPECIFIED, UNSPECIFIED)
                val margins = child.layoutParams as MarginLayoutParams
                others += child.measuredWidth + margins.marginStart + margins.marginEnd
            }
        }

        val density = resources.displayMetrics.density
        val each =
            ((available - others) / tools.size).coerceIn(
                (MIN_TOOL_DP * density).toInt(),
                (TOOL_DP * density).toInt(),
            )
        for (tool in tools) {
            tool.layoutParams.width = each
        }
        row.requestLayout()
    }

    /** What the selection is in: toggles on, highlight, size and alignment. */
    private fun showStyle() {
        for ((property, view) in toggles) {
            view.isSelected = !locked && style.optBoolean(property, false)
        }

        // isNull is also true of a key the page left out, where the runs disagree
        // the free tool works when locked, so it shows what it would take off
        groundTool?.isSelected = !isLocked(groundKey) && !style.isNull(groundKey)

        // the caption is the size the text is in; the icon alone means the runs disagree
        val size = selectionSize()
        val spoken = size?.let { context.getString(R.string.tool_font_size_points, it) }
        sizeTool?.let { tool ->
            captionOf(tool, size)
            ViewCompat.setStateDescription(tool, spoken)
        }
        stepper?.let {
            val number = it.findViewById<TextView>(R.id.editing_stepper_size)
            number.text = size.orEmpty()
            ViewCompat.setStateDescription(number, spoken)
        }

        val align = style.optString("align", "").takeIf { !style.isNull("align") }
        for ((value, view) in alignTools) {
            view.isSelected = !locked && value == align
        }
    }

    /** The size the selection is in, in points, or null where the runs disagree. */
    private fun selectionSize(): String? =
        style.optString("size", "").removeSuffix("pt").takeIf {
            it.isNotEmpty() && !style.isNull("size")
        }

    /** Whether [tool] only offers pro in this build, rather than doing its work. */
    private fun isLocked(tool: String?) = locked && tool != null && tool !in FREE_TOOLS

    private fun ifOffered(tool: String, action: () -> Unit) {
        if (isLocked(tool)) {
            listener?.onLocked()
        } else {
            action()
        }
    }

    /**
     * Puts the colours of [tool] on its long press. That is where the name of a tool is otherwise
     * read out, so the screen reader is told what the press does instead.
     */
    private fun addColorPress(tool: View, name: String, @StringRes label: Int, open: () -> Unit) {
        val description = context.getString(R.string.tool_color_of, context.getString(label))

        tool.setOnLongClickListener {
            ifOffered(name, open)

            true
        }

        ViewCompat.setAccessibilityDelegate(
            tool,
            object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View,
                    info: AccessibilityNodeInfoCompat,
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)

                    info.addAction(
                        AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                            AccessibilityNodeInfoCompat.ACTION_LONG_CLICK,
                            description,
                        )
                    )
                }
            },
        )
    }

    /** A tool at the end of the row. [name] is null for one that is no one edition's. */
    private fun addTool(@DrawableRes icon: Int, @StringRes label: Int, name: String?): View {
        val tool = LayoutInflater.from(context).inflate(R.layout.item_editing_tool, row, false)

        tool.findViewById<ImageView>(R.id.editing_tool_icon).setImageResource(icon)
        tool.contentDescription = context.getString(label)
        markIfPro(tool, name)

        // no label beside it, so the name is what a long press turns up - on the tools whose long
        // press is not the colours, see addColorPress
        TooltipCompat.setTooltipText(tool, context.getString(label))

        tools.add(tool)
        row.addView(tool)

        return tool
    }

    /**
     * The dot of a pro tool in the free app, and the dimming once it only offers pro. [spoken] are
     * the views a screen reader reaches: the tool, or the stepper's parts one by one.
     */
    private fun markIfPro(tool: View, name: String?, spoken: List<View> = listOf(tool)) {
        if (marked && name != null && name !in FREE_TOOLS) {
            tool.findViewById<View>(R.id.editing_tool_pro_dot).visibility = View.VISIBLE
            // the dot is spoken with the name, "Bold, Pro" as on ios
            for (part in spoken) {
                part.contentDescription =
                    context.getString(R.string.tool_pro_label, part.contentDescription)
            }
        }

        // a tool that only offers pro is dimmed, so the free one is the one that stands out
        if (isLocked(name)) {
            tool.alpha = PRO_ALPHA
        }
    }

    /** Shows [text] under the tool's icon, or nothing where it is null. */
    private fun captionOf(tool: View, text: String?) {
        val caption = tool.findViewById<TextView>(R.id.editing_tool_caption)

        caption.text = text.orEmpty()
        caption.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    /** What [name] applies, initially the colour in [STARTING_COLORS]. */
    @ColorInt private fun colorOf(name: String): Int = toolColors.getValue(name)

    private fun setToolColor(name: String, tool: View, @ColorInt color: Int) {
        toolColors[name] = color

        paintBar(tool, name)
    }

    /** Shows under [tool]'s icon what it applies, so that the bar is what a tap uses. */
    private fun paintBar(tool: View, name: String) {
        val bar = tool.findViewById<View>(R.id.editing_tool_bar)
        bar.visibility = View.VISIBLE

        (bar.background.mutate() as GradientDrawable).setColor(colorOf(name))
    }

    /** Every size at once, under the strip, so that none of them covers the document. */
    private fun showSizes() {
        val grid =
            LayoutInflater.from(context).inflate(R.layout.view_editing_tool_sizes, null)
                as GridLayout
        val current = selectionSize()

        for (size in FONT_SIZES) {
            val chip =
                LayoutInflater.from(context).inflate(R.layout.item_editing_tool_size, grid, false)
                    as TextView
            val number = size.toString()
            chip.layoutParams =
                GridLayout.LayoutParams(chip.layoutParams).apply {
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                }
            chip.text = number
            // the unit is left off the screen, but not out of what is read out
            chip.contentDescription = context.getString(R.string.tool_font_size_points, number)
            chip.isSelected = number == current
            chip.setOnClickListener {
                popup?.dismiss()

                listener?.onFormat(JSONObject().put("size", "${size}pt"))
            }
            grid.addView(chip)
        }

        showPopup(grid, anchor = this, fill = true)
    }

    /** [title] is the tool's name, not its description, which may carry ", Pro". */
    private fun showFormattingPalette(
        @StringRes title: Int,
        @StringRes clearLabel: Int? = null,
        picked: (Int) -> Unit,
    ) {
        colorPicker.show(
            title = context.getString(title),
            clearLabel = clearLabel,
            documentColors = { callback ->
                listener?.requestDocumentColors(callback) ?: callback(emptyList())
            },
            picked = picked,
        )
    }

    /** A pdf tool's colours, as a row under it. */
    private fun showPalette(anchor: View, colors: List<NamedColor>, picked: (Int) -> Unit) {
        val content = LayoutInflater.from(context).inflate(R.layout.view_editing_tool_popup, null)
        val row: LinearLayout = content.findViewById(R.id.editing_tool_popup_row)
        val size = (44 * resources.displayMetrics.density).toInt()
        val margin = (2 * resources.displayMetrics.density).toInt()

        for (named in colors) {
            val swatch = View(context)
            swatch.layoutParams =
                LinearLayout.LayoutParams(size, size).apply { setMargins(margin, 0, margin, 0) }
            swatch.background =
                context.getDrawable(R.drawable.bg_color_swatch)!!.mutate().also {
                    (it as GradientDrawable).setColor(named.color)
                }
            swatch.contentDescription = context.getString(named.name)
            TooltipCompat.setTooltipText(swatch, context.getString(named.name))
            swatch.isClickable = true
            swatch.isFocusable = true
            swatch.setOnClickListener {
                popup?.dismiss()

                picked(named.color)
            }

            row.addView(swatch)
        }

        showPopup(content, anchor, fill = false)
    }

    /** [fill] takes the width of the strip and hangs under it, rather than under [anchor]. */
    private fun showPopup(content: View, anchor: View, fill: Boolean) {
        val popup =
            PopupWindow(
                content,
                if (fill) LinearLayout.LayoutParams.MATCH_PARENT
                else LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                true,
            )
        popup.elevation = 8 * resources.displayMetrics.density
        popup.setBackgroundDrawable(
            GradientDrawable().apply {
                setColor(themeColor(com.google.android.material.R.attr.colorSurfaceContainer))
                cornerRadius = 12 * resources.displayMetrics.density
            }
        )

        this.popup = popup
        popup.showAsDropDown(anchor)
    }

    private fun dismissPopups() {
        colorPicker.dismiss()
        popup?.dismiss()
        popup = null
    }

    @ColorInt
    private fun themeColor(attribute: Int): Int {
        val value = android.util.TypedValue()
        context.theme.resolveAttribute(attribute, value, true)

        return value.data
    }

    private class Toggle(
        val property: String,
        @param:DrawableRes val icon: Int,
        @param:StringRes val label: Int,
    )

    private class NamedColor(@param:ColorInt val color: Int, @param:StringRes val name: Int)

    private class Alignment(
        val value: String,
        @param:DrawableRes val icon: Int,
        @param:StringRes val label: Int,
    )

    /** A call of `odr.editing` on the rows or columns that the selection spans. */
    private class StructureEdit(
        val function: String,
        val where: String?,
        @param:DrawableRes val icon: Int,
        @param:StringRes val label: Int,
    )

    private class SlideTool(
        val edit: SlideEdit,
        @param:DrawableRes val icon: Int,
        @param:StringRes val label: Int,
    )

    private class Mark(
        val tool: String,
        @param:DrawableRes val icon: Int,
        @param:StringRes val label: Int,
    )

    companion object {

        /** The width of a line the Draw tool makes, in pdf points. */
        const val INK_WIDTH = 2f

        /** The two formatting tools that carry a colour, named as [toolColors] keys. */
        private const val TEXT_COLOR = "color"
        private const val HIGHLIGHT_COLOR = "highlight"

        /** The colour behind a cell, which a sheet takes in place of a highlight. */
        private const val FILL_COLOR = "fill"

        /** The tools that carry no colour, and so are only names here. */
        private const val SIZE_TOOL = "size"
        private const val ALIGN_TOOL = "align"
        private const val STRUCTURE_TOOL = "structure"
        private const val SLIDE_TOOL = "slide"

        /** The annotator's name for the tool that places a signature. */
        private const val SIGNATURE_TOOL = "stamp"

        /** What the button of the text group shows in place of an icon. */
        private const val GLYPH_TEXT_GROUP = "Aa"

        /** How wide a tool is drawn, and how narrow it may get before the strip scrolls. */
        private const val TOOL_DP = 48
        private const val MIN_TOOL_DP = 40

        private val UNSPECIFIED = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)

        private val STEPPER_PARTS =
            listOf(
                R.id.editing_stepper_smaller,
                R.id.editing_stepper_size,
                R.id.editing_stepper_larger,
            )

        private val BASIC_TOGGLES =
            listOf(
                Toggle("bold", R.drawable.ic_format_bold, R.string.tool_bold),
                Toggle("italic", R.drawable.ic_format_italic, R.string.tool_italic),
                Toggle("underline", R.drawable.ic_format_underlined, R.string.tool_underline),
            )

        private val STRIKETHROUGH =
            Toggle(
                "strikethrough",
                R.drawable.ic_format_strikethrough,
                R.string.tool_strikethrough,
            )

        /**
         * The tools a locked strip still does the work of. The highlighter, under both names it
         * has: `highlight` is the formatting style and the pdf's marking tool alike, so a reader of
         * either kind of document has the same free tool. A sheet's fill stands in for it.
         */
        private val FREE_TOOLS = setOf(HIGHLIGHT_COLOR, FILL_COLOR)

        /** What a tool that only offers pro is drawn at, against the free one beside it. */
        private const val PRO_ALPHA = 0.45f

        /** `#rrggbb`, the one spelling `odr.editing.format` takes. */
        private fun hex(@ColorInt color: Int) = String.format("#%06x", color and 0xffffff)

        /** Point sizes a document commonly uses. */
        private val FONT_SIZES = listOf(8, 9, 10, 11, 12, 14, 16, 18, 20, 24, 28, 32, 36, 48)

        /** In the values `odr.editing.format` takes for `align`. */
        private val ALIGNMENTS =
            listOf(
                Alignment("left", R.drawable.ic_format_align_left, R.string.tool_align_left),
                Alignment("center", R.drawable.ic_format_align_center, R.string.tool_align_center),
                Alignment("right", R.drawable.ic_format_align_right, R.string.tool_align_right),
                Alignment(
                    "justify",
                    R.drawable.ic_format_align_justify,
                    R.string.tool_align_justify,
                ),
            )

        private val STRUCTURE_EDITS =
            listOf(
                StructureEdit(
                    "insertRows",
                    "above",
                    R.drawable.ic_add_row_above,
                    R.string.tool_insert_rows_above,
                ),
                StructureEdit(
                    "insertRows",
                    "below",
                    R.drawable.ic_add_row_below,
                    R.string.tool_insert_rows_below,
                ),
                StructureEdit(
                    "deleteRows",
                    null,
                    R.drawable.ic_delete_rows,
                    R.string.tool_delete_rows,
                ),
                StructureEdit(
                    "insertColumns",
                    "left",
                    R.drawable.ic_add_column_left,
                    R.string.tool_insert_columns_left,
                ),
                StructureEdit(
                    "insertColumns",
                    "right",
                    R.drawable.ic_add_column_right,
                    R.string.tool_insert_columns_right,
                ),
                StructureEdit(
                    "deleteColumns",
                    null,
                    R.drawable.ic_delete_columns,
                    R.string.tool_delete_columns,
                ),
            )

        private val SLIDE_EDITS =
            listOf(
                SlideTool(SlideEdit.ADD, R.drawable.ic_add_slide, R.string.tool_add_slide),
                SlideTool(SlideEdit.DELETE, R.drawable.ic_delete_slide, R.string.tool_delete_slide),
                SlideTool(
                    SlideEdit.EARLIER,
                    R.drawable.ic_slide_earlier,
                    R.string.tool_move_slide_earlier,
                ),
                SlideTool(
                    SlideEdit.LATER,
                    R.drawable.ic_slide_later,
                    R.string.tool_move_slide_later,
                ),
                SlideTool(
                    SlideEdit.TEXT_BOX,
                    R.drawable.ic_add_text_box,
                    R.string.tool_add_text_box,
                ),
            )

        private val MARK_COLORS =
            listOf(
                NamedColor(0xffffe633.toInt(), R.string.color_yellow),
                NamedColor(0xffe53935.toInt(), R.string.color_red),
                NamedColor(0xff1e88e5.toInt(), R.string.color_blue),
                NamedColor(0xff43a047.toInt(), R.string.color_green),
            )

        /** The marks a pdf takes, in the annotator's names. */
        private val MARKS =
            listOf(
                Mark("highlight", R.drawable.ic_highlight, R.string.tool_mark_highlight),
                Mark("underline", R.drawable.ic_format_underlined, R.string.tool_mark_underline),
                Mark(
                    "strikeOut",
                    R.drawable.ic_format_strikethrough,
                    R.string.tool_mark_strike_out,
                ),
                Mark("squiggly", R.drawable.ic_format_squiggly, R.string.tool_mark_squiggly),
                Mark("ink", R.drawable.ic_draw, R.string.tool_mark_draw),
            )

        /** The colour each tool starts with. */
        private val STARTING_COLORS =
            mapOf(
                TEXT_COLOR to 0xff191c1e.toInt(),
                FILL_COLOR to 0xfffff59d.toInt(),
                "highlight" to 0xffffe633.toInt(),
                "underline" to 0xffe53935.toInt(),
                "strikeOut" to 0xffe53935.toInt(),
                "squiggly" to 0xffe53935.toInt(),
                "ink" to 0xff1e88e5.toInt(),
            )
    }
}
