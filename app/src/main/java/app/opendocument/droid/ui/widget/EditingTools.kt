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
import androidx.appcompat.widget.PopupMenu
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.children
import app.opendocument.droid.R
import org.json.JSONObject

/**
 * Formatting and annotation tools below the edit bar: the tools used most, then the rest in groups.
 * Groups that do not fit fold one at a time into a button, which swaps the strip for that group. A
 * wide strip ends in undo and redo. Only what [Offers] names is shown. Long-press opens colors;
 * page callbacks update selection. Locked editions offer only [FREE_TOOLS]. The free app marks the
 * rest with a dot, during the trial too.
 */
class EditingTools(context: Context, attributeSet: AttributeSet?) :
    LinearLayout(context, attributeSet) {

    interface Listener {

        /** Flip [property], in the names `odr.editing.toggle` takes, on the selection. */
        fun onToggleStyle(property: String)

        /** State [style] on the selection, in the keys `odr.editing.format` takes. */
        fun onFormat(style: JSONObject)

        /** Call [function] of `odr.editing` on the selected rows or columns, with [where]. */
        fun onEditStructure(function: String, where: String?)

        /** Add, delete or move the slide being edited, or put a text box on it. */
        fun onEditSlide(edit: SlideEdit)

        /** Shows all pages or slides. */
        fun onOverview()

        /** Move the selected paragraphs in, or [out]; items of a list by a level. */
        fun onShiftIndent(out: Boolean)

        /** Put a picture, a table or a comment at the caret, or take the caret's table away. */
        fun onInsert(insert: Insert)

        /** The pen or the eraser of a document was pressed, or the pen given a new [color]. */
        fun onDrawTool(tool: String, @ColorInt color: Int, recolor: Boolean)

        /** Undo and redo came to the end of the strip, or left it: see [showsHistory]. */
        fun onHistoryMoved()

        fun onUndo()

        fun onRedo()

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

    enum class Insert {
        PICTURE,
        TABLE,
        COMMENT,
        DELETE_TABLE,
    }

    /** What the page takes: `gestures` and `formats` of its `odr.getCapabilities()`. */
    data class Offers(val gestures: Set<String>, val formats: Set<String>)

    private enum class Kind {
        DOCUMENT,
        SHEET,
        PRESENTATION,
        PDF,
    }

    /** The groups, named by [label] and drawn as [glyph] where they have one. */
    private enum class Group(
        @param:StringRes val label: Int,
        @param:DrawableRes val icon: Int,
        val glyph: String? = null,
    ) {
        TEXT(R.string.tool_group_text, R.drawable.ic_format_size, "Aa"),
        LISTS(R.string.tool_group_lists, R.drawable.ic_format_list_bulleted),
        INSERT(R.string.tool_group_insert, R.drawable.ic_add),
        TABLE(R.string.tool_group_table, R.drawable.ic_table_edit),
        DRAW(R.string.tool_mark_draw, R.drawable.ic_draw),
        SLIDES(R.string.tool_group_slides, R.drawable.ic_slides),
        LINES(R.string.tool_group_lines, R.drawable.ic_format_underlined),
    }

    var listener: Listener? = null

    private val colorPicker = EditingColorPicker(context)

    private val scroll: HorizontalScrollView
    private val row: LinearLayout

    /** Undo and redo, at the end of a wide strip. */
    private val history: View
    private val undoTool: View
    private val redoTool: View

    /** What the strip is showing tools for, or null while it is hidden. */
    private var kind: Kind? = null

    /** The group the strip is swapped for, or null for the strip itself. */
    private var group: Group? = null

    /** The groups that are a button now, for want of room. */
    private var folded = emptySet<Group>()

    /** What the page takes, or null where nobody asked it: everything then. */
    private var offers: Offers? = null

    /** Whether the page is a drawing's, which takes less than a text does. */
    private var drawing = false

    /** Whether the caret of a text is in a table, whose tools show only then. */
    private var inTable = false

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
    private val groupTools = mutableMapOf<Group, View>()

    /** What each tool applies, which is what its bar shows. Kept as the document is edited. */
    private val toolColors = STARTING_COLORS.toMutableMap()
    private var textColorPicked = false

    /** The highlighter of a document, or the fill of a sheet, named by [groundKey]. */
    private var groundTool: View? = null
    private var groundKey = HIGHLIGHT_COLOR
    private var sizeTool: View? = null
    private var fontTool: TextView? = null
    private var listTools = emptyList<View>()
    private var stepper: View? = null
    private var popup: PopupWindow? = null
    private var menu: PopupMenu? = null

    /** The selection's style as the page last reported it, kept for a strip laid out again. */
    private var style = JSONObject()
    private var armedTool: String? = null

    init {
        LayoutInflater.from(context).inflate(R.layout.view_editing_tools, this, true)

        orientation = HORIZONTAL
        scroll = findViewById(R.id.editing_tools_scroll)
        row = findViewById(R.id.editing_tools_row)
        history = findViewById(R.id.editing_tools_history)
        undoTool = historyTool(R.id.editing_tools_undo, R.drawable.ic_undo, R.string.action_undo)
        redoTool = historyTool(R.id.editing_tools_redo, R.drawable.ic_redo, R.string.action_redo)
        undoTool.setOnClickListener { listener?.onUndo() }
        redoTool.setOnClickListener { listener?.onRedo() }
        setUndoState(canUndo = false, canRedo = false)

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

    private fun historyTool(id: Int, @DrawableRes icon: Int, @StringRes label: Int): View {
        val tool: View = findViewById(id)
        tool.findViewById<ImageView>(R.id.editing_tool_icon).setImageResource(icon)
        tool.contentDescription = context.getString(label)
        TooltipCompat.setTooltipText(tool, tool.contentDescription)

        return tool
    }

    /** What undo and redo at the end of a wide strip can do. */
    fun setUndoState(canUndo: Boolean, canRedo: Boolean) {
        for ((tool, usable) in listOf(undoTool to canUndo, redoTool to canRedo)) {
            tool.isEnabled = usable
            tool.alpha = if (usable) 1f else DISABLED_ALPHA
        }
    }

    /** Whether undo and redo are at the end of the strip. The bar has them otherwise. */
    val showsHistory: Boolean
        get() = visibility == View.VISIBLE && history.visibility == View.VISIBLE

    fun hide() {
        dismissPopups()
        kind = null
        armedTool = null
        inTable = false
        visibility = View.GONE
        listener?.onHistoryMoved()
    }

    /** A page that has just loaded has no tool armed, and no caret yet. */
    fun onNewPage() {
        armedTool = null
        inTable = false
        style = JSONObject()
        build()
    }

    /**
     * The formatting tools. A [sheet] takes a fill where a document takes a highlight, no
     * `justify`, and the table's tools. [locked] adds pro's badge, and makes every tool but the
     * free one offer pro. [trialDays] marks them the same way, and the badge counts the days. A
     * [presentation] adds the slide tools, and a [drawing] takes no table and no comment. What
     * [offers] leaves out is not shown; null is all.
     */
    fun showFormatting(
        sheet: Boolean,
        locked: Boolean,
        trialDays: Int?,
        presentation: Boolean = false,
        drawing: Boolean = false,
        offers: Offers? = null,
    ) {
        val kind =
            when {
                sheet -> Kind.SHEET
                presentation -> Kind.PRESENTATION
                else -> Kind.DOCUMENT
            }
        show(kind, locked, trialDays, offers, drawing)
    }

    /** The marking tools of a pdf, each with a colour of its own, the eraser and the signature. */
    fun showMarking(locked: Boolean, trialDays: Int?) {
        show(Kind.PDF, locked, trialDays, null, drawing = false)
    }

    private fun show(
        kind: Kind,
        locked: Boolean,
        trialDays: Int?,
        offers: Offers?,
        drawing: Boolean,
    ) {
        // the page repeats its answer, which must not close an open palette
        val same = this.kind == kind && this.locked == locked && this.trialDays == trialDays
        if (
            visibility == View.VISIBLE && same && this.offers == offers && this.drawing == drawing
        ) {
            return
        }
        this.offers = offers
        this.drawing = drawing

        // the page can answer again while a group is open, a tool armed or the caret in a table
        if (this.kind != kind) {
            group = null
            armedTool = null
            style = JSONObject()
        }
        this.kind = kind
        this.locked = locked
        this.trialDays = trialDays

        visibility = View.VISIBLE
        build()
    }

    /** Shows which of the toggles the selection has on, and the size it is set in. */
    fun setSelectionStyle(style: JSONObject) {
        this.style = style

        showStyle()
    }

    /** Shows which marking or drawing tool is armed, or none. A folded group shows it too. */
    fun setArmedTool(tool: String?) {
        armedTool = tool

        for ((name, view) in markTools) {
            view.isSelected = name == tool
        }
        for ((group, view) in groupTools) {
            view.isSelected = tool != null && tool in ARMED_IN[group].orEmpty()
        }
    }

    /** The caret of a text went into a table, or out of it. */
    fun setInTable(inTable: Boolean) {
        if (this.inTable == inTable) {
            return
        }

        // kept also while the strip waits for what the page offers
        this.inTable = inTable
        if (kind != Kind.DOCUMENT) {
            return
        }
        if (group == Group.TABLE) {
            group = null
        }
        build()
    }

    /** Lays the strip out for [kind]: groups fold in their order until the row fits. */
    private fun build() {
        val kind = kind ?: return
        dismissPopups()

        val wide = width >= WIDE_DP * resources.displayMetrics.density
        history.visibility = if (wide) View.VISIBLE else View.GONE
        listener?.onHistoryMoved()

        val open = group
        if (open != null) {
            fill {
                addBack()
                addGroup(open, wide)
            }
        } else {
            val groups = groupsOf(kind)
            val order = FOLD_ORDER.filter { it in groups }

            folded = emptySet()
            fill { addAll(kind, groups, wide) }
            for (next in order) {
                row.measure(UNSPECIFIED, UNSPECIFIED)
                if (row.measuredWidth <= rowWidth()) {
                    break
                }
                folded = folded + next
                fill { addAll(kind, groups, wide) }
            }
        }

        fitTools()
        showStyle()
        setArmedTool(armedTool)
        scroll.scrollTo(0, 0)
    }

    /** The width the strip leaves the row. */
    private fun rowWidth(): Int {
        if (history.visibility == View.GONE) {
            return width
        }
        history.measure(UNSPECIFIED, UNSPECIFIED)

        return width - history.measuredWidth
    }

    /** A locked page names none of its structure edits; they are offered as pro all the same. */
    fun takes(gesture: String): Boolean {
        val offers = offers ?: return true

        return gesture in offers.gestures ||
            (locked &&
                TEXT_COLOR in offers.formats &&
                gesture in (if (drawing) LOCKED_IN_DRAWING else LOCKED_GESTURES[kind].orEmpty()))
    }

    private fun formats(key: String) = offers?.formats?.contains(key) ?: true

    /** The groups of [kind], in the order of the strip, with a tool the page takes in each. */
    private fun groupsOf(kind: Kind): List<Group> {
        val groups =
            when (kind) {
                Kind.DOCUMENT -> listOf(Group.TEXT, Group.LISTS, Group.TABLE, Group.INSERT)
                Kind.SHEET -> listOf(Group.TEXT, Group.TABLE, Group.DRAW)
                Kind.PRESENTATION -> listOf(Group.TEXT, Group.LISTS, Group.SLIDES, Group.INSERT)
                Kind.PDF -> listOf(Group.LINES)
            }

        return groups.filter { group ->
            when (group) {
                Group.TEXT -> TEXT_FORMATS.any(::formats)
                Group.LISTS -> formats("list") || takes("shiftIndent")
                Group.INSERT -> INSERTS.any { takes(it.gesture) } || takes("setTool")
                Group.TABLE ->
                    if (kind == Kind.SHEET) takes("insertRows")
                    else inTable && takes("insertTableRow")
                Group.DRAW -> takes("setTool")
                Group.SLIDES -> takes("insertSlide")
                Group.LINES -> true
            }
        }
    }

    private fun fill(add: () -> Unit) {
        row.removeAllViews()
        tools.clear()
        toggles.clear()
        alignTools.clear()
        markTools.clear()
        groupTools.clear()
        listTools = emptyList()
        groundTool = null
        sizeTool = null
        fontTool = null
        stepper = null

        add()
    }

    /** The tools used most, then each group: opened out, or its button where it is folded. */
    private fun addAll(kind: Kind, groups: List<Group>, wide: Boolean) {
        addBadge()

        if (kind == Kind.PDF) {
            addMark(HIGHLIGHT_MARK)
            for (group in groups) {
                if (group in folded) addGroupButton(group) else addGroup(group, wide)
            }
            addMark(DRAW_MARK)
            addEraser()
            addSignature()
            addOverview(R.string.overview_pages)

            return
        }

        val sheet = kind == Kind.SHEET
        if (formats(if (sheet) FILL_COLOR else HIGHLIGHT_COLOR)) {
            addGround(sheet)
        }
        if (formats(TEXT_COLOR)) {
            addTextColor()
        }
        addToggles(BASIC_TOGGLES)

        for (group in groups) {
            if (group in folded) {
                addGroupButton(group)
            } else {
                addDivider()
                addGroup(group, wide)
            }
        }
        if (kind == Kind.PRESENTATION) {
            addDivider()
            addOverview(R.string.overview_slides)
        }
    }

    private fun addGroup(group: Group, wide: Boolean) {
        when (group) {
            Group.TEXT -> {
                addToggles(MORE_TOGGLES)
                if (wide && formats("font")) {
                    addFont()
                }
                if (formats("size")) {
                    if (wide) addStepper() else addSizeTool()
                }
                if (formats("align")) {
                    addAlignments(kind == Kind.SHEET)
                }
                if (!wide && formats("font")) {
                    addFont()
                }
            }
            Group.LISTS -> addLists(wide)
            Group.INSERT -> {
                addInserts()
                addDrawing()
            }
            Group.TABLE -> addStructureEdits()
            Group.DRAW -> addDrawing()
            Group.SLIDES -> addSlideEdits()
            Group.LINES -> LINE_MARKS.forEach { addMark(it) }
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
            if (!formats(toggle.format)) {
                continue
            }

            val tool = addTool(toggle.icon, toggle.label, toggle.property)
            tool.setOnClickListener {
                ifOffered(toggle.property) { listener?.onToggleStyle(toggle.property) }
            }

            if (toggle.glyph != null) {
                showGlyph(tool, toggle.glyph)
            }

            this.toggles[toggle.property] = tool
        }
    }

    /** The family of the selection; a tap opens the families most phones and computers have. */
    private fun addFont() {
        val tool = LayoutInflater.from(context).inflate(R.layout.item_editing_tool_font, row, false)
        val name = tool.findViewById<TextView>(R.id.editing_tool_font_name)
        tool.contentDescription = context.getString(R.string.tool_font)
        TooltipCompat.setTooltipText(tool, tool.contentDescription)
        markIfPro(tool, FONT_TOOL)
        tool.setOnClickListener { ifOffered(FONT_TOOL) { showFonts(tool) } }

        fontTool = name
        row.addView(tool)
    }

    private fun showFonts(anchor: View) {
        val current = selectionFont()
        val fonts = (listOfNotNull(current) + FONTS).distinct().sorted()
        val menu = PopupMenu(context, anchor)
        for ((index, font) in fonts.withIndex()) {
            menu.menu.add(0, index, index, font).apply {
                isCheckable = true
                isChecked = font == current
            }
        }
        menu.setOnMenuItemClickListener { item ->
            listener?.onFormat(JSONObject().put("font", fonts[item.itemId]))

            true
        }
        show(menu)
    }

    /**
     * Bullets, numbers and the indents. A long press on a list opens how it is numbered or
     * bulleted, which a [wide] strip has tools for.
     */
    private fun addLists(wide: Boolean) {
        val own = mutableListOf<View>()

        if (formats("list")) {
            for (list in LISTS) {
                val tool = addTool(list.icon, list.label, LIST_TOOL)
                tool.setOnClickListener {
                    ifOffered(LIST_TOOL) { listener?.onToggleStyle(list.property) }
                }
                if (formats("listLabel") || (list.kind == "ordered" && canRestart())) {
                    addLongPress(tool, LIST_TOOL, R.string.tool_list_style) {
                        showListStyles(tool, list)
                    }
                }
                toggles[list.property] = tool
            }
        }
        if (takes("shiftIndent")) {
            for ((icon, label, out) in INDENTS) {
                addTool(icon, label, LIST_TOOL).setOnClickListener {
                    ifOffered(LIST_TOOL) { listener?.onShiftIndent(out) }
                }
            }
        }
        if (wide && formats("listLabel")) {
            val styles =
                addTool(R.drawable.ic_format_list_numbered, R.string.tool_list_style, LIST_TOOL)
            showGlyph(styles, GLYPH_LIST_STYLE)
            styles.setOnClickListener {
                ifOffered(LIST_TOOL) {
                    showListStyles(
                        styles,
                        LISTS.firstOrNull { it.kind == listKind() } ?: LISTS.last(),
                    )
                }
            }
            own += styles
        }
        if (wide && canRestart()) {
            val restart =
                addTool(R.drawable.ic_list_restart, R.string.tool_restart_numbering, LIST_TOOL)
            restart.setOnClickListener { ifOffered(LIST_TOOL) { restartNumbering() } }
            restart.tag = RESTART_TAG
            own += restart
        }

        listTools = own
    }

    /** The kind of list the selection is in, as `format` names it, or null. */
    private fun listKind(): String? =
        style.optString("list").takeIf { it.isNotEmpty() && !style.isNull("list") }

    /** The lists of a slide always count through. */
    private fun canRestart() = formats("listStart") && kind == Kind.DOCUMENT

    /** A second press lets the item count on from the one before it. */
    private fun restartNumbering() {
        val restarts = !style.isNull("listStart")
        listener?.onFormat(JSONObject().put("listStart", if (restarts) JSONObject.NULL else 1))
    }

    /** The numbers or the bullets [list] can have. Outside of one, the pick makes it. */
    private fun showListStyles(anchor: View, list: ListTool) {
        val inList = listKind() == list.kind
        val current = style.optJSONObject("listLabel")?.optString(list.labelKey)
        val menu = PopupMenu(context, anchor)
        val labels = if (formats("listLabel")) list.labels else emptyList()
        for ((index, label) in labels.withIndex()) {
            menu.menu.add(0, index, index, label.second).apply {
                isCheckable = true
                isChecked = inList && label.first == current
            }
        }
        val restarts = inList && style.has("listStart")
        if (canRestart() && list.kind == "ordered" && (restarts || labels.isEmpty())) {
            menu.menu.add(0, labels.size, labels.size, R.string.tool_restart_numbering).apply {
                isEnabled = restarts
                isCheckable = true
                isChecked = restarts && !style.isNull("listStart")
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
                listener?.onFormat(format)
            }

            true
        }
        show(menu)
    }

    private fun show(menu: PopupMenu) {
        this.menu = menu
        menu.setOnDismissListener { if (this.menu === menu) this.menu = null }
        menu.show()
    }

    private fun addInserts() {
        for (insert in INSERTS) {
            if (!takes(insert.gesture)) {
                continue
            }
            addTool(insert.icon, insert.label, INSERT_TOOL).setOnClickListener {
                ifOffered(INSERT_TOOL) {
                    listener?.onInsert(insert.insert)
                    // what goes in is done with one press, and a table brings its own tools
                    if (group == Group.INSERT) swapTo(null)
                }
            }
        }
        // a slide has it among the slide tools
        if (kind == Kind.DOCUMENT && offers != null && takes("insertTextBox")) {
            val box = SLIDE_EDITS.first { it.edit == SlideEdit.TEXT_BOX }
            addTool(box.icon, box.label, SLIDE_TOOL).setOnClickListener {
                ifOffered(SLIDE_TOOL) { listener?.onEditSlide(box.edit) }
            }
        }
    }

    /** The pen, which stays on until pressed again, and the eraser. */
    private fun addDrawing() {
        if (!takes("setTool")) {
            return
        }

        val pen = addTool(R.drawable.ic_draw, R.string.tool_mark_draw, PEN_TOOL)
        paintBar(pen, PEN_TOOL)
        pen.setOnClickListener {
            ifOffered(PEN_TOOL) { listener?.onDrawTool(PEN_TOOL, colorOf(PEN_TOOL), false) }
        }
        addColorPress(pen, PEN_TOOL, R.string.tool_mark_draw) {
            showPalette(pen, MARK_COLORS) { picked ->
                setToolColor(PEN_TOOL, pen, picked)

                listener?.onDrawTool(PEN_TOOL, picked, true)
            }
        }
        markTools[PEN_TOOL] = pen

        val eraser = addTool(R.drawable.ic_eraser, R.string.tool_eraser, ERASER_TOOL)
        eraser.setOnClickListener {
            ifOffered(ERASER_TOOL) { listener?.onDrawTool(ERASER_TOOL, 0, false) }
        }
        markTools[ERASER_TOOL] = eraser
    }

    /**
     * Swaps the strip for [group]. Opens even where its tools are locked, so that the free app sees
     * what pro holds.
     */
    private fun addGroupButton(group: Group) {
        val tool = addTool(group.icon, group.label, null)
        if (group.glyph != null) {
            showGlyph(tool, group.glyph)
        }
        tool.findViewById<View>(R.id.editing_tool_group_mark).visibility = View.VISIBLE
        tool.setOnClickListener { swapTo(group) }

        groupTools[group] = tool
    }

    /** Names [tool] in letters rather than by an icon. */
    private fun showGlyph(tool: View, glyph: String) {
        tool.findViewById<View>(R.id.editing_tool_icon).visibility = View.GONE
        tool.findViewById<TextView>(R.id.editing_tool_glyph).apply {
            text = glyph
            visibility = View.VISIBLE
        }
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

    /** The rows and columns of a sheet, or of the table a text's caret is in. */
    private fun addStructureEdits() {
        for (edit in STRUCTURE_EDITS) {
            addTool(edit.icon, edit.label, STRUCTURE_TOOL).setOnClickListener {
                ifOffered(STRUCTURE_TOOL) { listener?.onEditStructure(edit.function, edit.where) }
            }
        }
        if (kind == Kind.DOCUMENT) {
            addTool(R.drawable.ic_table_delete, R.string.tool_delete_table, STRUCTURE_TOOL)
                .setOnClickListener {
                    ifOffered(STRUCTURE_TOOL) { listener?.onInsert(Insert.DELETE_TABLE) }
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

    private fun addOverview(@StringRes label: Int) {
        addTool(R.drawable.ic_pages, label, null).setOnClickListener { listener?.onOverview() }
    }

    private fun addMark(mark: Mark) {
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

    /** Takes each mark it touches whole. */
    private fun addEraser() {
        val tool = addTool(R.drawable.ic_eraser, R.string.tool_eraser, ERASER_TOOL)
        tool.setOnClickListener {
            ifOffered(ERASER_TOOL) { listener?.onMarkTool(ERASER_TOOL, 0, false) }
        }

        markTools[ERASER_TOOL] = tool
    }

    /** After the eraser: a tap places the kept signature, a long press draws a new one. */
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
        val available = rowWidth() - row.paddingStart - row.paddingEnd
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
        val list = listKind()
        val position = style.optString("position")
        for ((property, view) in toggles) {
            view.isSelected =
                !locked &&
                    when (property) {
                        "superscript" -> position == "super"
                        "subscript" -> position == "sub"
                        "orderedList" -> list == "ordered"
                        "unorderedList" -> list == "unordered"
                        else -> style.optBoolean(property, false)
                    }
        }
        fontTool?.text = selectionFont() ?: context.getString(R.string.tool_font)
        for (tool in listTools) {
            val restarts = tool.tag == RESTART_TAG
            val usable = locked || (if (restarts) style.has("listStart") else list != null)
            tool.isEnabled = usable
            tool.alpha = if (locked) PRO_ALPHA else if (usable) 1f else DISABLED_ALPHA
            tool.isSelected = restarts && !locked && usable && !style.isNull("listStart")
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

    /** The family the selection is in, or null where the runs disagree. */
    private fun selectionFont(): String? =
        style.optString("font").takeIf { it.isNotEmpty() && !style.isNull("font") }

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
        addLongPress(
            tool,
            name,
            context.getString(R.string.tool_color_of, context.getString(label)),
            open,
        )
    }

    private fun addLongPress(tool: View, name: String, @StringRes does: Int, open: () -> Unit) =
        addLongPress(tool, name, context.getString(does), open)

    /** Opens [description] on a long press, and tells the screen reader so. */
    private fun addLongPress(tool: View, name: String, description: String, open: () -> Unit) {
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
        menu?.dismiss()
        menu = null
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
        /** The key of `format` a page takes it by. */
        val format: String = property,
        val glyph: String? = null,
    )

    /** A list as `toggle` and `format` name it, and the labels its items can have. */
    private class ListTool(
        val property: String,
        val kind: String,
        val labelKey: String,
        val labels: List<Pair<String, String>>,
        @param:DrawableRes val icon: Int,
        @param:StringRes val label: Int,
    )

    private class InsertTool(
        val insert: Insert,
        val gesture: String,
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

        private const val FONT_TOOL = "font"
        private const val LIST_TOOL = "list"
        private const val INSERT_TOOL = "insert"

        /** The names `odr.editing.setTool` has; a pdf's eraser is called the same. */
        const val PEN_TOOL = "pen"
        const val ERASER_TOOL = "eraser"

        /** The annotator's name for the tool that places a signature. */
        private const val SIGNATURE_TOOL = "stamp"

        private const val GLYPH_LIST_STYLE = "1.a"
        private const val RESTART_TAG = "restart"

        /** From here on the strip ends in undo and redo, and Save and Done are words. */
        const val WIDE_DP = 600

        private val LOCKED_GESTURES =
            mapOf(
                Kind.DOCUMENT to
                    setOf(
                        "insertImage",
                        "insertTable",
                        "insertComment",
                        "insertTableRow",
                        "setTool",
                    ),
                Kind.PRESENTATION to
                    setOf("insertSlide", "removeSlide", "moveSlide", "insertImage", "setTool"),
                Kind.SHEET to setOf("setTool"),
            )

        private val LOCKED_IN_DRAWING = setOf("insertImage", "insertTextBox", "setTool")

        /** Material's opacity for a disabled icon, 38%. */
        private const val DISABLED_ALPHA = 0.38f

        /** Which group folds first where the row does not fit. */
        private val FOLD_ORDER =
            listOf(
                Group.DRAW,
                Group.INSERT,
                Group.LISTS,
                Group.SLIDES,
                Group.TABLE,
                Group.TEXT,
                Group.LINES,
            )

        /** The tools a group's button shows as on while the group is folded. */
        private val ARMED_IN =
            mapOf(
                Group.INSERT to setOf(PEN_TOOL, ERASER_TOOL),
                Group.DRAW to setOf(PEN_TOOL, ERASER_TOOL),
                Group.LINES to setOf("underline", "strikeOut", "squiggly"),
            )

        private val TEXT_FORMATS = listOf("strikethrough", "position", "size", "align", "font")

        /** Families most computers have, or have a stand-in of the same widths for. */
        private val FONTS =
            listOf(
                "Arial",
                "Calibri",
                "Cambria",
                "Courier New",
                "Georgia",
                "Liberation Sans",
                "Liberation Serif",
                "Times New Roman",
                "Verdana",
            )

        private val LISTS =
            listOf(
                ListTool(
                    "unorderedList",
                    "unordered",
                    "bullet",
                    listOf("•", "◦", "▪", "–", "✓").map { it to it },
                    R.drawable.ic_format_list_bulleted,
                    R.string.tool_bulleted_list,
                ),
                ListTool(
                    "orderedList",
                    "ordered",
                    "format",
                    listOf(
                        "decimal" to "1, 2, 3",
                        "decimal_zero" to "01, 02, 03",
                        "letter_lower" to "a, b, c",
                        "letter_upper" to "A, B, C",
                        "roman_lower" to "i, ii, iii",
                        "roman_upper" to "I, II, III",
                    ),
                    R.drawable.ic_format_list_numbered,
                    R.string.tool_numbered_list,
                ),
            )

        private val INDENTS =
            listOf(
                Triple(R.drawable.ic_format_indent_decrease, R.string.tool_less_indent, true),
                Triple(R.drawable.ic_format_indent_increase, R.string.tool_more_indent, false),
            )

        private val INSERTS =
            listOf(
                InsertTool(
                    Insert.PICTURE,
                    "insertImage",
                    R.drawable.ic_image,
                    R.string.tool_insert_picture,
                ),
                InsertTool(
                    Insert.TABLE,
                    "insertTable",
                    R.drawable.ic_table_add,
                    R.string.tool_insert_table,
                ),
                InsertTool(
                    Insert.COMMENT,
                    "insertComment",
                    R.drawable.ic_comment,
                    R.string.tool_insert_comment,
                ),
            )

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

        private val MORE_TOGGLES =
            listOf(
                Toggle(
                    "strikethrough",
                    R.drawable.ic_format_strikethrough,
                    R.string.tool_strikethrough,
                ),
                Toggle(
                    "superscript",
                    R.drawable.ic_format_size,
                    R.string.tool_superscript,
                    format = "position",
                    glyph = "x²",
                ),
                Toggle(
                    "subscript",
                    R.drawable.ic_format_size,
                    R.string.tool_subscript,
                    format = "position",
                    glyph = "x₂",
                ),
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
                SlideTool(
                    SlideEdit.TEXT_BOX,
                    R.drawable.ic_add_text_box,
                    R.string.tool_add_text_box,
                ),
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
                SlideTool(SlideEdit.DELETE, R.drawable.ic_delete_slide, R.string.tool_delete_slide),
            )

        private val MARK_COLORS =
            listOf(
                NamedColor(0xffffe633.toInt(), R.string.color_yellow),
                NamedColor(0xffe53935.toInt(), R.string.color_red),
                NamedColor(0xff1e88e5.toInt(), R.string.color_blue),
                NamedColor(0xff43a047.toInt(), R.string.color_green),
            )

        // the marks a pdf takes, in the annotator's names
        private val HIGHLIGHT_MARK =
            Mark("highlight", R.drawable.ic_highlight, R.string.tool_mark_highlight)
        private val LINE_MARKS =
            listOf(
                Mark("underline", R.drawable.ic_format_underlined, R.string.tool_mark_underline),
                Mark(
                    "strikeOut",
                    R.drawable.ic_format_strikethrough,
                    R.string.tool_mark_strike_out,
                ),
                Mark("squiggly", R.drawable.ic_format_squiggly, R.string.tool_mark_squiggly),
            )
        private val DRAW_MARK = Mark("ink", R.drawable.ic_draw, R.string.tool_mark_draw)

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
                PEN_TOOL to 0xff1e88e5.toInt(),
            )
    }
}
