package app.opendocument.droid.ui.activity

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.annotation.VisibleForTesting
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import app.opendocument.droid.R
import app.opendocument.droid.document.CoreLoader
import app.opendocument.droid.document.DocumentLoader
import app.opendocument.droid.document.DocumentRequest
import app.opendocument.droid.document.EditingKind
import app.opendocument.droid.document.FileCache
import app.opendocument.droid.document.LoadedDocument
import app.opendocument.droid.document.PageSize
import app.opendocument.droid.document.PrintingManager
import app.opendocument.droid.document.ReadingPosition
import app.opendocument.droid.library.Checkpoint
import app.opendocument.droid.library.Checkpoints
import app.opendocument.droid.library.OpenDocument
import app.opendocument.droid.library.OpenDocuments
import app.opendocument.droid.nonfree.AnalyticsManager
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.ui.document.Autosave
import app.opendocument.droid.ui.document.DocumentDisplay
import app.opendocument.droid.ui.document.DocumentEditing
import app.opendocument.droid.ui.document.DocumentHandover
import app.opendocument.droid.ui.document.DocumentInserts
import app.opendocument.droid.ui.document.DocumentMenu
import app.opendocument.droid.ui.document.DocumentOpening
import app.opendocument.droid.ui.document.DocumentParts
import app.opendocument.droid.ui.document.DocumentSaving
import app.opendocument.droid.ui.document.EditsKeeper
import app.opendocument.droid.ui.document.LoadOutcomes
import app.opendocument.droid.ui.document.LoadProgress
import app.opendocument.droid.ui.document.OverviewController
import app.opendocument.droid.ui.document.PasswordPrompt
import app.opendocument.droid.ui.document.SearchBar
import app.opendocument.droid.ui.widget.DocumentActions
import app.opendocument.droid.ui.widget.EditingTools
import app.opendocument.droid.ui.widget.PageView
import java.io.File
import org.json.JSONObject

/** Shows one document: its page, with the bars, tabs and tools around it. */
class DocumentFragment : Fragment() {

    private lateinit var analyticsManager: AnalyticsManager

    lateinit var crashManager: CrashManager
        private set

    private lateinit var pageContainer: ViewGroup

    var pageView: PageView? = null
        private set

    private lateinit var searchBar: SearchBar
    private lateinit var overview: OverviewController

    /** Back closes the search bar first, as its × does. */
    private val searchBack =
        object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                endSearch()
            }
        }

    private lateinit var actions: DocumentActions

    /** Whether the menu was built with a text size, which the page tells after it loads. */
    private var actionsOfferTextScale = false

    /** Side by side, the strip and the bar are those of the document last touched. */
    val hasTools: Boolean
        get() = (activity as? MainActivity)?.halves?.isFocused(this) == true

    /** To be saved as soon as its page has loaded. */
    private var savesWhenLoaded = false

    /**
     * The process ended with it on screen: nothing of it is loaded, see
     * [DocumentOpening.loadAgain].
     */
    var isStale = false
        private set

    private lateinit var parts: DocumentParts
    private lateinit var keeper: EditsKeeper
    private lateinit var saving: DocumentSaving
    private val inserts = DocumentInserts(this)
    private lateinit var editing: DocumentEditing

    private lateinit var documentLoader: DocumentLoader
    private lateinit var handover: DocumentHandover

    private lateinit var state: DocumentViewModel

    private val handler = Handler(Looper.getMainLooper())

    lateinit var progress: LoadProgress
        private set

    lateinit var opening: DocumentOpening
        private set

    lateinit var display: DocumentDisplay
        private set

    lateinit var outcomes: LoadOutcomes
        private set

    lateinit var passwordPrompt: PasswordPrompt
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // not in onViewCreated: when the activity is recreated it asks a restored fragment
        // for hasLastResult() from its own onCreate, which is before any view exists
        state = ViewModelProvider(this)[DocumentViewModel::class.java]
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? = inflater.inflate(R.layout.fragment_document, container, false)

    /** The page of the next document, in place of the one on screen. */
    fun renewPageView() {
        // the search was the old page's
        if (::searchBar.isInitialized) {
            searchBar.end()
        }

        pageView?.let {
            pageContainer.removeAllViews()
            it.destroy()
            pageView = null
        }

        try {
            layoutInflater.inflate(R.layout.page_view, pageContainer, true)
            val pageView: PageView = pageContainer.findViewById(R.id.page_view)
            this.pageView = pageView

            pageView.setDocumentFragment(this)
            pageView.editingListener = pageEditingListener
            pageView.slideShowEnded = { (activity as? MainActivity)?.leavePresenting() }
            pageView.textScaleListener = { onTextScaleKnown() }
            pageView.offersListener = { isFirst -> onOffersKnown(isFirst) }
            pageView.pageListener = { onPageShown(it) }
        } catch (t: Throwable) {
            crashManager.log(t)

            val errorString =
                "Please install \"Android System WebView\" and restart the app afterwards."

            startActivity(
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse(
                        "https://play.google.com/store/apps/details?id=com.google.android.webview"
                    ),
                )
            )

            Toast.makeText(context, errorString, Toast.LENGTH_LONG).show()
            requireActivity().finishAffinity()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        pageContainer = view.findViewById(R.id.page_container)

        val mainActivity = requireActivity() as MainActivity
        analyticsManager = mainActivity.analyticsManager
        crashManager = mainActivity.crashManager

        createParts(view, mainActivity)
        setUpBars(view, mainActivity)
        view.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) {
                view.post { if (this.view === view) layOutForWidth() }
            }
        }
        if (hasTools) {
            editing.takeTools()
        }

        crashManager.log("onViewCreated")

        if (savedInstanceState != null) {
            crashManager.log("onViewCreated has savedInstanceState")

            showAgain(savedInstanceState)
        }
    }

    /** What the fragment is made of, each made from those before it. */
    private fun createParts(view: View, mainActivity: MainActivity) {
        documentLoader = mainActivity.halves.loaderOf(this)
        keeper = EditsKeeper(this, state, analyticsManager, crashManager)
        // the activity's, so it sits above the banner - see main.xml
        editing = DocumentEditing(this, inserts, mainActivity.findViewById(R.id.editing_tools))
        saving = DocumentSaving(this, state, keeper, documentLoader, crashManager)
        handover = DocumentHandover(documentLoader, analyticsManager, crashManager)
        progress = LoadProgress(this, crashManager)
        opening = DocumentOpening(this, state, documentLoader, saving)
        display = DocumentDisplay(this, state)
        passwordPrompt = PasswordPrompt(this, state)
        parts =
            DocumentParts(
                this,
                state,
                editing,
                analyticsManager,
                view.findViewById(R.id.document_tabs_row),
                pageContainer,
                onChanged = { overview.onEdited() },
            )
        overview =
            OverviewController(
                this,
                view.findViewById(R.id.document_overview),
                view.findViewById(R.id.document_column),
                parts,
                { editing.canMoveSlides },
                editing::ifUnlocked,
            )
        outcomes =
            LoadOutcomes(
                this,
                state,
                keeper,
                parts,
                passwordPrompt,
                handover,
                analyticsManager,
                crashManager,
            )

        documentLoader.loadListener = outcomes
        documentLoader.saveListener = saving
    }

    private fun setUpBars(view: View, mainActivity: MainActivity) {
        actions = view.findViewById(R.id.document_actions)
        actions.listener = mainActivity
        actions.textScaleListener = { scale ->
            (requireActivity() as MainActivity).commands.setTextScale(scale)
        }
        parts.place(isWide)
        parts.onLaidOut { liftActions() }

        searchBar =
            SearchBar(view.findViewById(R.id.search_bar)) {
                searchBack.isEnabled = false
                mainActivity.onSearchEnded()
            }

        val dispatcher = mainActivity.onBackPressedDispatcher
        dispatcher.addCallback(viewLifecycleOwner, searchBack)
        dispatcher.addCallback(viewLifecycleOwner, overview.back)
    }

    /** The document as it was, in a new view: after a configuration change, or a new process. */
    private fun showAgain(savedInstanceState: Bundle) {
        renewPageView()

        val isNew = state.lastRequest == null && state.pending == null
        val hasPage = restoreState(savedInstanceState, isNew)
        // an action mode does not outlive its activity, so neither does the edit mode
        isStale = isNew && (state.lastRequest != null || state.openId != null)
        if (isStale) {
            state.lastRequest?.editable = false
            return
        }

        passwordPrompt.askAgain()

        val document = state.lastDocument ?: return
        crashManager.log("restoring lastDocument")

        state.lastRequest?.editable = false
        preparePage(document, isEditing = false)
        keeper.followOpenDocument(document)
        keeper.offerLostEdits()

        // a webview saves nothing until it has committed a page, and the night mode switch
        // recreating this activity can come sooner than that
        parts.openAgain(document, hasPage)
        showActions(document)

        if (state.rendersOriginal) {
            // what the server has holds the edits that were given up
            handler.post { opening.reload(document) }
        }
    }

    /** The page view is a new one, and knows nothing of what the old one was told. */
    private fun preparePage(document: LoadedDocument, isEditing: Boolean) {
        // before the page is put in, so it is drawn the way it is going to stay
        display.applyDarkening(document.file)

        pageView?.editor?.setEditing(document.editing, isEditing)
        pageView?.turnsPages = document.singlePage
        pageView?.showsWorkbook = document.wholeWorkbook
    }

    /** [document] is about to be shown at [position]. */
    fun onLoaded(document: LoadedDocument, position: ReadingPosition?) {
        // the mode it is meant to be in, which a save carries over to the written document
        preparePage(document, document.request.editable)
        showEditingTools(document, document.request.editable)

        analyticsManager.setCurrentScreen(
            requireActivity(),
            document.file.mimeType ?: UNKNOWN_FILE_TYPE,
        )

        // always, and not only when there is something to put back: a reload that failed on the
        // way here would otherwise leave its place waiting for the next document opened
        pageView?.restorePlace(position?.place)
    }

    /**
     * Restores saved state and reports whether WebView history was restored. Invalid bundles from
     * older app versions are ignored. For [isNew], the server of its pages is gone.
     */
    private fun restoreState(savedInstanceState: Bundle, isNew: Boolean): Boolean {
        try {
            if (state.lastRequest == null) {
                @Suppress("DEPRECATION") // the typed getParcelable overload needs API 33
                state.lastRequest = savedInstanceState.getParcelable(SAVED_KEY_LAST_REQUEST)

                @Suppress("DEPRECATION")
                state.lastFile = savedInstanceState.getParcelable(SAVED_KEY_LAST_FILE)

                @Suppress("DEPRECATION")
                state.lastDocument = savedInstanceState.getParcelable(SAVED_KEY_LAST_DOCUMENT)
                state.openId = savedInstanceState.getString(SAVED_KEY_OPEN_ID)
                // Parceling separately breaks the shared request identity.
                state.lastDocument?.let { state.lastRequest = it.request }
            }
            if (state.currentEditPayload == null) {
                state.currentEditPayload =
                    savedInstanceState.getString(SAVED_KEY_CURRENT_EDIT_PAYLOAD)
            }
            if (isNew) {
                return false
            }

            pageView?.restorePlace(savedInstanceState.getString(SAVED_KEY_PLACE))

            return pageView?.restoreState(savedInstanceState) != null
        } catch (e: Throwable) {
            crashManager.log(e)

            return false
        }
    }

    /** The buttons stand above tabs at the bottom. */
    private fun liftActions() {
        val lift = parts.heightBelow
        if (actions.paddingBottom != lift) {
            actions.post { actions.setPadding(0, 0, 0, lift) }
        }
    }

    /** Whether the document has the room of a tablet: it does not always have the whole window. */
    val isWide: Boolean
        get() {
            val width = view?.width ?: 0
            return if (width == 0) (activity as? MainActivity)?.isWide == true
            else width >= EditingTools.WIDE_DP * resources.displayMetrics.density
        }

    private fun layOutForWidth() {
        parts.place(isWide)
        liftActions()
        overview.layOut()
        // only a narrow window has the sheets in its menu
        state.lastDocument?.let { showActions(it) }
    }

    private fun onPageShown(page: Int) {
        parts.onPageShown(page)
        overview.onPageShown(page)
    }

    /** Closes an overview that covers the document. */
    fun closeFullOverview() {
        if (fillsWithOverview) {
            overview.close()
        }
    }

    val fillsWithOverview: Boolean
        get() = ::overview.isInitialized && overview.fillsDocument

    fun openOverview() {
        state.lastDocument?.let { overview.open(it) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)

        crashManager.log("onSaveInstanceState")

        outState.putParcelable(SAVED_KEY_LAST_REQUEST, state.lastRequest)
        outState.putParcelable(SAVED_KEY_LAST_FILE, state.lastFile)
        outState.putParcelable(SAVED_KEY_LAST_DOCUMENT, state.lastDocument)
        outState.putString(SAVED_KEY_CURRENT_EDIT_PAYLOAD, state.currentEditPayload)

        outState.putString(SAVED_KEY_OPEN_ID, state.openId)
        outState.putString(SAVED_KEY_PLACE, pageView?.place)

        pageView?.saveState(outState)
    }

    override fun onPause() {
        super.onPause()

        // the next screen is up before this one is gone, and offers the edits of this one
        if (requireActivity().isFinishing) {
            state.session?.let { Checkpoints.release(it) }
        }
    }

    override fun onStop() {
        super.onStop()

        // closing the document, or leaving the app with it open
        rememberPosition()
        if (::keeper.isInitialized) {
            state.wasEditing = state.lastRequest?.editable == true
            keeper.autosave.onLeave()
        }
    }

    override fun onStart() {
        super.onStart()

        outcomes.onStart()
    }

    /** The page on screen is about to be published over. */
    fun onLoadBegins() {
        isStale = false
        savesWhenLoaded = false

        editing.onLoad()
        keeper.autosave.reset()
        pageView?.expectNewPage()
    }

    /**
     * Another document takes the place of this one. [onLeft] hears whether it can: not while there
     * are edits that could not be kept.
     */
    fun leave(onLeft: (Boolean) -> Unit) {
        if (saving.isUnderWay) {
            progress.show()
            saving.afterwards { isOver -> if (isOver) leave(onLeft) else onLeft(false) }

            return
        }

        val wasEditing = editWhenFocused || isEditing()
        val open = openDocument
        if (state.lastDocument == null || state.pending != null || isStale || open == null) {
            // the reload after a save has a page in the edit mode still
            (activity as? MainActivity)?.endModeOf(this)
            state.openId = null
            state.session = null
            editWhenFocused = false
            progress.dismiss()
            open?.leaveUnloaded(wasEditing)
            onLeft(true)

            return
        }

        rememberPosition()
        val position = currentPosition()
        // a large document takes seconds
        if (hasUnsavedEdits()) {
            progress.show()
        }
        keeper.autosave.keepNow { checkpoint, error ->
            progress.dismiss()
            if (error == null) {
                // the checkpoint stays: it is what the document lives as from here on
                keeper.autosave.reset()
                state.session = null
                (activity as? MainActivity)?.endModeOf(this)
                state.editsDirty = false
                state.openId = null
                editWhenFocused = false
                unload()
                open.leave(position, checkpoint, wasEditing)
            }
            onLeft(error == null)
        }
    }

    /** The document is closed, and another one takes its place. */
    fun letGo() {
        rememberPosition()
        keeper.endSession()
        (activity as? MainActivity)?.endModeOf(this)
        state.editsDirty = false
        state.openId = null
        editWhenFocused = false
        progress.dismiss()
        unload()
    }

    fun saveWhenLoaded() {
        savesWhenLoaded = true
    }

    /** Whether the original is another file by now, or gone: a save asks for a place. */
    val isApartFromOriginal: Boolean
        get() = state.lastRequest?.let { it.originChanged || it.originMissing } == true

    /** The edit mode ended as the other half was touched, and comes back with the focus. */
    var editWhenFocused = false

    /** Which of the open documents this shows. */
    var openId: String?
        get() = if (::state.isInitialized) state.openId else null
        set(value) {
            state.openId = value
        }

    /** The entry this shows. Only while attached. */
    val openDocument: OpenDocument?
        get() = OpenDocuments.byId(requireContext(), state.openId)

    /** The strip and the undo buttons act on this document from here on. */
    fun takeTools() {
        if (::editing.isInitialized) {
            editing.takeTools()
        }
    }

    /** Turns the page's edit mode on or off, without a render - see `PageEditor.setEditing`. */
    fun setEditing(editing: Boolean) {
        // closeDocument() removes this fragment and only then finishes the edit mode
        if (!isAdded) {
            return
        }

        val document = state.lastDocument ?: return
        requireLastRequest().editable = editing

        if (editing) {
            this.editing.onStart()
            // edits from before the reader turned to another document
            setEditState(state.editsDirty, state.canUndo, state.canRedo)
        }

        pageView?.editor?.setEditing(document.editing, editing)

        showEditingTools(document, editing)
        overview.onEditingChanged()

        if (!editing) {
            // a keyboard left up over a document that no longer takes typing
            val imm = requireContext().getSystemService(InputMethodManager::class.java)
            imm?.hideSoftInputFromWindow(requireView().windowToken, 0)

            // with edits left on the page, whatever is done with them renders it again anyway
            if (this.editing.needsRender && !hasUnsavedEdits()) {
                display.renderAgain()
            }
        }
    }

    /**
     * The pro features were just bought. The editing scope is decided while translating, so the
     * document is rendered again: at once while it is read, and after the edit mode otherwise, so
     * that no edit is lost.
     */
    fun onUnlocked() {
        val document = state.lastDocument ?: return
        if (!isAdded) {
            return
        }

        if (isEditing() || hasUnsavedEdits()) {
            editing.onUnlocked(document)

            return
        }

        display.renderAgain()
    }

    /** Whether the edits of [checkpoint] are what is on screen, or an older state of them. */
    fun shows(checkpoint: Checkpoint): Boolean =
        ::state.isInitialized && state.lastDocument?.request?.checkpoint == checkpoint.id

    /** The old page is going away, but a theme change keeps the view model. */
    fun forgetDiscardedEdits() {
        state.currentEditPayload = null
        state.editsDirty = false
        state.asksAboutNewerEdits = false
        keeper.endSession()
        state.lastRequest?.let {
            state.rendersOriginal = it.checkpoint != null
            it.checkpoint = null
        }
        keeper.followUnsavedEdits()
    }

    private fun onOffersKnown(isFirst: Boolean) {
        val document = state.lastDocument ?: return
        if (isFirst) {
            parts.onPageReady(document)
        }
        if (isAdded && isEditing()) {
            showEditingTools(document, true)
        }
        // from here on the page can say what pages it has
        overview.onDocument(document)

        if (savesWhenLoaded) {
            savesWhenLoaded = false
            prepareSave { (activity as? MainActivity)?.saves?.save(this) }
        }
    }

    /** Whether the strip has undo and redo, so that the bar needs none. */
    val showsHistoryInStrip: Boolean
        get() = ::editing.isInitialized && editing.showsHistory

    fun undo() {
        pageView?.editor?.undo()
    }

    fun redo() {
        pageView?.editor?.redo()
    }

    /** What the page reports while a document is edited. */
    private val pageEditingListener =
        object : PageView.EditingListener {
            override fun onEditChanged(dirty: Boolean, canUndo: Boolean, canRedo: Boolean) {
                val wasDirty = state.editsDirty
                setEditState(dirty, canUndo, canRedo)

                val session = state.session ?: return
                if (dirty || (wasDirty && session.isRestored)) {
                    keeper.autosave.onEdited()
                } else if (wasDirty) {
                    // all of it undone: nothing is left to keep
                    keeper.endSession()
                    state.lastDocument?.let { keeper.startSession(it) }
                }
            }

            override fun onEditRefused(reason: String) {
                editing.showRefusal(reason)
            }

            override fun onSelectionChanged(style: JSONObject) {
                editing.setSelectionStyle(style)
            }

            override fun onMarkToolChanged(tool: String?) {
                editing.showArmedTool(tool)
            }

            override fun onTableCaret(inside: Boolean) {
                editing.setInTable(inside)
            }

            override fun onCellsStale(count: Int) {
                editing.onCellsStale(count)
            }
        }

    fun setEditState(dirty: Boolean, canUndo: Boolean, canRedo: Boolean) {
        if (!::state.isInitialized) {
            return
        }

        state.editsDirty = dirty
        state.canUndo = canUndo
        state.canRedo = canRedo

        if (hasTools) {
            (activity as? MainActivity)?.actionModes?.editing?.setUndoState(canUndo, canRedo)
        }
        if (::editing.isInitialized) {
            editing.setUndoState(canUndo, canRedo)
        }
        if (::parts.isInitialized) {
            parts.onEdited()
        }
        if (::overview.isInitialized) {
            overview.onEdited()
        }
        keeper.followUnsavedEdits()
    }

    private fun showEditingTools(document: LoadedDocument, isEditing: Boolean) {
        parts.layOut()
        if (hasTools) {
            editing.show(document, isEditing)
        }
    }

    fun addSlide(layouts: List<String>, index: Int? = null) = inserts.slide(layouts, index)

    fun setTextScale(scale: Float) {
        pageView?.setTextScale(scale)
        actions.setTextScale(scale)
    }

    /** The page answered whether it has a text size: the menu offers one where it does. */
    private fun onTextScaleKnown() {
        val document = state.lastDocument ?: return
        if (isAdded && actionsOfferTextScale != (pageView?.textScale != null)) {
            showActions(document)
        }
    }

    /** The page plays its slides over itself, on black - see [PageView.presenting]. */
    fun setPresenting(presenting: Boolean) {
        if (presenting) {
            overview.close()
        }
        pageView?.presenting = presenting
        pageContainer.setBackgroundColor(if (presenting) Color.BLACK else Color.TRANSPARENT)
    }

    /** Where the reader is in the document on screen, or null while it is not on screen. */
    fun currentPosition(): ReadingPosition? {
        val document = state.lastDocument ?: return null
        val pageView = pageView ?: return null
        val tab = maxOf(state.lastSelectedTab, 0)

        val part = if (document.wholeWorkbook) 0 else tab
        if (pageView.shownPart != document.partUris.getOrNull(part)?.toString()) {
            return null
        }

        return ReadingPosition(tab, pageView.place)
    }

    /** Hands where the reader is to the recent list, for the next time the document is opened. */
    fun rememberPosition() {
        val document = state.lastDocument ?: return

        if (!::documentLoader.isInitialized) {
            return
        }

        currentPosition()?.let { documentLoader.rememberPosition(document.request, it) }
    }

    /**
     * Edits can remain on the page after the editor closes. Both Save buttons must include them.
     */
    fun prepareSave(callback: () -> Unit) = saving.prepare(callback)

    fun writableOriginal(): Uri? = saving.writableOriginal()

    fun save(outFile: Uri?) = saving.save(outFile)

    fun unload() {
        // nothing left to save or to switch tabs on. the request and the file stay: they are what
        // the reopen offer raised over this works from
        state.lastDocument = null
        overview.close()

        actions.setActions(emptyList(), null)
        parts.clear()
    }

    /** Whenever a document loads or its display settings change. */
    fun showActions(document: LoadedDocument) {
        val support = (requireActivity() as MainActivity).support
        val menu = DocumentMenu(requireContext(), support, document, isWide, pageView?.textScale)
        actions.setActions(menu.buttons, menu.menu)
        actionsOfferTextScale = pageView?.textScale != null
    }

    fun onDarkeningChanged(document: LoadedDocument) {
        overview.onDarkeningChanged()

        // the switch shows the state, which has just changed
        showActions(document)
    }

    /** How many documents are open, on a button above the others from the second one on. */
    fun setOpenDocuments(count: Int) {
        if (::actions.isInitialized) {
            actions.setOpenDocuments(count)
        }
    }

    /** Takes the buttons away while the document has the screen to itself, or is searched. */
    fun setActionsVisible(visible: Boolean) {
        if (!::actions.isInitialized) {
            return
        }

        actions.dismissMenu()
        val searching = ::searchBar.isInitialized && searchBar.isOpen
        actions.visibility = if (visible && !searching) View.VISIBLE else View.GONE
    }

    /**
     * Search turns into the bar along the bottom, with the keyboard; Edit and the menu go until it
     * closes. False without a page to search.
     */
    fun startSearch(): Boolean {
        val pageView = this.pageView ?: return false

        searchBar.start(pageView)
        searchBack.isEnabled = true
        setActionsVisible(false)

        return true
    }

    fun endSearch() {
        searchBar.end()
    }

    fun openWith() = handover.openWith(requireActivity(), requireLastRequest(), state.lastFile)

    fun share() = handover.share(requireActivity(), requireLastRequest(), state.lastFile)

    fun requireLastRequest(): DocumentRequest =
        checkNotNull(state.lastRequest) { "nothing was loaded yet" }

    /** Our copy of the open document, which tells it from any other. */
    val cacheUri: Uri?
        get() = state.lastDocument?.file?.cacheUri

    /** The document on screen. */
    val lastDocument: LoadedDocument?
        get() = state.lastDocument

    @get:VisibleForTesting
    val lastRequest: DocumentRequest?
        get() = state.lastRequest

    fun hasLastResult(): Boolean {
        // the activity can hold a freshly constructed fragment that has not been created yet
        return ::state.isInitialized && state.lastRequest != null
    }

    /** Whether a document has rendered and is on screen. */
    fun isShowingDocument(): Boolean = ::state.isInitialized && state.lastDocument != null

    /** Whether the document is in edit mode. */
    fun isEditing(): Boolean = ::state.isInitialized && state.lastRequest?.editable == true

    /** Whether the page holds edits or marks no save has written. */
    fun hasUnsavedEdits(): Boolean =
        ::state.isInitialized &&
            (state.editsDirty || state.lastDocument?.request?.checkpoint != null)

    /** Like [hasUnsavedEdits], but hears of an open cell too, which the page does not tell of. */
    fun askForEdits(onAnswer: (Boolean) -> Unit) {
        val page = pageView
        val document = lastDocument
        if (hasUnsavedEdits() || !isEditing() || page?.isAlive != true || document == null) {
            onAnswer(hasUnsavedEdits())

            return
        }

        page.editor.requestEditsToKeep(document.editing, evenIfBusy = true) { edits ->
            if (isAdded && page === pageView) {
                onAnswer(hasUnsavedEdits() || (edits != null && !Autosave.isEmpty(edits)))
            }
        }
    }

    /** Our copy of the document, where it prints itself - see [PrintingManager.printsOriginal]. */
    fun printableOriginal(): File? {
        val document = (if (::state.isInitialized) state.lastDocument else null) ?: return null
        if (
            !PrintingManager.printsOriginal(
                document.file.mimeType,
                document.request.password != null,
                hasUnsavedEdits(),
            )
        ) {
            return null
        }
        return FileCache.getCacheFile(requireContext(), document.file.cacheUri)
    }

    val editingKind: EditingKind
        get() = state.lastDocument?.editing ?: EditingKind.NONE

    /** The paper the document is laid out for - see [CoreLoader.pageSize]. */
    val pageSize: PageSize?
        get() = if (::state.isInitialized) state.lastDocument?.pageSize else null

    /** The language the document states - see [CoreLoader.locale]. */
    val locale: String?
        get() = if (::state.isInitialized) state.lastDocument?.locale else null

    val lastFileType: String?
        get() = state.lastFile?.mimeType

    val lastFilename: String?
        get() = state.lastFile?.filename

    override fun onDestroyView() {
        super.onDestroyView()

        // a dialog, not a fragment: it would leak the window of an activity being recreated
        if (::actions.isInitialized) {
            actions.dismissMenu()
        }
        inserts.dismissDialogs()
        if (::passwordPrompt.isInitialized) {
            passwordPrompt.dismiss()
        }
        if (::overview.isInitialized) {
            overview.close()
        }

        // closing a document ends no edit mode here
        if (::editing.isInitialized) {
            editing.releaseTools()
        }

        if (::documentLoader.isInitialized) {
            documentLoader.loadListener = null
            documentLoader.saveListener = null
        }

        // no callback is coming, except on a configuration change - there the recreated
        // fragment inherits both the listener and the view model
        if (!requireActivity().isChangingConfigurations) {
            state.endLoadIdling()
            saving.end(isOver = false)
            progress.dismiss()
            keeper.leaveWithWindow()
            if (::documentLoader.isInitialized) {
                documentLoader.release()
            }
        }

        pageView?.let {
            it.editingListener = null
            it.offersListener = null
            it.pageListener = null
            it.textScaleListener = null
            it.slideShowEnded = null
            keeper.autosave.destroy(it)
        }
    }

    private companion object {
        const val SAVED_KEY_LAST_REQUEST = "LAST_REQUEST"
        const val SAVED_KEY_LAST_FILE = "LAST_FILE"
        const val SAVED_KEY_LAST_DOCUMENT = "LAST_DOCUMENT"
        const val SAVED_KEY_CURRENT_EDIT_PAYLOAD = "CURRENT_HTML_DIFF"
        const val SAVED_KEY_PLACE = "PLACE"
        const val SAVED_KEY_OPEN_ID = "OPEN_ID"

        /** What the analytics screen name is when nothing could name the bytes. */
        const val UNKNOWN_FILE_TYPE = "N/A"
    }
}
