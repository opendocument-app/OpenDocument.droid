package app.opendocument.droid.ui

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup.MarginLayoutParams
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.OnBackPressedCallback
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import app.opendocument.core.DocumentType
import app.opendocument.core.Odr
import app.opendocument.droid.R
import app.opendocument.droid.background.DocumentDarkening
import app.opendocument.droid.background.EditingKind
import app.opendocument.droid.background.LoadedDocument
import app.opendocument.droid.background.NightModeSetting
import app.opendocument.droid.background.PagePictures
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.MainActivity
import app.opendocument.droid.ui.widget.PageOverview
import app.opendocument.droid.ui.widget.PageOverview.Tool
import app.opendocument.droid.ui.widget.PageOverview.ToolButton
import app.opendocument.droid.ui.widget.PageView

/**
 * Opens [view] over the document of [fragment], or beside it in a wide window, and keeps the two in
 * step. [column] is the document, which makes room.
 */
class OverviewController(
    private val fragment: DocumentFragment,
    private val view: PageOverview,
    private val column: View,
    private val sheets: Sheets,
    private val takesSlides: () -> Boolean,
    private val ifUnlocked: (() -> Unit) -> Unit,
) : PageOverview.Listener {

    /** The sheets of a workbook, which are the tabs. */
    interface Sheets {
        val names: List<String>
        val shown: Int

        /** Whether the page adds, moves and deletes sheets now. */
        val canChange: Boolean

        fun show(index: Int)

        fun insert(index: Int)
    }

    enum class Kind(@param:StringRes val label: Int) {
        PAGES(R.string.overview_pages),
        SLIDES(R.string.overview_slides),
        SHEETS(R.string.overview_sheets),
    }

    /** Back closes an overview that fills the screen first. */
    val back =
        object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = close()
        }

    private val handler = Handler(Looper.getMainLooper())
    private var kind: Kind? = null
    private var pictures: PagePictures? = null
    private var shown: LoadedDocument? = null
    private var chosenAt = 0L

    /** Counts the moves made here, which an older answer of the page does not have. */
    private var moves = 0

    /** [back] while editing, where the edit mode comes before every callback but an overlay's. */
    private var backOverEditing: Any? = null

    private val pageView: PageView?
        get() = fragment.pageView

    val isOpen: Boolean
        get() = kind != null

    /** Whether it covers the document. Back closes it then, also while editing. */
    val fillsDocument: Boolean
        get() = isOpen && !isWide

    init {
        view.listener = this
    }

    fun open(document: LoadedDocument) {
        val kind = kindOf(document) ?: return
        close()

        this.kind = kind
        shown = document
        view.open(kind.label)
        layOut()
        if (kind != Kind.SHEETS) {
            val pictures =
                PagePictures(view.context, document, isDark(document)) {
                    (fragment.activity as? MainActivity)?.crashManager?.log(it)
                }
            this.pictures = pictures
            pictures.onPicture = view::onPicture
            view.setStudio(
                pictures.webView,
                PagePictures.WEB_VIEW_WIDTH_DP,
                PagePictures.WEB_VIEW_HEIGHT_DP,
            )
        }
        updateTools()
        refresh()
    }

    fun close() {
        if (!isOpen) {
            return
        }

        kind = null
        shown = null
        listenForBack()
        handler.removeCallbacksAndMessages(null)
        view.isVisible = false
        view.setStudio(null, 0, 0)
        pictures?.close()
        pictures = null
        column.updateLayoutParams<MarginLayoutParams> { marginStart = 0 }
    }

    /** Another document is shown, or the same one from a new file after a save. */
    fun onDocument(document: LoadedDocument) {
        if (!isOpen) {
            return
        }

        when {
            document === shown -> onEditingChanged()
            kindOf(document) == kind -> open(document)
            else -> close()
        }
    }

    /** The switch for the darkening of the document was flipped. */
    fun onDarkeningChanged() {
        shown?.let { pictures?.dark = isDark(it) }
    }

    private fun isDark(document: LoadedDocument) =
        NightModeSetting.isNight(view.context) &&
            DocumentDarkening.isAllowed(view.context, document.file.mimeType)

    /** The page changed: soon rather than now, as typing changes it with every key. */
    fun onEdited() {
        if (!isOpen) {
            return
        }

        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ refresh() }, REFRESH_DELAY_MS)
    }

    fun onEditingChanged() {
        if (isOpen) {
            listenForBack()
            updateTools()
            refresh()
        }
    }

    /**
     * The document was scrolled. One that is behind the overview, or on its way to a chosen page,
     * does not say which page is meant: a short last page never gets to the top.
     */
    fun onPageShown(index: Int) {
        if (isOpen && isWide && SystemClock.uptimeMillis() > chosenAt + CHOICE_MS) {
            view.setCurrent(index)
        }
    }

    /** Beside the page where there is room for both, over it on a phone. */
    fun layOut() {
        if (!isOpen) {
            return
        }

        val wide = isWide
        val width = (PANEL_DP * view.resources.displayMetrics.density).toInt()
        view.updateLayoutParams<MarginLayoutParams> {
            this.width = if (wide) width else MarginLayoutParams.MATCH_PARENT
        }
        column.updateLayoutParams<MarginLayoutParams> { marginStart = if (wide) width else 0 }
        listenForBack()
        updateTools()
    }

    private val isWide: Boolean
        get() = fragment.isWide

    /** After the edit mode has asked for back itself: of the overlays the last one is asked. */
    private fun listenForBack() {
        back.isEnabled = fillsDocument
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return
        }

        val dispatcher = fragment.activity?.onBackInvokedDispatcher ?: return
        (backOverEditing as? OnBackInvokedCallback)?.let(
            dispatcher::unregisterOnBackInvokedCallback
        )
        backOverEditing = null
        if (fillsDocument && fragment.isEditing()) {
            val callback = OnBackInvokedCallback { close() }
            dispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_OVERLAY,
                callback,
            )
            backOverEditing = callback
        }
    }

    private fun updateTools() {
        val changes =
            fragment.isEditing() &&
                when (kind) {
                    Kind.PAGES -> fragment.editingKind == EditingKind.ANNOTATION
                    Kind.SLIDES -> takesSlides()
                    // over the document it opens only while reading: the tabs change the sheets
                    Kind.SHEETS -> isWide && sheets.canChange
                    null -> false
                }
        val locked = !Features.advancedEditing
        view.setTools(
            if (changes) TOOLS.getValue(checkNotNull(kind)) else emptyList(),
            marked = locked || (fragment.activity as? MainActivity)?.support?.trialDaysLeft != null,
            locked = locked,
        )
    }

    private fun refresh() {
        when (val kind = kind) {
            null -> return
            Kind.SHEETS ->
                view.setPages(
                    sheets.names.map { PageOverview.Page(it.hashCode(), name = it) },
                    sheets.shown,
                )
            else -> {
                val asked = moves
                pageView?.pages?.read { pages, current, operations ->
                    if (this.kind != kind || asked != moves) {
                        return@read
                    }
                    view.setPages(
                        pages.map {
                            PageOverview.Page(
                                it.id,
                                ratio = it.ratio,
                                turn = it.turn,
                                hasPicture = it.source != null,
                            )
                        },
                        current.takeIf { view.isEmpty },
                    )
                    pictures?.update(
                        pages.filter { it.source != null }.associate { it.id to it.source!! },
                        operations.takeIf { kind == Kind.SLIDES && !it.isNullOrEmpty() },
                    )
                }
            }
        }
    }

    override fun onPageChosen(index: Int, wasCurrent: Boolean) {
        chosenAt = SystemClock.uptimeMillis()
        if (kind == Kind.SHEETS) sheets.show(index) else pageView?.pages?.show(index)

        // while editing, a tap picks the page for the tools, and the next one goes to it
        if (!isWide && (!fragment.isEditing() || wasCurrent)) {
            close()
        }
    }

    override fun onPageTool(tool: Tool, index: Int) = ifUnlocked {
        chosenAt = SystemClock.uptimeMillis()
        val pageView = pageView ?: return@ifUnlocked
        if (tool == Tool.EARLIER || tool == Tool.LATER) {
            moves++
            view.move(index, if (tool == Tool.EARLIER) index - 1 else index + 1)
            // puts the page back where the edit is not taken
            onEdited()
        }
        when (kind) {
            Kind.PAGES ->
                when (tool) {
                    Tool.TURN -> pageView.pages.rotatePage(index)
                    Tool.ADD -> pageView.pages.insertBlankPage(index + 1)
                    Tool.EARLIER -> pageView.pages.movePage(index, index - 1)
                    Tool.LATER -> pageView.pages.movePage(index, index + 1)
                    Tool.DELETE -> pageView.pages.removePage(index)
                }
            Kind.SLIDES ->
                when (tool) {
                    Tool.TURN -> Unit
                    Tool.ADD -> pageView.pages.slideLayouts { fragment.addSlide(it, index + 1) }
                    Tool.EARLIER -> pageView.pages.moveSlide(index, index - 1)
                    Tool.LATER -> pageView.pages.moveSlide(index, index + 1)
                    Tool.DELETE -> pageView.pages.removeSlide(index)
                }
            Kind.SHEETS ->
                when (tool) {
                    Tool.TURN -> Unit
                    Tool.ADD -> sheets.insert(index)
                    Tool.EARLIER -> pageView.pages.moveSheet(index, index - 1)
                    Tool.LATER -> pageView.pages.moveSheet(index, index + 1)
                    Tool.DELETE -> pageView.pages.removeSheet(index)
                }
            null -> Unit
        }
    }

    override fun onPageMoved(from: Int, to: Int) {
        // puts the page back where the edit is not taken
        moves++
        onEdited()
        if (from == to) {
            return
        }

        ifUnlocked {
            when (kind) {
                Kind.PAGES -> pageView?.pages?.movePage(from, to)
                Kind.SLIDES -> pageView?.pages?.moveSlide(from, to)
                Kind.SHEETS -> pageView?.pages?.moveSheet(from, to)
                null -> Unit
            }
        }
    }

    override fun onPicturesWanted(ids: List<Int>) {
        pictures?.want(ids)
    }

    override fun pictureOf(id: Int) = pictures?.pictureOf(id)

    override fun onOverviewClosed() = close()

    companion object {
        private const val PANEL_DP = 296
        private const val REFRESH_DELAY_MS = 250L
        private const val CHOICE_MS = 1500L

        private fun moves(@StringRes earlier: Int, @StringRes later: Int) =
            listOf(
                ToolButton(Tool.EARLIER, R.drawable.ic_keyboard_arrow_up, earlier),
                ToolButton(Tool.LATER, R.drawable.ic_keyboard_arrow_down, later),
            )

        private val TOOLS =
            mapOf(
                Kind.PAGES to
                    listOf(
                        ToolButton(Tool.TURN, R.drawable.ic_page_turn, R.string.page_turn),
                        ToolButton(Tool.ADD, R.drawable.ic_page_add, R.string.page_blank),
                    ) +
                        moves(R.string.page_move_up, R.string.page_move_down) +
                        ToolButton(Tool.DELETE, R.drawable.ic_page_delete, R.string.page_delete),
                Kind.SLIDES to
                    listOf(ToolButton(Tool.ADD, R.drawable.ic_add_slide, R.string.tool_add_slide)) +
                        moves(
                            R.string.tool_move_slide_earlier,
                            R.string.tool_move_slide_later,
                        ) +
                        ToolButton(
                            Tool.DELETE,
                            R.drawable.ic_delete_slide,
                            R.string.tool_delete_slide,
                        ),
                Kind.SHEETS to
                    listOf(ToolButton(Tool.ADD, R.drawable.ic_add, R.string.sheet_new)) +
                        moves(R.string.sheet_move_left, R.string.sheet_move_right) +
                        ToolButton(Tool.DELETE, R.drawable.ic_page_delete, R.string.sheet_delete),
            )

        /** What the overview of [document] shows, or null where it has none. */
        fun kindOf(document: LoadedDocument): Kind? {
            val mimeType = document.file.mimeType ?: return null
            if (mimeType == "application/pdf") {
                return Kind.PAGES
            }
            if (document.partTitles.size > 1 || document.wholeWorkbook) {
                return Kind.SHEETS
            }

            val fileType = Odr.fileTypeByMimetype(mimeType) ?: return null

            return Kind.SLIDES.takeIf {
                Odr.documentTypeByFileType(fileType) == DocumentType.PRESENTATION
            }
        }
    }
}
