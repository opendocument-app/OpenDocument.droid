package app.opendocument.droid.ui.widget

import android.content.Context
import android.graphics.Color
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.View.MeasureSpec
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.widget.PopupMenu
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import app.opendocument.droid.R
import app.opendocument.droid.ui.widget.EditingToolSpecs.ALIGNMENTS
import app.opendocument.droid.ui.widget.EditingToolSpecs.ALIGN_TOOL
import app.opendocument.droid.ui.widget.EditingToolSpecs.ARMED_IN
import app.opendocument.droid.ui.widget.EditingToolSpecs.BASIC_TOGGLES
import app.opendocument.droid.ui.widget.EditingToolSpecs.DRAW_MARK
import app.opendocument.droid.ui.widget.EditingToolSpecs.FILL_COLOR
import app.opendocument.droid.ui.widget.EditingToolSpecs.FOLD_ORDER
import app.opendocument.droid.ui.widget.EditingToolSpecs.FONT_SIZES
import app.opendocument.droid.ui.widget.EditingToolSpecs.FONT_TOOL
import app.opendocument.droid.ui.widget.EditingToolSpecs.FREE_TOOLS
import app.opendocument.droid.ui.widget.EditingToolSpecs.Group
import app.opendocument.droid.ui.widget.EditingToolSpecs.HIGHLIGHT_COLOR
import app.opendocument.droid.ui.widget.EditingToolSpecs.HIGHLIGHT_MARK
import app.opendocument.droid.ui.widget.EditingToolSpecs.INDENTS
import app.opendocument.droid.ui.widget.EditingToolSpecs.INSERTS
import app.opendocument.droid.ui.widget.EditingToolSpecs.INSERT_TOOL
import app.opendocument.droid.ui.widget.EditingToolSpecs.Kind
import app.opendocument.droid.ui.widget.EditingToolSpecs.LINE_MARKS
import app.opendocument.droid.ui.widget.EditingToolSpecs.LISTS
import app.opendocument.droid.ui.widget.EditingToolSpecs.LIST_TOOL
import app.opendocument.droid.ui.widget.EditingToolSpecs.LOCKED_GESTURES
import app.opendocument.droid.ui.widget.EditingToolSpecs.LOCKED_IN_DRAWING
import app.opendocument.droid.ui.widget.EditingToolSpecs.ListTool
import app.opendocument.droid.ui.widget.EditingToolSpecs.MARK_COLORS
import app.opendocument.droid.ui.widget.EditingToolSpecs.MORE_TOGGLES
import app.opendocument.droid.ui.widget.EditingToolSpecs.Mark
import app.opendocument.droid.ui.widget.EditingToolSpecs.SIGNATURE_TOOL
import app.opendocument.droid.ui.widget.EditingToolSpecs.SIZE_TOOL
import app.opendocument.droid.ui.widget.EditingToolSpecs.SLIDE_EDITS
import app.opendocument.droid.ui.widget.EditingToolSpecs.SLIDE_TOOL
import app.opendocument.droid.ui.widget.EditingToolSpecs.STARTING_COLORS
import app.opendocument.droid.ui.widget.EditingToolSpecs.STRUCTURE_EDITS
import app.opendocument.droid.ui.widget.EditingToolSpecs.STRUCTURE_TOOL
import app.opendocument.droid.ui.widget.EditingToolSpecs.TEXT_COLOR
import app.opendocument.droid.ui.widget.EditingToolSpecs.TEXT_FORMATS
import app.opendocument.droid.ui.widget.EditingToolSpecs.Toggle
import app.opendocument.droid.ui.widget.EditingToolSpecs.hex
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

    var listener: Listener? = null

    private val scroll: HorizontalScrollView
    private val row: EditingToolRow
    private val popups = EditingPopups(this)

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

    /** The selection's style as the page last reported it, kept for a strip laid out again. */
    private var style = SelectionStyle()
    private var armedTool: String? = null

    init {
        LayoutInflater.from(context).inflate(R.layout.view_editing_tools, this, true)

        orientation = HORIZONTAL
        scroll = findViewById(R.id.editing_tools_scroll)
        row = EditingToolRow(findViewById(R.id.editing_tools_row))
        history = findViewById(R.id.editing_tools_history)
        undoTool = historyTool(R.id.editing_tools_undo, R.drawable.ic_undo, R.string.action_undo)
        redoTool = historyTool(R.id.editing_tools_redo, R.drawable.ic_redo, R.string.action_redo)
        undoTool.setOnClickListener { listener?.onUndo() }
        redoTool.setOnClickListener { listener?.onRedo() }
        setUndoState(canUndo = false, canRedo = false)

        visibility = View.GONE
    }

    override fun onDetachedFromWindow() {
        popups.dismiss()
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
        popups.dismiss()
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
        style = SelectionStyle()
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
            style = SelectionStyle()
        }
        this.kind = kind
        this.locked = locked
        this.trialDays = trialDays
        row.setPro(isLocked = locked, isTrial = trialDays != null)

        visibility = View.VISIBLE
        build()
    }

    /** Shows which of the toggles the selection has on, and the size it is set in. */
    fun setSelectionStyle(style: JSONObject) {
        this.style = SelectionStyle(style)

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
        popups.dismiss()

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
                if (row.measureWidth() <= rowWidth()) {
                    break
                }
                folded = folded + next
                fill { addAll(kind, groups, wide) }
            }
        }

        row.fit(rowWidth())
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
        row.clear()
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
                row.addDivider()
                addGroup(group, wide)
            }
        }
        if (kind == Kind.PRESENTATION) {
            row.addDivider()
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
        if (!row.isMarked) {
            return
        }

        val badge = row.inflate(R.layout.item_editing_tool_badge) as TextView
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
            row.add(
                if (sheet) R.drawable.ic_format_color_fill else R.drawable.ic_highlight,
                label,
                groundKey,
            )
        row.paintBar(ground, colorOf(groundKey))
        ground.setOnClickListener {
            ifOffered(groundKey) {
                format(
                    groundKey,
                    if (ground.isSelected) JSONObject.NULL else hex(colorOf(groundKey)),
                )
            }
        }
        addColorPress(ground, groundKey, label) {
            popups.showFormattingPalette(
                label,
                if (sheet) R.string.color_no_fill else R.string.color_none,
                ::requestDocumentColors,
            ) { color ->
                if (color == Color.TRANSPARENT) {
                    format(groundKey, JSONObject.NULL)

                    return@showFormattingPalette
                }

                setToolColor(groundKey, ground, color)

                format(groundKey, hex(color))
            }
        }
        groundTool = ground
    }

    /** The text colour of the selection as last reported, empty where it has several. */
    internal val selectionColor: String
        get() = style.color

    /**
     * A tap colours the selection in the bar's colour. Where that would show no change it opens the
     * colours: before one is picked, as the bar starts near black, and on text that has it.
     */
    private fun addTextColor() {
        val tool = row.add(R.drawable.ic_text_color, R.string.tool_text_color, TEXT_COLOR)
        row.paintBar(tool, colorOf(TEXT_COLOR))
        val openPalette = {
            popups.showFormattingPalette(R.string.tool_text_color, null, ::requestDocumentColors) {
                color ->
                setToolColor(TEXT_COLOR, tool, color)
                textColorPicked = true

                format(TEXT_COLOR, hex(color))
            }
        }
        tool.setOnClickListener {
            ifOffered(TEXT_COLOR) {
                val color = colorOf(TEXT_COLOR)
                if (!textColorPicked || selectionColor == hex(color)) {
                    openPalette()
                } else {
                    format(TEXT_COLOR, hex(color))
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

            val tool = row.add(toggle.icon, toggle.label, toggle.property)
            tool.setOnClickListener {
                ifOffered(toggle.property) { listener?.onToggleStyle(toggle.property) }
            }

            if (toggle.glyph != null) {
                row.showGlyph(tool, toggle.glyph)
            }

            this.toggles[toggle.property] = tool
        }
    }

    /** The family of the selection; a tap opens the families most phones and computers have. */
    private fun addFont() {
        val tool = row.inflate(R.layout.item_editing_tool_font)
        val name = tool.findViewById<TextView>(R.id.editing_tool_font_name)
        tool.contentDescription = context.getString(R.string.tool_font)
        TooltipCompat.setTooltipText(tool, tool.contentDescription)
        row.markIfPro(tool, FONT_TOOL)
        tool.setOnClickListener {
            ifOffered(FONT_TOOL) { popups.showFonts(tool, style.font) { format("font", it) } }
        }

        fontTool = name
        row.addView(tool)
    }

    /**
     * Bullets, numbers and the indents. A long press on a list opens how it is numbered or
     * bulleted, which a [wide] strip has tools for.
     */
    private fun addLists(wide: Boolean) {
        val own = mutableListOf<View>()

        if (formats("list")) {
            for (list in LISTS) {
                val tool = row.add(list.icon, list.label, LIST_TOOL)
                tool.setOnClickListener {
                    ifOffered(LIST_TOOL) { listener?.onToggleStyle(list.property) }
                }
                if (formats("listLabel") || (list.kind == "ordered" && canRestart())) {
                    row.onLongPress(tool, context.getString(R.string.tool_list_style)) {
                        ifOffered(LIST_TOOL) { showListStyles(tool, list) }
                    }
                }
                toggles[list.property] = tool
            }
        }
        if (takes("shiftIndent")) {
            for ((icon, label, out) in INDENTS) {
                row.add(icon, label, LIST_TOOL).setOnClickListener {
                    ifOffered(LIST_TOOL) { listener?.onShiftIndent(out) }
                }
            }
        }
        if (wide && formats("listLabel")) {
            val styles =
                row.add(R.drawable.ic_format_list_numbered, R.string.tool_list_style, LIST_TOOL)
            row.showGlyph(styles, GLYPH_LIST_STYLE)
            styles.setOnClickListener {
                ifOffered(LIST_TOOL) {
                    showListStyles(
                        styles,
                        LISTS.firstOrNull { it.kind == style.list } ?: LISTS.last(),
                    )
                }
            }
            own += styles
        }
        if (wide && canRestart()) {
            val restart =
                row.add(R.drawable.ic_list_restart, R.string.tool_restart_numbering, LIST_TOOL)
            restart.setOnClickListener { ifOffered(LIST_TOOL) { restartNumbering() } }
            restart.tag = RESTART_TAG
            own += restart
        }

        listTools = own
    }

    /** The lists of a slide always count through. */
    private fun canRestart() = formats("listStart") && kind == Kind.DOCUMENT

    /** A second press lets the item count on from the one before it. */
    private fun restartNumbering() {
        val restarts = style.restartsList
        format("listStart", if (restarts) JSONObject.NULL else 1)
    }

    /** The numbers or the bullets [list] can have. Outside of one, the pick makes it. */
    private fun showListStyles(anchor: View, list: ListTool) {
        val inList = style.list == list.kind
        val current = style.listLabel(list.labelKey)
        val menu = PopupMenu(context, anchor)
        val labels = if (formats("listLabel")) list.labels else emptyList()
        for ((index, label) in labels.withIndex()) {
            menu.menu.add(0, index, index, label.second).apply {
                isCheckable = true
                isChecked = inList && label.first == current
            }
        }
        val restarts = inList && style.canRestartList
        if (canRestart() && list.kind == "ordered" && (restarts || labels.isEmpty())) {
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
                listener?.onFormat(format)
            }

            true
        }
        popups.show(menu)
    }

    private fun addInserts() {
        for (insert in INSERTS) {
            if (!takes(insert.gesture)) {
                continue
            }
            row.add(insert.icon, insert.label, INSERT_TOOL).setOnClickListener {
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
            row.add(box.icon, box.label, SLIDE_TOOL).setOnClickListener {
                ifOffered(SLIDE_TOOL) { listener?.onEditSlide(box.edit) }
            }
        }
    }

    /** The pen, which stays on until pressed again, and the eraser. */
    private fun addDrawing() {
        if (!takes("setTool")) {
            return
        }

        val pen = row.add(R.drawable.ic_draw, R.string.tool_mark_draw, PEN_TOOL)
        row.paintBar(pen, colorOf(PEN_TOOL))
        pen.setOnClickListener {
            ifOffered(PEN_TOOL) { listener?.onDrawTool(PEN_TOOL, colorOf(PEN_TOOL), false) }
        }
        addColorPress(pen, PEN_TOOL, R.string.tool_mark_draw) {
            popups.showPalette(pen, MARK_COLORS) { picked ->
                setToolColor(PEN_TOOL, pen, picked)

                listener?.onDrawTool(PEN_TOOL, picked, true)
            }
        }
        markTools[PEN_TOOL] = pen

        val eraser = row.add(R.drawable.ic_eraser, R.string.tool_eraser, ERASER_TOOL)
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
        val tool = row.add(group.icon, group.label, null)
        if (group.glyph != null) {
            row.showGlyph(tool, group.glyph)
        }
        tool.findViewById<View>(R.id.editing_tool_group_mark).visibility = View.VISIBLE
        tool.setOnClickListener { swapTo(group) }

        groupTools[group] = tool
    }

    private fun addBack() {
        row.add(R.drawable.ic_chevron_left, R.string.tool_group_back, null).setOnClickListener {
            swapTo(null)
        }
    }

    private fun swapTo(group: Group?) {
        this.group = group
        build()
        row.focusFirst()
    }

    /** The size the text is in, under its icon; a tap opens every size. */
    private fun addSizeTool() {
        val size = row.add(R.drawable.ic_format_size, R.string.tool_font_size, SIZE_TOOL)
        size.setOnClickListener {
            ifOffered(SIZE_TOOL) { popups.showSizes(style.size) { format("size", "${it}pt") } }
        }
        sizeTool = size
    }

    /** Smaller, the size, which opens every size, and larger. */
    private fun addStepper() {
        val stepper = row.inflate(R.layout.item_editing_tool_stepper)

        stepper.findViewById<View>(R.id.editing_stepper_smaller).setOnClickListener {
            ifOffered(SIZE_TOOL) { step(-1) }
        }
        stepper.findViewById<View>(R.id.editing_stepper_size).setOnClickListener {
            ifOffered(SIZE_TOOL) { popups.showSizes(style.size) { format("size", "${it}pt") } }
        }
        stepper.findViewById<View>(R.id.editing_stepper_larger).setOnClickListener {
            ifOffered(SIZE_TOOL) { step(1) }
        }
        val parts = STEPPER_PARTS.map { stepper.findViewById<View>(it) }
        for (part in parts) {
            TooltipCompat.setTooltipText(part, part.contentDescription)
        }
        row.markIfPro(stepper, SIZE_TOOL, spoken = parts)

        this.stepper = stepper
        row.addView(stepper)
    }

    /** Sets the next of [FONT_SIZES] above or below the selection's size: [direction] 1 or -1. */
    private fun step(direction: Int) {
        val current = style.size?.toFloatOrNull() ?: return
        val next =
            if (direction > 0) FONT_SIZES.firstOrNull { it > current }
            else FONT_SIZES.lastOrNull { it < current }

        next?.let { format("size", "${it}pt") }
    }

    private fun addAlignments(sheet: Boolean) {
        for (alignment in ALIGNMENTS) {
            // a cell has no justify
            if (sheet && alignment.value == "justify") {
                continue
            }

            val tool = row.add(alignment.icon, alignment.label, ALIGN_TOOL)
            tool.setOnClickListener {
                ifOffered(ALIGN_TOOL) {
                    format("align", alignment.value)
                }
            }

            alignTools[alignment.value] = tool
        }
    }

    /** The rows and columns of a sheet, or of the table a text's caret is in. */
    private fun addStructureEdits() {
        for (edit in STRUCTURE_EDITS) {
            row.add(edit.icon, edit.label, STRUCTURE_TOOL).setOnClickListener {
                ifOffered(STRUCTURE_TOOL) { listener?.onEditStructure(edit.function, edit.where) }
            }
        }
        if (kind == Kind.DOCUMENT) {
            row.add(R.drawable.ic_table_delete, R.string.tool_delete_table, STRUCTURE_TOOL)
                .setOnClickListener {
                    ifOffered(STRUCTURE_TOOL) { listener?.onInsert(Insert.DELETE_TABLE) }
                }
        }
    }

    private fun addSlideEdits() {
        for (edit in SLIDE_EDITS) {
            row.add(edit.icon, edit.label, SLIDE_TOOL).setOnClickListener {
                ifOffered(SLIDE_TOOL) { listener?.onEditSlide(edit.edit) }
            }
        }
    }

    private fun addOverview(@StringRes label: Int) {
        row.add(R.drawable.ic_pages, label, null).setOnClickListener { listener?.onOverview() }
    }

    private fun addMark(mark: Mark) {
        val tool = row.add(mark.icon, mark.label, mark.tool)
        row.paintBar(tool, colorOf(mark.tool))
        tool.setOnClickListener {
            ifOffered(mark.tool) { listener?.onMarkTool(mark.tool, colorOf(mark.tool), false) }
        }
        addColorPress(tool, mark.tool, mark.label) {
            popups.showPalette(tool, MARK_COLORS) { picked ->
                setToolColor(mark.tool, tool, picked)

                listener?.onMarkTool(mark.tool, picked, true)
            }
        }

        markTools[mark.tool] = tool
    }

    /** Takes each mark it touches whole. */
    private fun addEraser() {
        val tool = row.add(R.drawable.ic_eraser, R.string.tool_eraser, ERASER_TOOL)
        tool.setOnClickListener {
            ifOffered(ERASER_TOOL) { listener?.onMarkTool(ERASER_TOOL, 0, false) }
        }

        markTools[ERASER_TOOL] = tool
    }

    /** After the eraser: a tap places the kept signature, a long press draws a new one. */
    private fun addSignature() {
        val tool = row.add(R.drawable.ic_signature, R.string.tool_mark_signature, SIGNATURE_TOOL)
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

    /** What the selection is in: toggles on, highlight, size and alignment. */
    private fun showStyle() {
        val list = style.list
        val position = style.position
        for ((property, view) in toggles) {
            view.isSelected =
                !locked &&
                    when (property) {
                        "superscript" -> position == "super"
                        "subscript" -> position == "sub"
                        "orderedList" -> list == "ordered"
                        "unorderedList" -> list == "unordered"
                        else -> style.isOn(property)
                    }
        }
        fontTool?.text = style.font ?: context.getString(R.string.tool_font)
        for (tool in listTools) {
            val restarts = tool.tag == RESTART_TAG
            val usable = locked || (if (restarts) style.canRestartList else list != null)
            tool.isEnabled = usable
            tool.alpha = if (locked) PRO_ALPHA else if (usable) 1f else DISABLED_ALPHA
            tool.isSelected = restarts && !locked && usable && style.restartsList
        }

        // isNull is also true of a key the page left out, where the runs disagree
        // the free tool works when locked, so it shows what it would take off
        groundTool?.isSelected = !row.isLocked(groundKey) && style.has(groundKey)

        // the caption is the size the text is in; the icon alone means the runs disagree
        val size = style.size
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

        val align = style.align
        for ((value, view) in alignTools) {
            view.isSelected = !locked && value == align
        }
    }

    private fun format(key: String, value: Any) {
        listener?.onFormat(JSONObject().put(key, value))
    }

    private fun requestDocumentColors(callback: (List<Int>) -> Unit) {
        listener?.requestDocumentColors(callback) ?: callback(emptyList())
    }

    private fun ifOffered(tool: String, action: () -> Unit) {
        if (row.isLocked(tool)) {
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
        row.onLongPress(
            tool,
            context.getString(R.string.tool_color_of, context.getString(label)),
        ) {
            ifOffered(name, open)
        }
    }

    /** What [name] applies, initially the colour in [STARTING_COLORS]. */
    @ColorInt private fun colorOf(name: String): Int = toolColors.getValue(name)

    private fun setToolColor(name: String, tool: View, @ColorInt color: Int) {
        toolColors[name] = color

        row.paintBar(tool, colorOf(name))
    }

    companion object {
        /** The width of a line the Draw tool makes, in pdf points. */
        const val INK_WIDTH = 2f

        /** The names `odr.editing.setTool` has; a pdf's eraser is called the same. */
        const val PEN_TOOL = "pen"
        const val ERASER_TOOL = "eraser"

        /** From here on the strip ends in undo and redo, and Save and Done are words. */
        const val WIDE_DP = 600

        /** Material's opacity for a disabled icon, 38%. */
        private const val DISABLED_ALPHA = 0.38f

        /** What a tool that only offers pro is drawn at, against the free one beside it. */
        private const val PRO_ALPHA = 0.45f

        private const val GLYPH_LIST_STYLE = "1.a"
        private const val RESTART_TAG = "restart"

        private val UNSPECIFIED = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)

        private val STEPPER_PARTS =
            listOf(
                R.id.editing_stepper_smaller,
                R.id.editing_stepper_size,
                R.id.editing_stepper_larger,
            )
    }
}
