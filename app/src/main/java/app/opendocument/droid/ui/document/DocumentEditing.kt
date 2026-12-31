package app.opendocument.droid.ui.document

import androidx.core.content.edit
import app.opendocument.droid.R
import app.opendocument.droid.document.EditingKind
import app.opendocument.droid.document.LoadedDocument
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.ui.SnackbarHelper
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.MainActivity
import app.opendocument.droid.ui.support.ProFeature
import app.opendocument.droid.ui.widget.EditingTools
import org.json.JSONObject

/** The strip of [tools] and the edits of the document on screen: what a tool does, and refusals. */
class DocumentEditing(
    private val fragment: DocumentFragment,
    private val inserts: DocumentInserts,
    private val tools: EditingTools,
) {

    private val mainActivity: MainActivity
        get() = fragment.requireActivity() as MainActivity

    private val analyticsManager = mainActivity.analyticsManager

    /** Whether lite offered pro during this edit - see [showRefusal]. */
    private var proOfferedThisEdit = false

    /** How many formula cells the page last said were out of date. */
    private var staleCells = 0

    /** The pass came while the edit mode was on, and the page still has lite's editing scope. */
    var needsRender = false
        private set

    /** Whether the strip has undo and redo, so that the bar needs none. */
    val showsHistory: Boolean
        get() = tools.showsHistory

    val canMoveSlides: Boolean
        get() = tools.takes("moveSlide")

    private val listener =
        object : EditingTools.Listener {
            override fun requestDocumentColors(callback: (List<Int>) -> Unit) {
                fragment.pageView?.editor?.requestDocumentColors(callback) ?: callback(emptyList())
            }

            override fun onToggleStyle(property: String) {
                analyticsManager.report("edit_format_$property")

                fragment.pageView?.editor?.toggleStyle(property)
            }

            override fun onFormat(style: JSONObject) {
                analyticsManager.report("edit_format_" + style.keys().asSequence().joinToString())

                fragment.pageView?.editor?.formatStyle(style)
            }

            override fun onEditStructure(function: String, where: String?) {
                analyticsManager.report("edit_$function")

                fragment.pageView?.editor?.editStructure(function, where)
            }

            override fun onShiftIndent(out: Boolean) {
                analyticsManager.report(if (out) "edit_indent_less" else "edit_indent_more")

                fragment.pageView?.editor?.shiftIndent(out)
            }

            override fun onInsert(insert: EditingTools.Insert) {
                analyticsManager.report("edit_insert_" + insert.name.lowercase())

                when (insert) {
                    EditingTools.Insert.PICTURE -> inserts.picture()
                    EditingTools.Insert.TABLE -> inserts.table()
                    EditingTools.Insert.COMMENT -> inserts.comment()
                    EditingTools.Insert.DELETE_TABLE -> fragment.pageView?.editor?.removeTable()
                }
            }

            override fun onDrawTool(tool: String, color: Int, recolor: Boolean) {
                analyticsManager.report("edit_draw_$tool")

                fragment.pageView?.editor?.pressDrawTool(tool, color, recolor) { showArmedTool(it) }
            }

            override fun onHistoryMoved() {
                (fragment.activity as? MainActivity)?.actionModes?.editing?.layOut()
            }

            override fun onUndo() {
                analyticsManager.report("menu_edit_undo")

                fragment.undo()
            }

            override fun onRedo() {
                analyticsManager.report("menu_edit_redo")

                fragment.redo()
            }

            override fun onEditSlide(edit: EditingTools.SlideEdit) {
                analyticsManager.report("edit_slide_" + edit.name.lowercase())

                val pageView = fragment.pageView ?: return
                when (edit) {
                    EditingTools.SlideEdit.ADD -> pageView.pages.slideLayouts { inserts.slide(it) }
                    EditingTools.SlideEdit.DELETE ->
                        pageView.pages.removeSlide { removed ->
                            if (!removed) {
                                showRefusal("lastSlide")
                            }
                        }
                    EditingTools.SlideEdit.EARLIER -> pageView.pages.moveSlide(-1)
                    EditingTools.SlideEdit.LATER -> pageView.pages.moveSlide(1)
                    EditingTools.SlideEdit.TEXT_BOX -> pageView.pages.insertTextBox()
                }
            }

            override fun onOverview() {
                analyticsManager.report("edit_overview")

                fragment.openOverview()
            }

            override fun onMarkTool(tool: String, color: Int, recolor: Boolean) {
                analyticsManager.report("edit_mark_$tool")

                fragment.pageView?.editor?.pressMarkTool(
                    tool,
                    color,
                    EditingTools.INK_WIDTH,
                    recolor,
                ) {
                    showArmedTool(it)
                }
            }

            override fun onSignatureTool(drawNew: Boolean) {
                analyticsManager.report(
                    if (drawNew) "edit_mark_signature_new" else "edit_mark_stamp"
                )

                inserts.signature(drawNew)
            }

            override fun onLocked() = this@DocumentEditing.onLocked()
        }

    init {
        inserts.onToolArmed = ::showArmedTool
        inserts.onRefused = ::showRefusal
    }

    /** The strip acts on this document from here on. */
    fun takeTools() {
        tools.hide()
        tools.listener = listener
    }

    /** The strip outlives the view of the document, and may be another one's by now. */
    fun releaseTools() {
        if (tools.listener === listener) {
            tools.hide()
            tools.listener = null
        }
    }

    fun onStart() {
        proOfferedThisEdit = false
        staleCells = 0
    }

    /** Whatever comes next is rendered with the editing scope there is now. */
    fun onLoad() {
        needsRender = false
    }

    fun onNewPage() {
        if (fragment.hasTools) tools.onNewPage()
    }

    fun setSelectionStyle(style: JSONObject) {
        if (fragment.hasTools) tools.setSelectionStyle(style)
    }

    fun setInTable(inside: Boolean) {
        if (fragment.hasTools) tools.setInTable(inside)
    }

    fun setUndoState(canUndo: Boolean, canRedo: Boolean) {
        if (fragment.hasTools) tools.setUndoState(canUndo, canRedo)
    }

    /** The pass came with edits on the page, which is rendered again once the edit mode ends. */
    fun onUnlocked(document: LoadedDocument) {
        needsRender = true

        // the trial's strip already works, and only its chip and dots are stale
        if (fragment.isEditing() && tools.showsTrial) {
            show(document, true)
        }
    }

    fun onCellsStale(count: Int) {
        // said only as it grows
        val grew = count > staleCells
        staleCells = count
        if (!grew || !fragment.isAdded) {
            return
        }

        // in paragraph scope only a save computes them, and pro computes them as you type
        val said =
            if (Features.advancedEditing) R.plurals.edit_cells_stale
            else R.plurals.edit_cells_stale_lite
        SnackbarHelper.show(
            fragment.requireActivity(),
            fragment.resources.getQuantityString(said, count, count),
        )
    }

    /**
     * The strip under the bar: what the kind of document takes. A plain text file takes nothing, so
     * there is no strip over it at all - undo, redo and save are the bar's.
     */
    fun show(document: LoadedDocument, editing: Boolean) {
        if (!fragment.hasTools) {
            return
        }

        val trialDays = (fragment.activity as? MainActivity)?.support?.trialDaysLeft
        val offers = fragment.pageView?.offers

        when {
            !editing || !document.editing.isEditable -> tools.hide()
            document.editing == EditingKind.DOCUMENT ||
                document.editing == EditingKind.SHEET ||
                document.editing == EditingKind.PRESENTATION ->
                // the page says what it takes once it has loaded, see onOffersKnown
                if (offers == null) tools.hide()
                else
                    tools.showFormatting(
                        sheet = document.editing == EditingKind.SHEET,
                        locked = !Features.advancedEditing,
                        trialDays = trialDays,
                        presentation = document.editing == EditingKind.PRESENTATION,
                        drawing = document.isDrawing,
                        offers = offers,
                    )
            document.editing == EditingKind.ANNOTATION ->
                tools.showMarking(locked = !Features.advancedEditing, trialDays = trialDays)
            else -> tools.hide()
        }
    }

    /** The other half may have the strip by the time the page answers. */
    fun showArmedTool(tool: String?) {
        if (fragment.hasTools) {
            tools.setArmedTool(tool)
        }
    }

    fun ifUnlocked(edit: () -> Unit) {
        if (Features.advancedEditing) edit() else onLocked()
    }

    /** A tool of pro's was tapped without it, or the badge of the trial was. */
    fun onLocked() {
        // the trial's badge, which leads to the purchase sheet like the other counters
        if (mainActivity.support.trialDaysLeft != null) {
            mainActivity.support.offerPass(null)

            return
        }

        // bought during this edit: the tools unlock once the page is rendered again
        if (Features.advancedEditing) {
            showUnlockedEditing()

            return
        }

        mainActivity.support.offerPass(
            when (fragment.editingKind) {
                EditingKind.ANNOTATION -> ProFeature.PDF
                EditingKind.SHEET -> ProFeature.SHEET
                EditingKind.PRESENTATION -> ProFeature.SLIDES
                else -> ProFeature.FORMATTING
            }
        )
    }

    /** Says why the page refused an edit, in our words rather than the page's. */
    fun showRefusal(reason: String) {
        if (!fragment.isAdded) {
            return
        }

        if (reason == "outOfScope" && Features.advancedEditing) {
            showUnlockedEditing()

            return
        }

        if (reason == "outOfScope") {
            // once per edit, not once per refused keystroke
            if (!proOfferedThisEdit) {
                proOfferedThisEdit = true

                // a sheet takes nothing past the paragraph scope but a typed formula
                mainActivity.support.offerPass(
                    when (fragment.editingKind) {
                        EditingKind.SHEET -> ProFeature.SHEET
                        EditingKind.PRESENTATION -> ProFeature.SLIDES
                        else -> ProFeature.FORMATTING
                    }
                )
            }

            return
        }

        val message =
            when (reason) {
                "newLine" -> R.string.edit_refused_new_line
                "formula" -> R.string.edit_refused_formula
                "formulaInput" -> R.string.edit_refused_formula_input
                "formulaInvalid" -> R.string.edit_refused_formula_invalid
                "rich" -> R.string.edit_refused_rich
                "readOnly" -> R.string.edit_refused_read_only
                "range" -> R.string.edit_refused_range
                "array" -> R.string.edit_refused_array
                "sheetCut" -> R.string.edit_refused_sheet_cut
                "lastPage" -> R.string.edit_refused_last_page
                "lastSlide" -> R.string.edit_refused_last_slide
                else -> R.string.edit_refused_unsupported
            }

        SnackbarHelper.show(fragment.requireActivity(), message)
    }

    /**
     * The pass is held, but the page still has lite's editing scope: it came during this edit, or
     * while the page was translated.
     */
    private fun showUnlockedEditing() {
        needsRender = true

        SnackbarHelper.show(
            fragment.requireActivity(),
            R.string.pass_on_editing,
        )
    }
}
