package app.opendocument.droid.ui.activity

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.AlertDialog
import androidx.core.content.edit
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import app.opendocument.droid.R
import app.opendocument.droid.document.CoreLoader
import app.opendocument.droid.document.DocumentLoader
import app.opendocument.droid.document.DocumentRequest
import app.opendocument.droid.document.EditingKind
import app.opendocument.droid.document.FileCache
import app.opendocument.droid.document.IdentifiedFile
import app.opendocument.droid.document.LoadedDocument
import app.opendocument.droid.document.PageSize
import app.opendocument.droid.document.PrintingManager
import app.opendocument.droid.document.ReadingPosition
import app.opendocument.droid.library.Checkpoint
import app.opendocument.droid.library.CheckpointStore
import app.opendocument.droid.library.Checkpoints
import app.opendocument.droid.library.OpenDocument
import app.opendocument.droid.library.OpenDocuments
import app.opendocument.droid.library.Origin
import app.opendocument.droid.nonfree.AnalyticsConstants
import app.opendocument.droid.nonfree.AnalyticsManager
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.settings.DocumentDarkening
import app.opendocument.droid.settings.PageByPageSetting
import app.opendocument.droid.settings.PaginationSetting
import app.opendocument.droid.settings.ReviewInvitation
import app.opendocument.droid.settings.TextSizeSetting
import app.opendocument.droid.ui.SnackbarHelper
import app.opendocument.droid.ui.document.Autosave
import app.opendocument.droid.ui.document.DocumentEditing
import app.opendocument.droid.ui.document.DocumentHandover
import app.opendocument.droid.ui.document.DocumentInserts
import app.opendocument.droid.ui.document.DocumentMenu
import app.opendocument.droid.ui.document.DocumentSaving
import app.opendocument.droid.ui.document.EditsKeeper
import app.opendocument.droid.ui.document.FailureDialogs
import app.opendocument.droid.ui.document.OverviewController
import app.opendocument.droid.ui.document.SearchBar
import app.opendocument.droid.ui.document.SheetCutNotice
import app.opendocument.droid.ui.document.takeThumbnail
import app.opendocument.droid.ui.widget.DocumentActions
import app.opendocument.droid.ui.widget.EditingTools
import app.opendocument.droid.ui.widget.PageView
import app.opendocument.droid.ui.widget.PartTabs
import app.opendocument.droid.ui.widget.ProgressDialogFragment
import java.io.File
import java.io.FileNotFoundException
import org.json.JSONObject

class DocumentFragment : Fragment(), DocumentLoader.Listener {

    private lateinit var analyticsManager: AnalyticsManager

    lateinit var crashManager: CrashManager
        private set

    private var progressDialog: ProgressDialogFragment? = null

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

    /** Side by side, the strip and the bar are those of the document last touched. */
    val hasTools: Boolean
        get() = (activity as? MainActivity)?.halves?.isFocused(this) == true

    /** Whether the menu was built with a text size, which the page tells after it loads. */
    private var offersTextScale = false

    private var passwordDialog: Dialog? = null

    /** To be saved as soon as its page has loaded. */
    private var savesWhenLoaded = false

    /** The process ended with it on screen: nothing of it is loaded, see [loadAgain]. */
    var isStale = false
        private set

    /** A loader callback that arrived while the activity was stopped, replayed by [onStart]. */
    private var replayOnStart: (() -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())

    private lateinit var tabs: PartTabs
    private lateinit var keeper: EditsKeeper
    private lateinit var saving: DocumentSaving
    private val inserts = DocumentInserts(this)
    private lateinit var editing: DocumentEditing

    private lateinit var documentLoader: DocumentLoader
    private lateinit var handover: DocumentHandover
    private lateinit var sheetCutNotice: SheetCutNotice

    private lateinit var state: DocumentViewModel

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

    private fun initializePageView() {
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
            // crashManager is not set yet: onViewCreated has not run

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
        tabs = PartTabs(view.findViewById(R.id.document_tabs_row), pageContainer, tabsListener)

        val mainActivity = requireActivity() as MainActivity
        analyticsManager = mainActivity.analyticsManager
        crashManager = mainActivity.crashManager
        keeper = EditsKeeper(this, state, analyticsManager, crashManager)

        actions = view.findViewById(R.id.document_actions)
        actions.listener = mainActivity
        actions.textScaleListener = { scale -> setTextScale(scale) }
        tabs.place(below = isWide)
        tabs.onLaidOut { liftActions() }

        searchBar =
            SearchBar(view.findViewById(R.id.search_bar)) {
                searchBack.isEnabled = false
                mainActivity.onSearchEnded()
            }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, searchBack)

        overview =
            OverviewController(
                this,
                view.findViewById(R.id.document_overview),
                view.findViewById(R.id.document_column),
                overviewSheets,
                { editing.canMoveSlides },
                ::ifUnlocked,
            )
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, overview.back)
        view.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) {
                view.post { if (this.view === view) layOutForWidth() }
            }
        }

        // the activity's, so it sits above the banner - see main.xml
        editing = DocumentEditing(this, inserts, mainActivity.findViewById(R.id.editing_tools))
        if (hasTools) {
            editing.takeTools()
        }

        documentLoader = mainActivity.halves.loaderOf(this)
        documentLoader.listener = this
        saving = DocumentSaving(this, state, keeper, documentLoader, crashManager)
        handover = DocumentHandover(documentLoader, analyticsManager, crashManager)
        sheetCutNotice = SheetCutNotice(mainActivity)

        crashManager.log("onViewCreated")

        if (savedInstanceState == null) {
            return
        }

        crashManager.log("onViewCreated has savedInstanceState")

        initializePageView()

        val isNew = state.lastRequest == null && state.pending == null
        val pageRestored = restore(savedInstanceState, isNew)
        isStale = isNew && (state.lastRequest != null || state.openId != null)
        if (isStale) {
            // an action mode does not outlive its activity, so neither does the edit mode
            state.lastRequest?.editable = false
            return
        }

        askForPasswordAgain()

        state.lastDocument?.let { lastDocument ->
            crashManager.log("restoring lastDocument")

            // the page view is a new one, and knows nothing of what the old one was told
            applyDarkening(lastDocument.file)

            // an action mode does not outlive its activity, so neither does the edit mode
            state.lastRequest?.editable = false
            pageView?.editor?.setEditing(lastDocument.editing, false)
            pageView?.turnsPages = lastDocument.singlePage
            pageView?.showsWorkbook = lastDocument.wholeWorkbook
            keeper.followOpenDocument(lastDocument)
            keeper.offerLostEdits()

            // the tabs live in the view, which the view model does not hold
            if (lastDocument.partTitles.size > 1 || lastDocument.wholeWorkbook) {
                tabs.show(lastDocument.partTitles)
                tabs.select(maxOf(state.lastSelectedTab, 0))
            }
            prepareActions(lastDocument)

            if (state.rendersOriginal) {
                // what the server has holds the edits that were given up
                handler.post { reload(lastDocument) }
            }

            // a webview saves nothing until it has committed a page, and the night mode switch
            // recreating this activity can come sooner than that. the tabs load a part themselves
            if (!pageRestored && lastDocument.partUris.size == 1) {
                val sheet = state.lastSelectedTab.takeIf { lastDocument.wholeWorkbook && it >= 0 }
                loadData(ReadingPosition.urlAt(lastDocument.partUris[0].toString(), sheet))
            }
        }
    }

    /**
     * Restores saved state and reports whether WebView history was restored. Invalid bundles from
     * older app versions are ignored. For [isNew], the server of its pages is gone.
     */
    private fun restore(savedInstanceState: Bundle, isNew: Boolean): Boolean {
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
        val lift = tabs.heightBelow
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
        tabs.place(below = isWide)
        liftActions()
        overview.layOut()
        // only a narrow window has the sheets in its menu
        state.lastDocument?.let { prepareActions(it) }
    }

    /** The page shows another sheet by itself: a hit of the search, an undo, a new sheet. */
    private fun onPageShown(page: Int) {
        // until the page has loaded the tabs lead, see onOffersKnown
        if (state.lastDocument?.wholeWorkbook == true && pageView?.offers != null) {
            showTabOf(page)
        }
        overview.onPageShown(page)
    }

    private fun showTabOf(page: Int) {
        if (isEditing()) {
            followSheets()
        } else {
            showTabs(tabs.names, page)
        }
    }

    /** The tabs as the page has the sheets now: an edit can add, take, move or restore one. */
    private fun followSheets() {
        val document = state.lastDocument
        pageView?.pages?.readSheets { names, page ->
            if (isAdded && document === state.lastDocument) {
                showTabs(names, page)
            }
        }
    }

    private fun showTabs(names: List<String>, selected: Int) {
        state.lastSelectedTab = selected
        tabs.follow(names, selected)
        overview.onEdited()
    }

    private val tabsListener: PartTabs.Listener =
        object : PartTabs.Listener {
            override val canChangeSheets: Boolean
                get() =
                    isEditing() &&
                        state.lastDocument?.wholeWorkbook == true &&
                        pageView?.offers?.gestures?.contains("insertSheet") == true

            override fun onSelected(index: Int, name: String) = showPart(index, name)

            override fun onAddSheet(): Unit = ifUnlocked {
                overviewSheets.insert(maxOf(state.lastSelectedTab, 0))
            }

            override fun onMoveSheet(from: Int, to: Int): Unit = ifUnlocked {
                analyticsManager.report("edit_sheet")
                pageView?.pages?.moveSheet(from, to)
            }

            override fun onDeleteSheet(index: Int): Unit = ifUnlocked {
                analyticsManager.report("edit_sheet")
                pageView?.pages?.removeSheet(index)
            }
        }

    private fun showPart(index: Int, name: String) {
        val document = requireLastDocument()

        if (document.wholeWorkbook) {
            if (state.lastSelectedTab != index) {
                state.lastSelectedTab = index
                pageView?.pages?.show(index)
                // an edit can have moved the sheet, its name is the same
                sheetCutNotice.report(document, document.partTitles.indexOf(name))
            }

            return
        }

        // an edited document must not switch away from the page being edited
        if (document.request.editable && state.lastSelectedTab >= 0) {
            tabs.selectLater { state.lastSelectedTab }

            return
        }

        // in every mode, so the indicator is back on the page the user was looking at after the
        // view is recreated
        state.lastSelectedTab = index
        loadData(document.partUris[index].toString())
        sheetCutNotice.report(document, index)
    }

    private val overviewSheets: OverviewController.Sheets =
        object : OverviewController.Sheets {
            override val names: List<String>
                get() = tabs.names

            override val shown: Int
                get() = tabs.selected

            override val canChange: Boolean
                get() = tabsListener.canChangeSheets

            override fun show(index: Int) = tabs.select(index)

            override fun insert(index: Int) {
                analyticsManager.report("edit_sheet")
                pageView?.pages?.insertSheet(index)
            }
        }

    private fun ifUnlocked(edit: () -> Unit) {
        if (Features.advancedEditing) edit() else editing.onLocked()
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

        val replay = replayOnStart ?: return
        replayOnStart = null

        // posted: onStart runs inside the fragment manager's dispatch, where the commitNow()
        // that closeFailedDocument ends in throws
        handler.post(replay)
    }

    /** Loads the document that was on screen as the process ended, and offers its edits. */
    fun loadAgain() {
        val open = openDocument
        val request = state.lastRequest
        val uri = open?.uri ?: request?.uri ?: return
        loadUri(uri, open?.persistentUri ?: request?.persistentUri == true)
    }

    private fun beforeLoad(load: DocumentViewModel.Load) {
        state.pending = load
        state.currentEditPayload = null
        isStale = false
        load.encryptedFile = null
        savesWhenLoaded = false

        editing.onLoad()

        keeper.autosave.reset()

        // the page on screen is about to be published over - see expectNewPage
        pageView?.expectNewPage()

        // whatever the last load had to say was about the last document. the offer to reopen is
        // indefinite, so without this it sits over the document that came after it
        if (!saving.takeKeepsMessage()) {
            SnackbarHelper.dismiss(requireActivity())
        }

        showProgress()

        // the page that held them is going, and the one replacing it starts with a clean log
        setEditState(dirty = false, canUndo = false, canRedo = false)

        state.beginLoadIdling()
    }

    /**
     * [freshOpen] is false for a load the user did not ask for, which then does not count towards a
     * review being earned.
     */
    fun loadUri(
        uri: Uri,
        persistentUri: Boolean,
        editable: Boolean = false,
        freshOpen: Boolean = true,
        password: String? = null,
        position: ReadingPosition? = null,
    ) {
        // the document on screen is being left for another
        rememberPosition()

        initializePageView()

        val request =
            DocumentRequest(uri, persistentUri).apply {
                this.editable = editable
                this.password = password
            }
        beforeLoad(DocumentViewModel.Load(request, freshOpen, position))
        documentLoader.load(request)
    }

    /** Shows [open] again, with its edits and where it was read. */
    fun reopen(open: OpenDocument) {
        state.openId = open.id
        val expected = open.checkpoint
        val checkpoint = expected?.let { CheckpointStore.of(requireContext()).read(it) }
        if (checkpoint != null) {
            restore(checkpoint, open)

            return
        }

        val isGone = expected != null || open.hasLostEdits
        open.forgetEdits()

        initializePageView()

        val request =
            DocumentRequest(open.uri, open.persistentUri).apply {
                password = open.password
                modified = open.modified
            }
        beforeLoad(
            DocumentViewModel.Load(
                request,
                fresh = false,
                position = open.position,
                edit = open.wasEditing,
                saysChanged = !open.originChanged,
                saysGone = isGone,
            )
        )
        // the copy of a restored document has some of the edits, and is not the original
        documentLoader.reopen(request, open.file, isOutdated = isGone)
    }

    /**
     * Another document takes the place of this one. [onLeft] hears whether it can: not while there
     * are edits that could not be kept.
     */
    fun leave(onLeft: (Boolean) -> Unit) {
        if (saving.isUnderWay) {
            showProgress()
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
            dismissProgress()
            open?.leaveUnloaded(wasEditing)
            onLeft(true)

            return
        }

        rememberPosition()
        val position = currentPosition()
        // a large document takes seconds
        if (hasUnsavedEdits()) {
            showProgress()
        }
        keeper.autosave.keepNow { checkpoint, error ->
            dismissProgress()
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
        dismissProgress()
        unload()
    }

    /** Asks for the password once more, where that was cancelled or the view is a new one. */
    fun askForPasswordAgain() {
        val load = state.pending ?: return
        val file = load.encryptedFile ?: return
        if (passwordDialog?.isShowing != true) {
            askForPassword(requireActivity(), load, file)
        }
    }

    fun saveWhenLoaded() {
        savesWhenLoaded = true
    }

    /** Whether the original is another file by now, or gone: a save asks for a place. */
    val isApartFromOriginal: Boolean
        get() = state.lastRequest?.let { it.originChanged || it.originMissing } == true

    /**
     * The shown document is opened again. One nobody edited takes what the original has by now, and
     * one with edits says that they are of an older file.
     */
    fun followOriginal() {
        val document = state.lastDocument ?: return
        if (document.request.originChanged) {
            (activity as? MainActivity)?.sayOriginalChanged(this)
            return
        }

        documentLoader.checkOriginal(document) {
            if (!isAdded || document !== state.lastDocument || isReplaced(document.request)) {
                return@checkOriginal
            }
            if (saving.isUnderWay) {
                // what changed it is our own save
                return@checkOriginal
            }
            if (hasUnsavedEdits()) {
                document.request.originChanged = true
                openDocument?.markOriginChanged()
                (activity as? MainActivity)?.sayOriginalChanged(this)
            } else {
                val request = document.request
                loadUri(
                    request.uri,
                    request.persistentUri,
                    request.editable,
                    freshOpen = false,
                    password = request.password,
                    position = currentPosition(),
                )
            }
        }
    }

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

    /** Opens [checkpoint] as the document it is of, unsaved. [open] is what this run knows. */
    fun restore(checkpoint: Checkpoint, open: OpenDocument? = null) {
        val request =
            DocumentRequest(checkpoint.uri, checkpoint.persistentUri).apply {
                password = (open ?: openDocument)?.password
            }
        restore(checkpoint, request, restored = true, open)
    }

    fun restore(
        checkpoint: Checkpoint,
        request: DocumentRequest,
        restored: Boolean,
        open: OpenDocument? = null,
    ) {
        initializePageView()

        request.checkpoint = checkpoint.id
        state.restoredTime = checkpoint.time
        state.session = null
        beforeLoad(
            DocumentViewModel.Load(
                request,
                fresh = false,
                position = open?.position ?: checkpoint.position,
                restored = restored,
                // later edits than a save are not restored: the page stays as it was
                edit = restored && open?.wasEditing != false,
                saysChanged = restored && open?.originChanged != true,
            )
        )
        documentLoader.restore(request, checkpoint, hasChanged = open?.originChanged == true)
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
                renderAgain()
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

        renderAgain()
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

    /**
     * Drops the page's edits by rendering the cached copy again. Of a restored document that copy
     * has the edits, so the original is opened.
     */
    fun discardEdits() {
        val document = state.lastDocument ?: return
        reload(document)
    }

    private fun onOffersKnown(isFirst: Boolean) {
        val document = state.lastDocument ?: return
        // a tab can be tapped while the page loads; from then on the tabs follow the page
        if (isFirst && document.wholeWorkbook) {
            pageView?.pages?.show(maxOf(state.lastSelectedTab, 0))
        }
        if (isAdded && isEditing()) {
            showEditingTools(document, true)
        }
        // from here on the page can say what pages it has
        overview.onDocument(document)

        if (savesWhenLoaded) {
            savesWhenLoaded = false
            prepareSave { (activity as? MainActivity)?.requestSave(this) }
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
            (activity as? MainActivity)?.editActionMode?.setUndoState(canUndo, canRedo)
        }
        if (::editing.isInitialized) {
            editing.setUndoState(canUndo, canRedo)
        }
        if (isEditing() && state.lastDocument?.wholeWorkbook == true) {
            followSheets()
        }
        if (::overview.isInitialized) {
            overview.onEdited()
        }
        keeper.followUnsavedEdits()
    }

    /** Sets the reading size of every text document, and lays this one out anew at it. */
    private fun setTextScale(scale: Float) {
        analyticsManager.report("text_size_" + TextSizeSetting.percent(scale))

        TextSizeSetting.setScale(requireContext(), scale)
        pageView?.setTextScale(scale)
    }

    private fun showEditingTools(document: LoadedDocument, isEditing: Boolean) {
        tabs.layOut()
        if (hasTools) {
            editing.show(document, isEditing)
        }
    }

    fun addSlide(layouts: List<String>, index: Int? = null) = inserts.slide(layouts, index)

    /** The page answered whether it has a text size: the menu offers one where it does. */
    private fun onTextScaleKnown() {
        val document = state.lastDocument ?: return
        if (isAdded && offersTextScale != (pageView?.textScale != null)) {
            prepareActions(document)
        }
    }

    /** Tells the page whether it may follow the app into night mode - see [DocumentDarkening]. */
    private fun applyDarkening(file: IdentifiedFile) {
        pageView?.setDarkeningAllowed(DocumentDarkening.isAllowed(requireContext(), file.mimeType))
    }

    /**
     * Flips that answer for every document of this kind, and shows it straight away: darkening is a
     * webview setting, so nothing is rendered again.
     */
    fun toggleDarkening() {
        val document = state.lastDocument ?: return

        val kind = DocumentDarkening.kindOf(document.file.mimeType)
        DocumentDarkening.setAllowed(
            requireContext(),
            kind,
            !DocumentDarkening.isAllowed(requireContext(), document.file.mimeType),
        )

        applyDarkening(document.file)
        overview.onDarkeningChanged()

        // the switch shows the state, which has just changed
        prepareActions(document)
    }

    /**
     * The document again, for what is decided while translating: the margins [PaginationSetting]
     * now says, or the editing scope that the pass brings.
     */
    fun renderAgain() {
        val document = state.lastDocument ?: return
        val position = currentPosition() ?: ReadingPosition(maxOf(state.lastSelectedTab, 0), null)
        reload(document, position)
    }

    /** The page plays its slides over itself, on black - see [PageView.presenting]. */
    fun setPresenting(presenting: Boolean) {
        if (presenting) {
            overview.close()
        }
        pageView?.presenting = presenting
        pageContainer.setBackgroundColor(if (presenting) Color.BLACK else Color.TRANSPARENT)
    }

    /** A pdf or a text one page at a time, or in one column again - see [PageByPageSetting]. */
    fun togglePageByPage() {
        val mimeType = state.lastDocument?.file?.mimeType ?: return
        val enabled = !PageByPageSetting.isEnabled(requireContext(), mimeType)

        // a page of a text is another one in the other layout, the text at the top is not
        if (PaginationSetting.affects(mimeType)) {
            PageByPageSetting.setEnabled(requireContext(), mimeType, enabled)
            renderAgain()
        } else {
            renderAgainAtPage { PageByPageSetting.setEnabled(requireContext(), mimeType, enabled) }
        }
    }

    /**
     * [change]s how the document is laid out, and renders it again at the page on screen: from one
     * layout to the other, no scroll position means the same place.
     */
    private fun renderAgainAtPage(change: () -> Unit) {
        val pageView = this.pageView
        val document = state.lastDocument
        if (!isAdded || pageView == null || document == null) {
            return
        }

        pageView.evaluateJavascript("window.odr && odr.getPage ? odr.getPage() : null") { result ->
            if (!isAdded || state.lastDocument !== document || isReplaced(document.request)) {
                return@evaluateJavascript
            }

            change()
            val position =
                ReadingPosition.atPage(maxOf(state.lastSelectedTab, 0), result?.toIntOrNull())
            reload(document, position)
        }
    }

    /** Render the current document again without counting another open. */
    private fun reload(document: LoadedDocument, position: ReadingPosition? = null) {
        if (!isAdded || isReplaced(document.request)) return

        if (state.rendersOriginal) {
            // our copy has the edits that were given up
            val request = document.request
            loadUri(
                request.uri,
                request.persistentUri,
                freshOpen = false,
                password = request.password,
                position = position,
            )
            return
        }

        beforeLoad(DocumentViewModel.Load(document.request, fresh = false, position = position))
        documentLoader.reload(document.request, document.file)
    }

    /** A stale reload would replace the current document on the core's server. */
    fun isReplaced(request: DocumentRequest): Boolean =
        (state.pending?.request ?: state.lastRequest) !== request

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
    private fun rememberPosition() {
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

    override fun onSaveSuccess(
        document: LoadedDocument,
        target: Uri,
        saved: Origin,
        complete: Boolean,
    ) = saving.onSaved(document, target, saved, complete)

    override fun onSaveError(document: LoadedDocument, target: Uri?) =
        saving.onFailed(document, target)

    private fun unload() {
        // nothing left to save or to switch tabs on. the request and the file stay: they are what
        // the reopen offer raised over this works from
        state.lastDocument = null
        overview.close()

        // a load can fail before there is a view to put right
        if (::actions.isInitialized) {
            actions.setActions(emptyList(), null)
        }
        if (::tabs.isInitialized) {
            tabs.clear()
        }
        state.lastSelectedTab = -1
    }

    /** Whenever a document loads or its display settings change. */
    private fun prepareActions(document: LoadedDocument) {
        val support = (requireActivity() as MainActivity).support
        val menu = DocumentMenu(requireContext(), support, document, isWide, pageView?.textScale)
        actions.setActions(menu.buttons, menu.menu)
        offersTextScale = pageView?.textScale != null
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

    /**
     * Whether an outcome for [request] can be acted on now. If not, [replay] is what [onStart] runs
     * instead - it has to be the caller's own callback, or a failure comes back as a success.
     */
    private fun isActivityReadyForOutcome(
        request: DocumentRequest,
        file: IdentifiedFile?,
        replay: () -> Unit,
    ): Boolean {
        if (isReplaced(request)) {
            crashManager.log("dropping result of abandoned load: " + request.uri)

            return false
        }

        if (activity == null || isStateSaved) {
            replayOnStart = replay

            return false
        }

        // needs to be kept for errors too for features like "Open With" to work
        state.lastRequest = request
        state.lastFile = file

        replayOnStart = null

        return true
    }

    override fun onLoadSuccess(document: LoadedDocument, position: ReadingPosition?) {
        if (
            !isActivityReadyForOutcome(document.request, document.file) {
                onLoadSuccess(document, position)
            }
        ) {
            return
        }

        state.lastDocument = document
        state.rendersOriginal = false
        keeper.startSession(document)
        keeper.followOpenDocument(document)

        val activity = requireActivity()
        val file = document.file

        // before the page is put in below, so it is drawn the way it is going to stay
        applyDarkening(file)

        // the mode it is meant to be in, which a save carries over to the written document
        pageView?.editor?.setEditing(document.editing, document.request.editable)
        showEditingTools(document, document.request.editable)

        analyticsManager.setCurrentScreen(activity, file.mimeType ?: UNKNOWN_FILE_TYPE)

        // clears lastSelectedTab, so what renderAgain put aside is read after it
        tabs.clear()
        state.lastSelectedTab = -1

        val load = state.pending
        state.pending = null
        val restored = load?.position ?: position

        // always, and not only when there is something to put back: a reload that failed on the
        // way here would otherwise leave its place waiting for the next document opened
        pageView?.restorePlace(restored?.place)

        pageView?.turnsPages = document.singlePage
        pageView?.showsWorkbook = document.wholeWorkbook

        val titles = document.partTitles
        val pages = titles.size
        if (document.wholeWorkbook) {
            // the page has every sheet, and opens at the one the reader left
            val sheet = restored?.tab?.coerceIn(0, pages - 1) ?: 0
            state.lastSelectedTab = sheet
            tabs.show(titles)
            tabs.follow(tabs.names, sheet)
            loadData(ReadingPosition.urlAt(document.partUris[0].toString(), sheet))
            sheetCutNotice.report(document, sheet)
        } else if (pages > 1) {
            tabs.show(titles)

            tabs.select(restored?.tab?.coerceIn(0, pages - 1) ?: 0)
        } else if (pages == 1) {
            // the page named in the hash too, so that a slide show does not start by turning pages
            loadData(ReadingPosition.urlAt(document.partUris[0].toString(), restored?.page))

            // with tabs it is the tab listener that says this
            sheetCutNotice.report(document, 0)
        }

        prepareActions(document)

        // the escape hatch for a file we show rather than read: an image, an archive listing.
        // the core's answer, not the mime type: a markdown file is read as prose while its bytes
        // are still named text/plain
        if (!document.readsAsDocument) {
            offerReopen(R.string.toast_hint_unsupported_file, false)
        }

        dismissProgress()

        state.endLoadIdling()

        // only a fresh open counts - reloadUri, the webview and the reload after a save reach here
        // with none pending. the ask itself waits for the document to be closed again, where
        // nothing is pending
        if (load?.fresh == true) {
            ReviewInvitation.recordDocumentOpen(activity)
            (activity as? MainActivity)?.onDocumentShown(this)

            pageView?.let { page ->
                takeThumbnail(activity.window, page, document) {
                    isResumed && state.lastDocument === document
                }
            }
            keeper.offerKeptEdits(document)
        } else if (load != null) {
            (activity as? MainActivity)?.onDocumentReopened(
                this,
                edit = load.edit,
                saysChanged = load.saysChanged && document.request.originChanged,
                saysGone = load.saysGone,
            )
        }
    }

    override fun onError(request: DocumentRequest, file: IdentifiedFile?, error: Throwable) {
        if (!isActivityReadyForOutcome(request, file) { onError(request, file, error) }) {
            return
        }

        val activity = requireActivity()

        unload()
        dismissProgress()

        if (request.checkpoint != null && error !is CoreLoader.NetworkDenied) {
            state.endLoadIdling()
            sayCheckpointGone(activity)

            return
        }

        when {
            error is FileNotFoundException -> offerReopen(R.string.toast_error_find_file, true)
            error is OutOfMemoryError -> offerReopen(R.string.toast_error_out_of_memory, true)
            error is CoreLoader.NetworkDenied -> {
                state.endLoadIdling()
                giveUp(activity)

                FailureDialogs(activity as MainActivity).offerNetworkPermission()

                return
            }
            // unreadable, or named and still not openable
            else -> {
                // nothing is ever going to be shown for this file, so drop back to the
                // landing screen and let the dialog come up over that
                state.endLoadIdling()
                giveUp(activity)

                FailureDialogs(activity as MainActivity).offerContact()

                return
            }
        }

        giveUp(activity)

        state.endLoadIdling()
    }

    /**
     * Handles rendering failures reported after [onLoadSuccess], returning to the landing screen
     * with a contact offer.
     */
    fun onPageFailed() {
        // already given up on, or a second view of the same failure
        if (state.lastDocument == null) {
            return
        }

        if (activity == null || isStateSaved) {
            replayOnStart = { onPageFailed() }

            return
        }

        val activity = requireActivity()

        analyticsManager.report(
            "page_failed",
            AnalyticsConstants.PARAM_CONTENT_TYPE,
            state.lastFile?.mimeType,
        )

        unload()
        dismissProgress()

        giveUp(activity)

        FailureDialogs(activity as MainActivity).offerContact()
    }

    override fun onEncrypted(request: DocumentRequest, file: IdentifiedFile, canDecrypt: Boolean) {
        if (!isActivityReadyForOutcome(request, file) { onEncrypted(request, file, canDecrypt) }) {
            return
        }

        val activity = requireActivity()

        unload()
        dismissProgress()

        if (!canDecrypt) {
            // no password opens one of these; another app might, which is what the bar offers
            offerReopen(R.string.toast_error_cannot_decrypt, true)
            giveUp(activity)

            state.endLoadIdling()

            return
        }

        val load = state.pending
        if (load?.request === request) {
            load.encryptedFile = file
            askForPassword(activity, load, file)
        }

        // after show(), so espresso does not go idle until the dialog is on screen
        state.endLoadIdling()
    }

    private fun askForPassword(
        activity: Activity,
        load: DocumentViewModel.Load,
        file: IdentifiedFile,
    ) {
        val builder = AlertDialog.Builder(activity)
        builder.setTitle(R.string.toast_error_password_protected)

        val input = EditText(activity)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        builder.setView(input)

        builder.setPositiveButton(getString(android.R.string.ok)) { dialog, _ ->
            // A password continues the original open, including its review count and position.
            if (!isAdded || state.pending !== load) return@setPositiveButton
            load.request.password = input.text.toString()

            // close dialog before progress is shown again
            dialog.dismiss()

            // the file is already in the cache - only the key to it was missing
            beforeLoad(load)
            documentLoader.reload(load.request, file, restorePosition = true)
        }
        builder.setNegativeButton(getString(android.R.string.cancel)) { dialog, _ ->
            dialog.cancel()
        }
        passwordDialog = builder.show()
    }

    override fun onUnsupported(request: DocumentRequest, file: IdentifiedFile) {
        if (!isActivityReadyForOutcome(request, file) { onUnsupported(request, file) }) {
            return
        }

        val activity = requireActivity()

        unload()
        dismissProgress()

        if (request.checkpoint != null) {
            state.endLoadIdling()
            sayCheckpointGone(activity)

            return
        }

        offerReopen(R.string.toast_error_illegal_file_reopen, true)
        giveUp(activity)

        state.endLoadIdling()
    }

    /** It is our copy of the edits that cannot be shown, and not the file of the user. */
    private fun sayCheckpointGone(activity: Activity) {
        val open = OpenDocuments.byId(activity, state.openId)
        if (open != null) {
            // the document itself may still be fine, and says that its edits are gone
            open.loseEdits()
            reopen(open)

            return
        }

        giveUp(activity)
        SnackbarHelper.show(
            activity,
            R.string.checkpoint_gone,
            isIndefinite = true,
            isError = true,
        )
    }

    private fun offerReopen(description: Int, isIndefinite: Boolean) =
        handover.offer(
            requireActivity(),
            requireLastRequest(),
            state.lastFile,
            description,
            isIndefinite,
        )

    fun openWith() = handover.openWith(requireActivity(), requireLastRequest(), state.lastFile)

    fun share() = handover.share(requireActivity(), requireLastRequest(), state.lastFile)

    /**
     * Closes a failed document while retaining its error message. Password prompts keep the
     * document open.
     */
    private fun giveUp(activity: Activity) {
        (activity as MainActivity).closeFailedDocument(this)
    }

    /** Each half waits for a document of its own. */
    private val progressTag: String
        get() = ProgressDialogFragment.FRAGMENT_TAG + tag

    fun showProgress() {
        // getParentFragmentManager() throws when the fragment is not attached, where the
        // deprecated getFragmentManager() used to return null
        if (!isAdded) {
            return
        }

        val fragmentManager = parentFragmentManager

        if (progressDialog == null) {
            progressDialog =
                fragmentManager.findFragmentByTag(progressTag) as ProgressDialogFragment?
        }

        if (progressDialog != null) {
            return
        }

        try {
            val progressDialog = ProgressDialogFragment()
            this.progressDialog = progressDialog

            progressDialog.show(fragmentManager, progressTag)
        } catch (e: IllegalStateException) {
            // sometimes called while activity is in background
            crashManager.log(e)

            progressDialog = null
        }
    }

    fun dismissProgress() {
        if (progressDialog == null && isAdded) {
            progressDialog =
                parentFragmentManager.findFragmentByTag(progressTag) as ProgressDialogFragment?
        }

        try {
            progressDialog?.dismiss()
        } catch (e: IllegalStateException) {
            // sometimes called while activity is in background
            crashManager.log(e)
        }

        progressDialog = null
    }

    private fun loadData(url: String) {
        editing.onNewPage()
        pageView?.loadUrl(url)
    }

    fun requireLastRequest(): DocumentRequest =
        checkNotNull(state.lastRequest) { "nothing was loaded yet" }

    private fun requireLastDocument(): LoadedDocument =
        checkNotNull(state.lastDocument) { "no document is open" }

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
        passwordDialog?.dismiss()
        passwordDialog = null
        if (::overview.isInitialized) {
            overview.close()
        }

        // closing a document ends no edit mode here
        if (::editing.isInitialized) {
            editing.releaseTools()
        }

        if (::documentLoader.isInitialized) {
            documentLoader.listener = null
        }

        // no callback is coming, except on a configuration change - there the recreated
        // fragment inherits both the listener and the view model
        if (!requireActivity().isChangingConfigurations) {
            state.endLoadIdling()
            saving.end(isOver = false)
            dismissProgress()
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
