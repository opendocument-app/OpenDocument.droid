package app.opendocument.droid.ui.widget

import android.content.Context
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
import androidx.appcompat.widget.TooltipCompat
import app.opendocument.droid.R
import app.opendocument.droid.ui.widget.EditingToolSpecs.ARMED_IN
import app.opendocument.droid.ui.widget.EditingToolSpecs.BASIC_TOGGLES
import app.opendocument.droid.ui.widget.EditingToolSpecs.DRAW_MARK
import app.opendocument.droid.ui.widget.EditingToolSpecs.FREE_TOOLS
import app.opendocument.droid.ui.widget.EditingToolSpecs.Group
import app.opendocument.droid.ui.widget.EditingToolSpecs.HIGHLIGHT_MARK
import app.opendocument.droid.ui.widget.EditingToolSpecs.INSERTS
import app.opendocument.droid.ui.widget.EditingToolSpecs.INSERT_TOOL
import app.opendocument.droid.ui.widget.EditingToolSpecs.Kind
import app.opendocument.droid.ui.widget.EditingToolSpecs.LINE_MARKS
import app.opendocument.droid.ui.widget.EditingToolSpecs.LISTS
import app.opendocument.droid.ui.widget.EditingToolSpecs.SLIDE_EDITS
import app.opendocument.droid.ui.widget.EditingToolSpecs.SLIDE_TOOL
import app.opendocument.droid.ui.widget.EditingToolSpecs.STRUCTURE_EDITS
import app.opendocument.droid.ui.widget.EditingToolSpecs.STRUCTURE_TOOL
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
    private val actions: ToolActions

    /** Undo and redo, at the end of a wide strip. */
    private val history: View
    private val undoTool: View
    private val redoTool: View

    /** What there is to show, or null while the strip is hidden. */
    private var offered: OfferedTools? = null

    /** The group the strip is swapped for, or null for the strip itself. */
    private var group: Group? = null

    /** The groups that are a button now, for want of room. */
    private var folded = emptySet<Group>()

    /** Whether the caret of a text is in a table, whose tools show only then. */
    private var inTable = false

    /** The trial's days left, while pro's tools work but are still marked. */
    private var trialDays: Int? = null

    /** Whether the strip counts the trial's days. */
    val showsTrial: Boolean
        get() = trialDays != null

    // those in the row now, made anew with it
    private var textTools: TextTools? = null
    private var listTools: ListTools? = null
    private var markTools: MarkTools? = null
    private val groupTools = mutableMapOf<Group, View>()

    /** The selection's style as the page last reported it, kept for a strip laid out again. */
    private var style = SelectionStyle()
    private var armedTool: String? = null

    init {
        LayoutInflater.from(context).inflate(R.layout.view_editing_tools, this, true)

        orientation = HORIZONTAL
        scroll = findViewById(R.id.editing_tools_scroll)
        row = EditingToolRow(findViewById(R.id.editing_tools_row))
        actions = ToolActions(context, row) { listener }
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

        if (w != oldw && offered != null) {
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
            tool.alpha = if (usable) 1f else EditingToolRow.DISABLED_ALPHA
        }
    }

    /** Whether undo and redo are at the end of the strip. The bar has them otherwise. */
    val showsHistory: Boolean
        get() = visibility == View.VISIBLE && history.visibility == View.VISIBLE

    fun hide() {
        popups.dismiss()
        offered = null
        armedTool = null
        inTable = false
        visibility = View.GONE
        listener?.onHistoryMoved()
    }

    /** A page that has just loaded has no tool armed, and no caret yet. */
    fun onNewPage() {
        armedTool = null
        inTable = false
        offered = offered?.copy(isInTable = false)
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
        val last = offered
        val offered = OfferedTools(kind, offers, locked, drawing, inTable)
        // the page repeats its answer, which must not close an open palette
        if (visibility == View.VISIBLE && last == offered && this.trialDays == trialDays) {
            return
        }

        // the page can answer again while a group is open, a tool armed or the caret in a table
        if (last?.kind != kind) {
            group = null
            armedTool = null
            style = SelectionStyle()
        }
        this.offered = offered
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

        markTools?.showArmed(tool)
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
        offered = offered?.copy(isInTable = inTable)
        if (offered?.kind != Kind.DOCUMENT) {
            return
        }
        build()
    }

    /** Lays the strip out: groups fold in their order until the row fits. */
    private fun build() {
        val offered = offered ?: return
        popups.dismiss()

        val wide = width >= WIDE_DP * resources.displayMetrics.density
        history.visibility = if (wide) View.VISIBLE else View.GONE
        listener?.onHistoryMoved()

        // the caret may have left the table since, or another page takes less
        val open = group?.takeIf { it in offered.groups }
        group = open
        if (open != null) {
            fill(offered) {
                addBack()
                addGroup(offered, open, wide)
            }
        } else {
            folded = emptySet()
            fill(offered) { addAll(offered, wide) }
            for (next in offered.foldOrder) {
                if (row.measureWidth() <= rowWidth()) {
                    break
                }
                folded = folded + next
                fill(offered) { addAll(offered, wide) }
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

    /** Whether the page takes [gesture]. */
    fun takes(gesture: String): Boolean = offered?.takes(gesture) ?: true

    private fun fill(offered: OfferedTools, add: () -> Unit) {
        row.clear()
        groupTools.clear()
        textTools = TextTools(context, row, popups, actions, offered)
        listTools = ListTools(context, row, popups, actions, offered)
        markTools = MarkTools(context, row, popups, actions)

        add()
    }

    /** The tools used most, then each group: opened out, or its button where it is folded. */
    private fun addAll(offered: OfferedTools, wide: Boolean) {
        addBadge()

        if (offered.kind == Kind.PDF) {
            addPdfTools(offered, wide)

            return
        }

        textTools?.addColors()
        textTools?.addToggles(BASIC_TOGGLES)

        for (group in offered.groups) {
            if (group in folded) {
                addGroupButton(group)
            } else {
                row.addDivider()
                addGroup(offered, group, wide)
            }
        }
        if (offered.kind == Kind.PRESENTATION) {
            row.addDivider()
            addOverview(R.string.overview_slides)
        }
    }

    private fun addPdfTools(offered: OfferedTools, wide: Boolean) {
        markTools?.addMark(HIGHLIGHT_MARK)
        for (group in offered.groups) {
            if (group in folded) addGroupButton(group) else addGroup(offered, group, wide)
        }
        markTools?.addMark(DRAW_MARK)
        markTools?.addMarkEraser()
        markTools?.addSignature()
        addOverview(R.string.overview_pages)
    }

    private fun addGroup(offered: OfferedTools, group: Group, wide: Boolean) {
        when (group) {
            Group.TEXT -> textTools?.addGroup(wide)
            Group.LISTS -> listTools?.add(wide)
            Group.INSERT -> {
                addInserts(offered)
                addDrawing(offered)
            }
            Group.TABLE -> addStructureEdits(offered)
            Group.DRAW -> addDrawing(offered)
            Group.SLIDES -> addSlideEdits()
            Group.LINES -> LINE_MARKS.forEach { markTools?.addMark(it) }
        }
    }

    private fun addDrawing(offered: OfferedTools) {
        if (offered.takes("setTool")) {
            markTools?.addDrawing()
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

    /** The text colour of the selection as last reported, empty where it has several. */
    internal val selectionColor: String
        get() = style.color

    private fun addInserts(offered: OfferedTools) {
        for (insert in INSERTS) {
            if (!offered.takes(insert.gesture)) {
                continue
            }
            row.add(insert.icon, insert.label, INSERT_TOOL).setOnClickListener {
                actions.ifOffered(INSERT_TOOL) {
                    listener?.onInsert(insert.insert)
                    // what goes in is done with one press, and a table brings its own tools
                    if (group == Group.INSERT) swapTo(null)
                }
            }
        }
        if (offered.insertsTextBox) {
            val box = SLIDE_EDITS.first { it.edit == SlideEdit.TEXT_BOX }
            row.add(box.icon, box.label, SLIDE_TOOL).setOnClickListener {
                actions.ifOffered(SLIDE_TOOL) { listener?.onEditSlide(box.edit) }
            }
        }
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

    /** The rows and columns of a sheet, or of the table a text's caret is in. */
    private fun addStructureEdits(offered: OfferedTools) {
        for (edit in STRUCTURE_EDITS) {
            row.add(edit.icon, edit.label, STRUCTURE_TOOL).setOnClickListener {
                actions.ifOffered(STRUCTURE_TOOL) {
                    listener?.onEditStructure(edit.function, edit.where)
                }
            }
        }
        if (offered.kind == Kind.DOCUMENT) {
            row.add(R.drawable.ic_table_delete, R.string.tool_delete_table, STRUCTURE_TOOL)
                .setOnClickListener {
                    actions.ifOffered(STRUCTURE_TOOL) { listener?.onInsert(Insert.DELETE_TABLE) }
                }
        }
    }

    private fun addSlideEdits() {
        for (edit in SLIDE_EDITS) {
            row.add(edit.icon, edit.label, SLIDE_TOOL).setOnClickListener {
                actions.ifOffered(SLIDE_TOOL) { listener?.onEditSlide(edit.edit) }
            }
        }
    }

    private fun addOverview(@StringRes label: Int) {
        row.add(R.drawable.ic_pages, label, null).setOnClickListener { listener?.onOverview() }
    }

    private fun showStyle() {
        textTools?.show(style)
        listTools?.show(style)
    }

    companion object {
        /** The width of a line the Draw tool makes, in pdf points. */
        const val INK_WIDTH = 2f

        /** The names `odr.editing.setTool` has; a pdf's eraser is called the same. */
        const val PEN_TOOL = "pen"
        const val ERASER_TOOL = "eraser"

        /** From here on the strip ends in undo and redo, and Save and Done are words. */
        const val WIDE_DP = 600

        private val UNSPECIFIED = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
    }
}
