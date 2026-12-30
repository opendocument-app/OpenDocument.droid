package app.opendocument.droid.ui.activity

import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.LayoutInflater
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import app.opendocument.core.DocumentType
import app.opendocument.core.Odr
import app.opendocument.droid.R
import app.opendocument.droid.background.Checkpoint
import app.opendocument.droid.background.CheckpointStore
import app.opendocument.droid.background.Checkpoints
import app.opendocument.droid.background.CoreLoader
import app.opendocument.droid.background.DocumentDarkening
import app.opendocument.droid.background.DocumentLoader
import app.opendocument.droid.background.DocumentRequest
import app.opendocument.droid.background.DocumentThumbnails
import app.opendocument.droid.background.EditingKind
import app.opendocument.droid.background.FileCache
import app.opendocument.droid.background.IdentifiedFile
import app.opendocument.droid.background.InsertedPicture
import app.opendocument.droid.background.LoadedDocument
import app.opendocument.droid.background.NightModeSetting
import app.opendocument.droid.background.OpenDocument
import app.opendocument.droid.background.OpenDocuments
import app.opendocument.droid.background.Origin
import app.opendocument.droid.background.PageByPageSetting
import app.opendocument.droid.background.PageSize
import app.opendocument.droid.background.PaginationSetting
import app.opendocument.droid.background.PersistedUriPermissions
import app.opendocument.droid.background.PrintingManager
import app.opendocument.droid.background.ReadingPosition
import app.opendocument.droid.background.ReviewInvitation
import app.opendocument.droid.background.SheetCut
import app.opendocument.droid.background.SignatureStore
import app.opendocument.droid.background.TextSizeSetting
import app.opendocument.droid.background.WritableUri
import app.opendocument.droid.nonfree.AnalyticsConstants
import app.opendocument.droid.nonfree.AnalyticsManager
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.ui.Autosave
import app.opendocument.droid.ui.CheckpointTime
import app.opendocument.droid.ui.OpenFileIdling
import app.opendocument.droid.ui.OverviewController
import app.opendocument.droid.ui.SearchBar
import app.opendocument.droid.ui.SnackbarHelper
import app.opendocument.droid.ui.widget.DocumentActions
import app.opendocument.droid.ui.widget.EditingTools
import app.opendocument.droid.ui.widget.PageView
import app.opendocument.droid.ui.widget.ProgressDialogFragment
import app.opendocument.droid.ui.widget.SignatureDialog
import app.opendocument.droid.ui.widget.SignaturePad
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import java.io.File
import java.io.FileNotFoundException
import java.text.NumberFormat
import java.util.UUID
import org.json.JSONArray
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
    private lateinit var autosave: Autosave

    /** Back closes the search bar first, as its × does. */
    private val searchBack =
        object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                endSearch()
            }
        }

    private lateinit var actions: DocumentActions
    private lateinit var editingTools: EditingTools

    /** Side by side, the strip and the bar are those of the document last touched. */
    private val hasTools: Boolean
        get() = (activity as? MainActivity)?.isFocused(this) == true

    /** Whether lite offered pro during this edit - see [showRefusal]. */
    private var proOfferedThisEdit = false

    /** The pass came while the edit mode was on, and the page still has lite's editing scope. */
    private var renderWhenEditEnds = false

    /** How many formula cells the page last said were out of date - see `onCellsStale`. */
    private var staleCells = 0

    /** Whether the menu was built with a text size, which the page tells after it loads. */
    private var offeredTextScale = false

    private var signatureDialog: SignatureDialog? = null
    private var commentDialog: Dialog? = null

    /** What waits for the save under way, until which its edits belong to no other file. */
    private val afterSave = mutableListOf<(Boolean) -> Unit>()

    /** Asks for the password again where that was cancelled. */
    private var askForPassword: (() -> Unit)? = null

    /** To be saved as soon as its page has loaded. */
    private var savesWhenLoaded = false

    /** The process ended with it on screen: nothing of it is loaded, see [loadAgain]. */
    var isStale = false
        private set

    /** A loader callback that arrived while the activity was stopped, replayed by [onStart]. */
    private var replayOnStart: (() -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())

    /**
     * Whether the bar on show is [reportSheetCut]'s, so moving to a whole sheet takes that one down
     * and leaves any other alone.
     */
    private var sheetCutReported = false

    private lateinit var tabLayout: TabLayout

    /** The tabs and, while a workbook is edited, the button for a new sheet. */
    private lateinit var tabRow: View
    private lateinit var addSheetButton: View

    /** The page turned by itself and the tab follows, so the tab does not turn the page again. */
    private var isFollowingPage = false

    /** The picked picture on its way into the page. */
    private val picturePicker =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            uri?.let { insertPicture(it) }
        }

    private lateinit var documentLoader: DocumentLoader

    /** Survives a configuration change, so the document and any unsaved edits outlive it. */
    class DocumentViewModel : ViewModel() {

        /** The last document asked for, whether or not it opened. */
        var lastRequest: DocumentRequest? = null

        /**
         * Null until something was read, and again for a document that could not be read at all.
         */
        var lastFile: IdentifiedFile? = null

        /** Only ever the document currently on screen. */
        var lastDocument: LoadedDocument? = null

        /** What the page handed over for the save in progress: its operations, or its marks. */
        var currentEditPayload: String? = null

        /** A save on its way to the file, of what the page had handed over: null for a copy. */
        class Saving(val payload: String?)

        var saving: Saving? = null

        /** The restored document was given up, and what is on screen still shows it. */
        var rendersOriginal = false

        /** Whether the page holds edits or marks no save has written - see [hasUnsavedEdits]. */
        var editsDirty = false
        var canUndo = false
        var canRedo = false

        /** Where the edits of the open document are kept until a save. Null once given up. */
        var session: Checkpoints.Session? = null
            set(value) {
                field?.let { Checkpoints.release(it) }
                value?.let { Checkpoints.hold(it) }
                field = value
            }

        /** Newer edits than the restored ones on screen wait for an answer. */
        var asksAboutNewerEdits = false

        /** The copy [session] is about, which a save or another document replaces. */
        var sessionFile: Uri? = null

        /** Whether the document was being edited as the screen was last left. */
        var wasEditing = false

        /** When the restored checkpoint that is shown was written. */
        var restoredTime = 0L

        /** The entry among [OpenDocuments] this shows. */
        var openId: String? = null

        /** A document that failed to take its edits back: Save asks where for it instead. */
        var refusedWriteBack: Uri? = null

        /** A signature drawn for the open document only - see [SignatureStore.Keep.DOCUMENT]. */
        var documentSignature: JSONArray? = null

        // The request and its restore target must survive recreation together. Two opens of the
        // same URI are distinct requests, even if the first one has not finished yet.
        class Load(
            val request: DocumentRequest,
            val fresh: Boolean,
            val position: ReadingPosition? = null,
            val restored: Boolean = false,
            val edit: Boolean = restored,
            /** Whether to say that the original changed, which is said once. */
            val saysChanged: Boolean = restored,
            /** Whether the edits it should come with could not be read. */
            val saysGone: Boolean = false,
        )

        var pending: Load? = null

        var lastSelectedTab: Int = -1

        // one espresso token per fragment: a load started while another is in flight replaces it,
        // and it lives in the view model so a configuration change does not lose it
        private var loadIsIdling = false

        /** Keeps espresso busy until a loader callback has run. */
        fun beginLoadIdling() {
            if (!loadIsIdling) {
                loadIsIdling = true

                OpenFileIdling.increment()
            }
        }

        fun endLoadIdling() {
            if (loadIsIdling) {
                loadIsIdling = false

                OpenFileIdling.decrement()
            }
        }

        // no callback is coming, and the idling resource is a singleton the next test inherits
        override fun onCleared() {
            endLoadIdling()
            session = null
        }
    }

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
        tabLayout = view.findViewById(R.id.document_tabs)
        tabRow = view.findViewById(R.id.document_tabs_row)
        addSheetButton = view.findViewById(R.id.document_tabs_add)
        addSheetButton.setOnClickListener { ifSheetsUnlocked { insertSheet() } }

        val mainActivity = requireActivity() as MainActivity
        analyticsManager = mainActivity.analyticsManager
        crashManager = mainActivity.crashManager
        autosave = Autosave(requireContext().applicationContext, crashManager, autosaveSource)

        actions = view.findViewById(R.id.document_actions)
        actions.listener = DocumentActions.Listener { action ->
            mainActivity.onDocumentAction(action)
        }
        actions.textScaleListener = { scale -> setTextScale(scale) }
        placeTabs()
        // the buttons stand above tabs at the bottom. A row that is gone is not laid out, its
        // column is
        (tabRow.parent as View).addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            liftActions()
        }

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
                { editingTools.takes("moveSlide") },
                ::ifSheetsUnlocked,
            )
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, overview.back)
        view.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) {
                view.post { if (this.view === view) layOutForWidth() }
            }
        }

        // the activity's, so it sits above the banner - see main.xml
        editingTools = mainActivity.findViewById(R.id.editing_tools)
        if (mainActivity.isFocused(this)) {
            editingTools.listener = editingToolsListener
        }

        documentLoader = mainActivity.loaderOf(this)
        documentLoader.listener = this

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

        state.lastDocument?.let { lastDocument ->
            crashManager.log("restoring lastDocument")

            // the page view is a new one, and knows nothing of what the old one was told
            applyDarkening(lastDocument.file)

            // an action mode does not outlive its activity, so neither does the edit mode
            state.lastRequest?.editable = false
            pageView?.setEditing(lastDocument.editing, false)
            pageView?.turnsPages = lastDocument.singlePage
            pageView?.showsWorkbook = lastDocument.wholeWorkbook
            followOpenDocument(lastDocument)
            offerLostEdits()

            restoreTabs(lastDocument)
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

    /** Rebuilds the tab strip: the tabs live in the view, which the view model does not hold. */
    private fun restoreTabs(document: LoadedDocument) {
        if (document.partTitles.size <= 1 && !document.wholeWorkbook) {
            return
        }

        addTabs(document.partTitles)

        val selected = maxOf(state.lastSelectedTab, 0)
        tabLayout.getTabAt(selected)?.select()
    }

    private fun addTabs(titles: List<String?>) {
        for ((i, title) in titles.withIndex()) {
            val name = title ?: "Page ${i + 1}"

            tabLayout.addTab(newTab(name), false)
        }

        showTabRow()
        tabLayout.addOnTabSelectedListener(tabSelectedListener)
    }

    /** One sheet has no tab to choose, except while sheets can be added beside it. */
    private fun showTabRow() {
        val editsSheets = editsSheets()

        addSheetButton.visibility = if (editsSheets) View.VISIBLE else View.GONE
        tabRow.visibility =
            if (tabLayout.tabCount > 1 || (editsSheets && tabLayout.tabCount == 1)) View.VISIBLE
            else View.GONE
    }

    private fun editsSheets(): Boolean =
        isEditing() &&
            state.lastDocument?.wholeWorkbook == true &&
            pageView?.offers?.gestures?.contains("insertSheet") == true

    /** Above the page on a phone, below it in a wide window, as office apps have them. */
    private fun placeTabs() {
        val column = tabRow.parent as LinearLayout
        val below = isWide
        if (below == (column.indexOfChild(tabRow) > column.indexOfChild(pageContainer))) {
            return
        }

        column.removeView(tabRow)
        column.addView(tabRow, column.indexOfChild(pageContainer) + if (below) 1 else 0)
        tabLayout.setSelectedTabIndicatorGravity(
            if (below) TabLayout.INDICATOR_GRAVITY_TOP else TabLayout.INDICATOR_GRAVITY_BOTTOM
        )
    }

    private fun liftActions() {
        val column = tabRow.parent as? LinearLayout ?: return
        val below = column.indexOfChild(tabRow) > column.indexOfChild(pageContainer)
        val lift = if (below && tabRow.isVisible) tabRow.height else 0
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
        placeTabs()
        liftActions()
        overview.layOut()
        // only a narrow window has the sheets in its menu
        state.lastDocument?.let { prepareActions(it) }
    }

    /** The page shows another sheet by itself: a hit of the search, an undo, a new sheet. */
    private fun onPageShown(page: Int) {
        // until the page has loaded the tabs lead, see onOffersKnown
        if (state.lastDocument?.wholeWorkbook == true && pageView?.offers != null) {
            followSheets(shown = page)
        }
        overview.onPageShown(page)
    }

    /** The tabs as the page has the sheets now: an edit can add, take, move or restore one. */
    private fun followSheets(shown: Int? = null) {
        val follow = { names: List<String>, page: Int ->
            isFollowingPage = true
            if (names != (0 until tabLayout.tabCount).map { tabLayout.getTabAt(it)?.text }) {
                tabLayout.removeAllTabs()
                for (name in names) tabLayout.addTab(newTab(name), false)
                showTabRow()
            }
            state.lastSelectedTab = page
            tabLayout.getTabAt(page)?.select()
            isFollowingPage = false
            overview.onEdited()
        }

        if (!isEditing()) {
            val names = (0 until tabLayout.tabCount).map { tabLayout.getTabAt(it)?.text.toString() }
            follow(names, shown ?: maxOf(state.lastSelectedTab, 0))

            return
        }

        val document = state.lastDocument
        pageView?.sheets { names, page ->
            if (isAdded && document === state.lastDocument) {
                follow(names, page)
            }
        }
    }

    private fun newTab(name: String): TabLayout.Tab = tabLayout.newTab().setText(name)

    /** Moving and deleting sits at the tab of the sheet it is about. */
    private fun showSheetMenu(tab: TabLayout.Tab) {
        val index = tab.position
        val last = tabLayout.tabCount - 1
        val menu = PopupMenu(requireContext(), tab.view)

        menu.menu.add(0, SHEET_LEFT, 0, R.string.sheet_move_left).isEnabled = index > 0
        menu.menu.add(0, SHEET_RIGHT, 1, R.string.sheet_move_right).isEnabled = index < last
        menu.menu.add(0, SHEET_DELETE, 2, R.string.sheet_delete).isEnabled = last > 0
        menu.setOnMenuItemClickListener { item ->
            ifSheetsUnlocked {
                val pageView = pageView ?: return@ifSheetsUnlocked
                when (item.itemId) {
                    SHEET_LEFT -> pageView.moveSheet(index, index - 1)
                    SHEET_RIGHT -> pageView.moveSheet(index, index + 1)
                    SHEET_DELETE -> pageView.removeSheet(index)
                }
                analyticsManager.report("edit_sheet")
            }

            true
        }
        menu.show()
    }

    private fun insertSheet(after: Int = maxOf(state.lastSelectedTab, 0)) {
        analyticsManager.report("edit_sheet")
        pageView?.insertSheet(after)
    }

    private val overviewSheets =
        object : OverviewController.Sheets {
            override val names: List<String>
                get() = (0 until tabLayout.tabCount).map { tabLayout.getTabAt(it)?.text.toString() }

            override val shown: Int
                get() = tabLayout.selectedTabPosition

            override val canChange: Boolean
                get() = editsSheets()

            override fun show(index: Int) {
                tabLayout.getTabAt(index)?.select()
            }

            override fun insert(index: Int) = insertSheet(index)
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

    private fun ifSheetsUnlocked(edit: () -> Unit) {
        if (Features.advancedEditing) edit() else editingToolsListener.onLocked()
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
        if (::autosave.isInitialized) {
            state.wasEditing = state.lastRequest?.editable == true
            autosave.onLeave()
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
        val open = OpenDocuments.byId(requireContext(), state.openId)
        val request = state.lastRequest
        val uri = open?.uri ?: request?.uri ?: return
        loadUri(uri, open?.persistentUri ?: request?.persistentUri == true)
    }

    /** Whether what a save had to say stays up while the saved document loads. */
    private var keepsMessage = false

    private fun beforeLoad(load: DocumentViewModel.Load) {
        state.pending = load
        state.currentEditPayload = null
        isStale = false
        askForPassword = null
        savesWhenLoaded = false

        // whatever comes next is rendered with the editing scope there is now
        renderWhenEditEnds = false

        autosave.reset()

        // the page on screen is about to be published over - see expectNewPage
        pageView?.expectNewPage()

        // whatever the last load had to say was about the last document. the offer to reopen is
        // indefinite, so without this it sits over the document that came after it
        if (!keepsMessage) {
            SnackbarHelper.dismiss(requireActivity())
        }
        keepsMessage = false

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
        open.checkpoint = null
        open.isLost = false
        open.hasLostEdits = false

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
        if (state.saving != null) {
            showProgress()
            afterSave += { isOver -> if (isOver) leave(onLeft) else onLeft(false) }

            return
        }

        val wasEditing = editWhenFocused || isEditing()
        val open = OpenDocuments.byId(requireContext(), state.openId)
        if (state.lastDocument == null || state.pending != null || isStale || open == null) {
            // the reload after a save has a page in the edit mode still
            (activity as? MainActivity)?.endModeOf(this)
            open?.isDirty = false
            open?.window = null
            open?.session = null
            open?.wasEditing = wasEditing || open?.wasEditing == true
            state.openId = null
            state.session = null
            editWhenFocused = false
            dismissProgress()
            context?.let { OpenDocuments.changed(it) }
            onLeft(true)

            return
        }

        rememberPosition()
        val position = currentPosition()
        // a large document takes seconds
        if (hasUnsavedEdits()) {
            showProgress()
        }
        autosave.keepNow { checkpoint, error ->
            dismissProgress()
            if (error == null) {
                open.position = position
                open.checkpoint = checkpoint
                open.isDirty = false
                open.wasEditing = wasEditing
                open.seen = System.currentTimeMillis()
                open.session = null
                open.window = null
                // the checkpoint stays: it is what the document lives as from here on
                autosave.reset()
                state.session = null
                (activity as? MainActivity)?.endModeOf(this)
                state.editsDirty = false
                state.openId = null
                editWhenFocused = false
                unload()
                context?.let { OpenDocuments.changed(it) }
            }
            onLeft(error == null)
        }
    }

    /** The document is closed, and another one takes its place. */
    fun letGo() {
        rememberPosition()
        endSession()
        (activity as? MainActivity)?.endModeOf(this)
        state.editsDirty = false
        state.openId = null
        editWhenFocused = false
        dismissProgress()
        unload()
    }

    /** The save under way is over: the document is what was saved, or as unsaved as before. */
    private fun endSaving(isOver: Boolean = true) {
        state.saving = null
        val waiting = afterSave.toList()
        afterSave.clear()
        if (!isOver && waiting.isNotEmpty()) {
            dismissProgress()
        }
        waiting.forEach { it(isOver) }
    }

    /** The open entry is of [target] already while that loads, with [checkpoint] as its edits. */
    private fun followSave(target: Uri, checkpoint: String?) {
        val context = requireContext()
        val open = OpenDocuments.byId(context, state.openId) ?: return
        // that of a process that ended under the picker
        open.checkpoint?.let { Checkpoints.delete(context, it) }
        open.checkpoint = checkpoint
        open.isLost = false
        open.isDirty = false
        open.uri = DocumentLoader.readableUri(target)
        open.persistentUri = PersistedUriPermissions.isRetained(context, target)
        open.modified = null
        open.originChanged = false
        OpenDocuments.changed(context)
    }

    /** Asks for the password once more, where that was cancelled. */
    fun askForPasswordAgain() {
        askForPassword?.invoke()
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
            if (state.saving != null) {
                // what changed it is our own save
                return@checkOriginal
            }
            if (hasUnsavedEdits()) {
                document.request.originChanged = true
                OpenDocuments.byId(requireContext(), state.openId)?.originChanged = true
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

    /** The strip and the undo buttons act on this document from here on. */
    fun takeTools() {
        if (!::editingTools.isInitialized) {
            return
        }

        editingTools.hide()
        editingTools.listener = editingToolsListener
    }

    /** The open entry follows what is on screen. */
    private fun followOpenDocument(document: LoadedDocument) {
        val context = requireContext()
        val uri = DocumentLoader.readableUri(document.request.uri)
        var open = OpenDocuments.byId(context, state.openId)
        if (open == null) {
            open =
                OpenDocument(
                    uri,
                    document.request.persistentUri,
                    document.file,
                    id = state.openId ?: UUID.randomUUID().toString(),
                )
            state.openId = open.id
            OpenDocuments.add(context, open)
        }

        open.uri = uri
        open.persistentUri = document.request.persistentUri
        open.file = document.file
        open.password = document.request.password
        open.checkpoint = null
        open.isLost = false
        open.session = state.session?.id
        open.window = activity as? MainActivity
        open.isDirty = hasUnsavedEdits()
        open.originChanged = document.request.originChanged
        open.modified = document.request.modified
        open.hasLostEdits = false
        open.seen = System.currentTimeMillis()
        OpenDocuments.changed(context)
    }

    /** The window is gone, and the document lives on as what was kept of it. */
    private fun leaveWithWindow() {
        val open = OpenDocuments.byId(requireContext(), state.openId) ?: return
        if (open.window !== activity) {
            return
        }

        val app = requireContext().applicationContext
        val session = open.session
        open.window = null
        if (session == null || !(open.isDirty || state.wasEditing)) {
            open.isDirty = false
            open.session = null
            OpenDocuments.changed(app)

            return
        }

        // the last edits may still be on their way, or there were none
        OpenDocuments.changed(app)
        Checkpoints.isKept(app, session) { isKept ->
            if (open.window == null && open.session == session) {
                open.checkpoint = session.takeIf { isKept }
                open.isLost = isKept
                open.hasLostEdits = !isKept && open.isDirty
                open.isDirty = false
                open.session = null
                OpenDocuments.changed(app)
            }
        }
    }

    /** The dot of the tab. */
    private fun followUnsavedEdits() {
        val context = context ?: return
        val open = OpenDocuments.byId(context, state.openId) ?: return
        if (state.pending == null && open.checkpoint == null && open.isDirty != hasUnsavedEdits()) {
            open.isDirty = hasUnsavedEdits()
            OpenDocuments.changed(context)
        }
    }

    /** Opens [checkpoint] as the document it is of, unsaved. [open] is what this run knows. */
    fun restore(checkpoint: Checkpoint, open: OpenDocument? = null) {
        val request =
            DocumentRequest(checkpoint.uri, checkpoint.persistentUri).apply {
                password = (open ?: OpenDocuments.byId(requireContext(), state.openId))?.password
            }
        restore(checkpoint, request, restored = true, open)
    }

    private fun restore(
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

    private val autosaveSource =
        object : Autosave.Source {
            override val document: LoadedDocument?
                get() = state.lastDocument

            override val pageView: PageView?
                get() = this@DocumentFragment.pageView

            override val position: ReadingPosition?
                get() = currentPosition()

            override val isDirty: Boolean
                get() = hasUnsavedEdits()

            override val isPageDirty: Boolean
                get() = state.editsDirty

            override val session: Checkpoints.Session?
                get() = state.session

            override fun onNotKept(time: Long) {
                analyticsManager.report("checkpoint_failed")
                val activity = activity as? MainActivity ?: return

                SnackbarHelper.show(
                    activity,
                    getString(R.string.action_save_copy),
                    getString(R.string.checkpoint_failed, CheckpointTime.format(activity, time)),
                    {
                        val fragment = this@DocumentFragment
                        prepareSave { activity.requestSave(fragment, asCopy = true) }
                    },
                    isIndefinite = true,
                    isError = true,
                )
            }
        }

    /** The edits [document] gets from here on have a checkpoint of their own. */
    private fun startSession(document: LoadedDocument) {
        if (state.session == null || state.sessionFile != document.file.cacheUri) {
            state.session = Checkpoints.Session(document.request.checkpoint)
            state.sessionFile = document.file.cacheUri
        }
        followSession()
    }

    /** After a crash, this tells which checkpoint has the edits of the open document. */
    private fun followSession() {
        val open = OpenDocuments.byId(requireContext(), state.openId) ?: return
        if (open.window != null && open.session != state.session?.id) {
            open.session = state.session?.id
            OpenDocuments.changed(requireContext())
        }
    }

    /** The edits are saved, or given up. */
    private fun endSession() {
        autosave.reset()
        state.session?.let { Checkpoints.delete(requireContext(), it) }
        state.session = null
        followSession()
    }

    /** The activity was made anew, as for the dark theme: the page, and the edits on it, went. */
    private fun offerLostEdits() {
        // the page may have been left before it told of its first edit
        if (!state.editsDirty && !state.wasEditing && !state.asksAboutNewerEdits) {
            return
        }

        state.asksAboutNewerEdits = state.lastDocument?.request?.checkpoint != null
        setEditState(dirty = false, canUndo = false, canRedo = false)
        state.session = null
        state.lastDocument?.let {
            startSession(it)
            // the newer edits of a restored document are kept under its own name
            offerKeptEdits(it, except = emptyList())
        }
    }

    private fun offerKeptEdits(
        document: LoadedDocument,
        except: List<String?> = listOf(state.session?.id),
    ) {
        Checkpoints.find(
            requireContext(),
            document.request.uri,
            document.file.cacheUri,
            except = except + OpenDocuments.checkpoints(requireContext(), state.openId),
            own = state.session?.id,
        ) {
            val isShown = it.id == document.request.checkpoint && it.time == state.restoredTime
            if (
                isAdded &&
                    !isShown &&
                    document === state.lastDocument &&
                    !isReplaced(document.request)
            ) {
                (activity as? MainActivity)?.offerCheckpoint(it, this)
            }
        }
    }

    /** Turns the page's edit mode on or off, without a render - see `PageView.setEditing`. */
    fun setEditing(editing: Boolean) {
        // closeDocument() removes this fragment and only then finishes the edit mode
        if (!isAdded) {
            return
        }

        val document = state.lastDocument ?: return
        requireLastRequest().editable = editing

        if (editing) {
            proOfferedThisEdit = false
            staleCells = 0
            // edits from before the reader turned to another document
            setEditState(state.editsDirty, state.canUndo, state.canRedo)
        }

        pageView?.setEditing(document.editing, editing)

        showEditingTools(document, editing)
        overview.onEditingChanged()

        if (!editing) {
            // a keyboard left up over a document that no longer takes typing
            val imm = requireContext().getSystemService(InputMethodManager::class.java)
            imm?.hideSoftInputFromWindow(requireView().windowToken, 0)

            // with edits left on the page, whatever is done with them renders it again anyway
            if (renderWhenEditEnds && !hasUnsavedEdits()) {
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
        if (!isAdded || state.lastDocument == null) {
            return
        }

        if (isEditing() || hasUnsavedEdits()) {
            renderWhenEditEnds = true

            // the trial's strip already works, and only its chip and dots are stale
            val document = state.lastDocument
            if (isEditing() && editingTools.showsTrial && document != null) {
                showEditingTools(document, true)
            }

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
        endSession()
        state.lastRequest?.let {
            state.rendersOriginal = it.checkpoint != null
            it.checkpoint = null
        }
        followUnsavedEdits()
    }

    /**
     * Drops the page's edits by rendering the cached copy again. Of a restored document that copy
     * has the edits, so the original is opened.
     */
    fun discardEdits() {
        val document = state.lastDocument ?: return
        reload(document)
    }

    /**
     * The strip under the bar: what the kind of document takes. A plain text file takes nothing, so
     * there is no strip over it at all - undo, redo and save are the bar's.
     */
    private fun showEditingTools(document: LoadedDocument, editing: Boolean) {
        showTabRow()
        if (!hasTools) {
            return
        }

        val trialDays = (activity as? MainActivity)?.trialDaysLeft()
        val offers = pageView?.offers

        when {
            !editing || !document.editing.isEditable -> editingTools.hide()
            document.editing == EditingKind.DOCUMENT ||
                document.editing == EditingKind.SHEET ||
                document.editing == EditingKind.PRESENTATION ->
                // the page says what it takes once it has loaded, see onOffersKnown
                if (offers == null) editingTools.hide()
                else
                    editingTools.showFormatting(
                        sheet = document.editing == EditingKind.SHEET,
                        locked = !Features.advancedEditing,
                        trialDays = trialDays,
                        presentation = document.editing == EditingKind.PRESENTATION,
                        drawing = isDrawing(),
                        offers = offers,
                    )
            document.editing == EditingKind.ANNOTATION ->
                editingTools.showMarking(locked = !Features.advancedEditing, trialDays = trialDays)
            else -> editingTools.hide()
        }
    }

    private fun isDrawing(): Boolean =
        state.lastDocument?.file?.mimeType?.startsWith(DRAWING_TYPE) == true

    private fun onOffersKnown(isFirst: Boolean) {
        val document = state.lastDocument ?: return
        // a tab can be tapped while the page loads; from then on the tabs follow the page
        if (isFirst && document.wholeWorkbook) {
            pageView?.showSheet(maxOf(state.lastSelectedTab, 0))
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
        get() = ::editingTools.isInitialized && editingTools.showsHistory

    fun undo() {
        pageView?.undo()
    }

    fun redo() {
        pageView?.redo()
    }

    /** What the page reports while a document is edited. */
    private val pageEditingListener =
        object : PageView.EditingListener {
            override fun onEditChanged(dirty: Boolean, canUndo: Boolean, canRedo: Boolean) {
                val wasDirty = state.editsDirty
                setEditState(dirty, canUndo, canRedo)

                val session = state.session ?: return
                if (dirty || (wasDirty && session.isRestored)) {
                    autosave.onEdited()
                } else if (wasDirty) {
                    // all of it undone: nothing is left to keep
                    endSession()
                    state.lastDocument?.let { startSession(it) }
                }
            }

            override fun onEditRefused(reason: String) {
                showRefusal(reason)
            }

            override fun onSelectionChanged(style: JSONObject) {
                if (hasTools) editingTools.setSelectionStyle(style)
            }

            override fun onMarkToolChanged(tool: String?) {
                if (hasTools) editingTools.setArmedTool(tool)
            }

            override fun onTableCaret(inside: Boolean) {
                if (hasTools) editingTools.setInTable(inside)
            }

            override fun onCellsStale(count: Int) {
                // said only as it grows
                val grew = count > staleCells
                staleCells = count
                if (!grew || !isAdded) {
                    return
                }

                // in paragraph scope only a save computes them, and pro computes them as you type
                val said =
                    if (Features.advancedEditing) R.plurals.edit_cells_stale
                    else R.plurals.edit_cells_stale_lite
                SnackbarHelper.show(
                    requireActivity(),
                    resources.getQuantityString(said, count, count),
                    null,
                    isIndefinite = false,
                    isError = false,
                )
            }
        }

    private val editingToolsListener =
        object : EditingTools.Listener {
            override fun requestDocumentColors(callback: (List<Int>) -> Unit) {
                pageView?.requestDocumentColors(callback) ?: callback(emptyList())
            }

            override fun onToggleStyle(property: String) {
                analyticsManager.report("edit_format_$property")

                pageView?.toggleStyle(property)
            }

            override fun onFormat(style: JSONObject) {
                analyticsManager.report("edit_format_" + style.keys().asSequence().joinToString())

                pageView?.formatStyle(style)
            }

            override fun onEditStructure(function: String, where: String?) {
                analyticsManager.report("edit_$function")

                pageView?.editStructure(function, where)
            }

            override fun onShiftIndent(out: Boolean) {
                analyticsManager.report(if (out) "edit_indent_less" else "edit_indent_more")

                pageView?.shiftIndent(out)
            }

            override fun onInsert(insert: EditingTools.Insert) {
                analyticsManager.report("edit_insert_" + insert.name.lowercase())

                when (insert) {
                    // a slide and a drawing take a picture without a caret
                    EditingTools.Insert.PICTURE ->
                        if (editingKind == EditingKind.PRESENTATION || isDrawing()) pickPicture()
                        else atTheCaret { pickPicture() }
                    EditingTools.Insert.TABLE -> atTheCaret { pageView?.insertTable() }
                    EditingTools.Insert.COMMENT -> atTheCaret { askForComment() }
                    EditingTools.Insert.DELETE_TABLE -> pageView?.removeTable()
                }
            }

            override fun onDrawTool(tool: String, color: Int, recolor: Boolean) {
                analyticsManager.report("edit_draw_$tool")

                pageView?.pressDrawTool(tool, color, recolor) { showArmedTool(it) }
            }

            override fun onHistoryMoved() {
                (activity as? MainActivity)?.editActionMode?.layOut()
            }

            override fun onUndo() {
                analyticsManager.report("menu_edit_undo")

                undo()
            }

            override fun onRedo() {
                analyticsManager.report("menu_edit_redo")

                redo()
            }

            override fun onEditSlide(edit: EditingTools.SlideEdit) {
                analyticsManager.report("edit_slide_" + edit.name.lowercase())

                val pageView = pageView ?: return
                when (edit) {
                    EditingTools.SlideEdit.ADD -> pageView.slideLayouts { addSlide(it) }
                    EditingTools.SlideEdit.DELETE ->
                        pageView.removeSlide { removed ->
                            if (!removed) {
                                showRefusal("lastSlide")
                            }
                        }
                    EditingTools.SlideEdit.EARLIER -> pageView.moveSlide(-1)
                    EditingTools.SlideEdit.LATER -> pageView.moveSlide(1)
                    EditingTools.SlideEdit.TEXT_BOX -> pageView.insertTextBox()
                }
            }

            override fun onOverview() {
                analyticsManager.report("edit_overview")

                openOverview()
            }

            override fun onMarkTool(tool: String, color: Int, recolor: Boolean) {
                analyticsManager.report("edit_mark_$tool")

                pageView?.pressMarkTool(tool, color, EditingTools.INK_WIDTH, recolor) {
                    showArmedTool(it)
                }
            }

            override fun onSignatureTool(drawNew: Boolean) {
                analyticsManager.report(
                    if (drawNew) "edit_mark_signature_new" else "edit_mark_stamp"
                )

                useSignature(drawNew)
            }

            override fun onLocked() {
                // the trial's badge, which leads to the purchase sheet like the other counters
                val mainActivity = requireActivity() as MainActivity
                if (mainActivity.trialDaysLeft() != null) {
                    mainActivity.offerPass(null)

                    return
                }

                // bought during this edit: the tools unlock once the page is rendered again
                if (Features.advancedEditing) {
                    showUnlockedEditing()

                    return
                }

                (requireActivity() as MainActivity).offerPass(
                    when (editingKind) {
                        EditingKind.ANNOTATION -> MainActivity.ProFeature.PDF
                        EditingKind.SHEET -> MainActivity.ProFeature.SHEET
                        EditingKind.PRESENTATION -> MainActivity.ProFeature.SLIDES
                        else -> MainActivity.ProFeature.FORMATTING
                    }
                )
            }
        }

    /**
     * Arms the signature for a tap on the page. Without one kept, or to [drawNew], the pad opens
     * first, and the tool is armed once it is done.
     */
    private fun useSignature(drawNew: Boolean) {
        val context = requireContext()
        val kept = if (drawNew) null else state.documentSignature ?: SignatureStore.load(context)
        if (kept != null) {
            armSignature(kept, toggle = true)

            return
        }

        signatureDialog?.dismiss()
        signatureDialog =
            SignatureDialog(
                    context,
                    if (drawNew) R.string.signature_draw_new else R.string.signature_draw,
                ) { strokes, keep ->
                    signatureDialog = null
                    if (keep == SignatureStore.Keep.DOCUMENT) {
                        SignatureStore.setKeep(context, keep)
                        state.documentSignature = strokes
                    } else {
                        SignatureStore.save(context, strokes, keep)
                        state.documentSignature = null
                    }
                    armSignature(strokes, toggle = false)
                }
                .also { it.show() }
    }

    /** The other half may have the strip by the time the page answers. */
    private fun showArmedTool(tool: String?) {
        if (hasTools) {
            editingTools.setArmedTool(tool)
        }
    }

    private fun armSignature(strokes: JSONArray, toggle: Boolean) {
        val pageView = pageView ?: return
        pageView.armStamp(strokes, SignaturePad.INK, SignaturePad.INK_WIDTH, toggle) { armed ->
            if (!isAdded) {
                return@armStamp
            }
            showArmedTool(armed)
            if (armed == "stamp") {
                SnackbarHelper.show(
                    requireActivity(),
                    R.string.signature_place,
                    null,
                    isIndefinite = false,
                    isError = false,
                )
            }
        }
    }

    /** Runs [insert] if the text has a caret to put something at. If not, asks for one. */
    private fun atTheCaret(insert: () -> Unit) {
        val page = pageView ?: return
        page.askForCaret { hasCaret ->
            if (!isAdded || page !== pageView || !isEditing()) {
                return@askForCaret
            }
            if (hasCaret) {
                insert()

                return@askForCaret
            }

            editingTools.setArmedTool(null)
            SnackbarHelper.show(
                requireActivity(),
                R.string.insert_needs_cursor,
                null,
                isIndefinite = false,
                isError = false,
            )
        }
    }

    /** The system's picker, which hands over the one picture and needs no permission. */
    private fun pickPicture() {
        pageView?.keepSelection()
        try {
            picturePicker.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        } catch (e: ActivityNotFoundException) {
            crashManager.log(e)
            sayPictureFailed()
        }
    }

    private fun insertPicture(uri: Uri) {
        val context = requireContext().applicationContext
        val document = state.lastDocument
        Thread {
            val picture =
                try {
                    InsertedPicture.read(context, uri)
                } catch (e: Exception) {
                    crashManager.log(e)
                    null
                } catch (e: OutOfMemoryError) {
                    crashManager.log(e)
                    null
                }
            handler.post {
                if (!isAdded || !isEditing() || document !== state.lastDocument) {
                    return@post
                }
                if (picture == null) sayPictureFailed() else pageView?.insertPicture(picture)
            }
        }
            .start()
    }

    private fun sayPictureFailed() {
        SnackbarHelper.show(
            requireActivity(),
            R.string.picture_failed,
            null,
            isIndefinite = false,
            isError = true,
        )
    }

    /** The comment and the name on it, which the next one starts with. */
    private fun askForComment() {
        val pageView = pageView ?: return
        val document = state.lastDocument
        pageView.keepSelection()

        val builder = MaterialAlertDialogBuilder(requireContext())
        val fields = LayoutInflater.from(builder.context).inflate(R.layout.dialog_comment, null)
        val text = fields.findViewById<EditText>(R.id.comment_text)
        val author = fields.findViewById<EditText>(R.id.comment_author)
        val preferences = requireContext().getSharedPreferences(COMMENTS, Context.MODE_PRIVATE)
        author.setText(preferences.getString(COMMENT_AUTHOR, ""))

        val dialog =
            builder
                .setTitle(R.string.tool_insert_comment)
                .setView(fields)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    // the page takes one line without tabs
                    val line = { field: EditText ->
                        field.text.toString().replace(Regex("\\s+"), " ").trim()
                    }
                    if (line(text).isEmpty() || document !== state.lastDocument) {
                        return@setPositiveButton
                    }
                    preferences.edit { putString(COMMENT_AUTHOR, line(author)) }
                    pageView.insertComment(line(text), line(author))
                }
                .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        commentDialog = dialog
        text.requestFocus()
    }

    /** Adds a slide after the current one, asking for its layout where there is a choice. */
    fun addSlide(layouts: List<String>, index: Int? = null) {
        if (!isAdded) {
            return
        }

        when (layouts.size) {
            0 -> showRefusal("unsupportedEdit")
            1 -> insertSlide(0, index)
            else ->
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.slide_layout_title)
                    .setItems(layouts.toTypedArray()) { _, which -> insertSlide(which, index) }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
        }
    }

    private fun insertSlide(layout: Int, index: Int?) {
        if (index == null) pageView?.insertSlide(layout) else pageView?.insertSlide(layout, index)
    }

    private fun setEditState(dirty: Boolean, canUndo: Boolean, canRedo: Boolean) {
        if (!::state.isInitialized) {
            return
        }

        state.editsDirty = dirty
        state.canUndo = canUndo
        state.canRedo = canRedo

        if (hasTools) {
            (activity as? MainActivity)?.editActionMode?.setUndoState(canUndo, canRedo)
            if (::editingTools.isInitialized) {
                editingTools.setUndoState(canUndo, canRedo)
            }
        }
        if (isEditing() && state.lastDocument?.wholeWorkbook == true) {
            followSheets()
        }
        if (::overview.isInitialized) {
            overview.onEdited()
        }
        followUnsavedEdits()
    }

    /** Says why the page refused an edit, in our words rather than the page's. */
    private fun showRefusal(reason: String) {
        if (!isAdded) {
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
                (requireActivity() as MainActivity).offerPass(
                    when (editingKind) {
                        EditingKind.SHEET -> MainActivity.ProFeature.SHEET
                        EditingKind.PRESENTATION -> MainActivity.ProFeature.SLIDES
                        else -> MainActivity.ProFeature.FORMATTING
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

        SnackbarHelper.show(requireActivity(), message, null, isIndefinite = false, isError = false)
    }

    /**
     * The pass is held, but the page still has lite's editing scope: it came during this edit, or
     * while the page was translated.
     */
    private fun showUnlockedEditing() {
        renderWhenEditEnds = true

        SnackbarHelper.show(
            requireActivity(),
            R.string.pass_on_editing,
            null,
            isIndefinite = false,
            isError = false,
        )
    }

    /** Sets the reading size of every text document, and lays this one out anew at it. */
    private fun setTextScale(scale: Float) {
        analyticsManager.report("text_size_" + TextSizeSetting.percent(scale))

        TextSizeSetting.setScale(requireContext(), scale)
        pageView?.setTextScale(scale)
    }

    /** The page answered whether it has a text size: the menu offers one where it does. */
    private fun onTextScaleKnown() {
        val document = state.lastDocument ?: return
        if (isAdded && offeredTextScale != (pageView?.textScale != null)) {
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
    private fun isReplaced(request: DocumentRequest): Boolean =
        (state.pending?.request ?: state.lastRequest) !== request

    /** Where the reader is in the document on screen, or null while it is not on screen. */
    private fun currentPosition(): ReadingPosition? {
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
    fun prepareSave(callback: () -> Unit) {
        // the file is being written already, and what came later stays unsaved
        if (state.saving != null) return

        val page = pageView ?: return
        val document = state.lastDocument ?: return
        if (!hasUnsavedEdits() && !isEditing()) {
            state.currentEditPayload = null
            callback()
            return
        }

        page.requestEditPayload(document.editing) { payload ->
            if (!isAdded || page !== pageView || document !== state.lastDocument) {
                return@requestEditPayload
            }
            // a page that lost its edits must not write a file without them
            val isLost = state.editsDirty && payload != null && Autosave.isEmpty(payload)
            if (isLost || (payload == null && hasUnsavedEdits())) {
                onSaveError(document, null)
                return@requestEditPayload
            }

            state.currentEditPayload = payload
            callback()
        }
    }

    /** The open document, if the edits about to be saved can be written back into it. */
    fun writableOriginal(): Uri? {
        if (state.currentEditPayload == null) {
            return null
        }

        return state.lastRequest?.uri?.takeIf {
            it != state.refusedWriteBack &&
                state.lastRequest?.originChanged != true &&
                state.lastRequest?.originMissing != true &&
                WritableUri.canWrite(requireContext(), it)
        }
    }

    fun save(outFile: Uri?) {
        if (outFile == null) {
            SnackbarHelper.show(
                requireActivity(),
                R.string.toast_error_save_nofile,
                null,
                isIndefinite = true,
                isError = true,
            )

            return
        }

        if (state.saving != null) return

        state.saving = DocumentViewModel.Saving(state.currentEditPayload)
        documentLoader.save(requireLastDocument(), outFile, state.currentEditPayload)
    }

    private fun unload() {
        // nothing left to save or to switch tabs on. the request and the file stay: they are what
        // the reopen offer raised over this works from
        state.lastDocument = null
        overview.close()

        // guarded like resetTabs below: a load can fail before there is a view to put right
        if (::actions.isInitialized) {
            actions.setActions(emptyList(), null)
        }

        resetTabs()
    }

    private fun resetTabs() {
        if (::tabLayout.isInitialized) {
            tabLayout.clearOnTabSelectedListeners()
            tabLayout.removeAllTabs()
            tabRow.visibility = View.GONE
        }

        state.lastSelectedTab = -1
    }

    /** Rebuilds document actions whenever a document loads or its display settings change. */
    private fun prepareActions(document: LoadedDocument) {
        // whether editing is on offer is the core's answer, not a list of formats kept here: it
        // knows which of the documents it renders it can also write back, which is why neither the
        // legacy binary formats nor the spreadsheets of issue #442 need naming
        val edit =
            when (document.editing) {
                EditingKind.NONE -> null
                // shown dimmed rather than hidden, so the reader learns why it does not edit
                EditingKind.ENCRYPTED ->
                    DocumentActions.Action(
                        DocumentActions.ACTION_EDIT_ENCRYPTED,
                        R.string.menu_edit,
                        R.drawable.ic_edit,
                        dimmed = true,
                    )
                // the same icon as below: one button, and the label is what separates them
                EditingKind.ANNOTATION ->
                    DocumentActions.Action(
                        DocumentActions.ACTION_EDIT,
                        R.string.menu_annotate,
                        R.drawable.ic_edit,
                    )
                else ->
                    DocumentActions.Action(
                        DocumentActions.ACTION_EDIT,
                        R.string.menu_edit,
                        R.drawable.ic_edit,
                    )
            }

        val context = requireContext()
        val night = NightModeSetting.isNight(context)

        // only while the app is dark: below that the webview darkens nothing whatever it is
        // allowed. it is remembered for the kind, not for the file, so it names the kind
        val keepLight =
            if (!night) null
            else
                DocumentActions.Action(
                    DocumentActions.ACTION_DOCUMENT_DARKENING,
                    when (DocumentDarkening.kindOf(document.file.mimeType)) {
                        DocumentDarkening.Kind.PDF -> R.string.menu_pdfs_light
                        DocumentDarkening.Kind.IMAGE -> R.string.menu_images_light
                        DocumentDarkening.Kind.DOCUMENT -> R.string.menu_documents_light
                    },
                    R.drawable.ic_invert_colors,
                    checked = !DocumentDarkening.isAllowed(context, document.file.mimeType),
                )

        // odrcore applies them to a text document and nothing else, so anywhere else the switch
        // would render the document again to show nothing new - see PaginationSetting.affects. a
        // page on its own has no borders to show
        val pageBorders =
            if (!PaginationSetting.affects(document.file.mimeType) || document.singlePage) null
            else
                DocumentActions.Action(
                    DocumentActions.ACTION_PAGE_MARGINS,
                    R.string.menu_page_borders,
                    R.drawable.ic_menu_book,
                    checked = PaginationSetting.isEnabled(context),
                )

        // a column of pages turned sideways instead, as a book or a score is read
        val pageByPage =
            if (!PageByPageSetting.affects(document.file.mimeType)) null
            else
                DocumentActions.Action(
                    DocumentActions.ACTION_PAGE_BY_PAGE,
                    R.string.menu_page_by_page,
                    R.drawable.ic_menu_book,
                    checked = PageByPageSetting.isEnabled(context, document.file.mimeType),
                )

        // lite's pass and foss's sponsors; pro has paid. during the trial it is one label that
        // counts the days left, as on ios
        val mainActivity = requireActivity() as MainActivity
        val trialDays = mainActivity.trialDaysLeft()
        val support =
            if (!mainActivity.offersSupport()) null
            else
                DocumentActions.Action(
                    DocumentActions.ACTION_SUPPORT,
                    if (trialDays != null) R.string.trial_row else R.string.menu_support,
                    R.drawable.ic_favorite,
                    text =
                        trialDays?.let {
                            resources.getQuantityString(R.plurals.trial_counter, it, it)
                        },
                )

        val menu =
            DocumentActions.Menu(
                file =
                    listOf(
                        DocumentActions.Action(
                            DocumentActions.ACTION_SHARE,
                            R.string.menu_share,
                            R.drawable.ic_share,
                        ),
                        DocumentActions.Action(
                            DocumentActions.ACTION_PRINT,
                            R.string.menu_cloud_print,
                            R.drawable.ic_print,
                        ),
                        DocumentActions.Action(
                            DocumentActions.ACTION_OPEN_WITH,
                            R.string.menu_open_with,
                            R.drawable.ic_open_in_new,
                        ),
                        DocumentActions.Action(
                            DocumentActions.ACTION_SAVE,
                            R.string.action_edit_save,
                            R.drawable.ic_save,
                        ),
                    ),
                reading =
                    listOfNotNull(
                        // a wide window has the sheets as tabs already
                        OverviewController.kindOf(document)
                            ?.takeUnless {
                                it == OverviewController.Kind.SHEETS && isWide
                            }
                            ?.let {
                                DocumentActions.Action(
                                    DocumentActions.ACTION_OVERVIEW,
                                    it.label,
                                    R.drawable.ic_pages,
                                )
                            },
                        if (!document.hasText) null
                        else
                            DocumentActions.Action(
                                DocumentActions.ACTION_TTS,
                                R.string.menu_tts,
                                R.drawable.ic_volume_up,
                            ),
                        if (!isPresentation(document)) null
                        else
                            DocumentActions.Action(
                                DocumentActions.ACTION_PRESENT,
                                R.string.menu_present,
                                R.drawable.ic_slideshow,
                            ),
                        DocumentActions.Action(
                            DocumentActions.ACTION_OPEN_ANOTHER,
                            R.string.open_another,
                            R.drawable.ic_folder_open,
                        ),
                        DocumentActions.Action(
                            DocumentActions.ACTION_FULLSCREEN,
                            R.string.menu_fullscreen,
                            R.drawable.ic_fullscreen,
                        ),
                    ),
                look =
                    listOfNotNull(
                        DocumentActions.Action(
                            DocumentActions.ACTION_NIGHT_MODE,
                            R.string.menu_night_mode,
                            R.drawable.ic_lightbulb,
                            checked = night,
                        ),
                        pageBorders,
                        pageByPage,
                        keepLight,
                    ),
                support = support,
                textScale = pageView?.textScale,
            )
        offeredTextScale = menu.textScale != null

        // Edit above Search, not below it: Search is offered for every document and Edit is not,
        // so this is the order that keeps the button nearest the thumb the same one throughout
        actions.setActions(
            listOfNotNull(
                edit,
                DocumentActions.Action(
                    DocumentActions.ACTION_SEARCH,
                    R.string.menu_search,
                    R.drawable.ic_search,
                ),
            ),
            menu,
        )
    }

    private fun isPresentation(document: LoadedDocument): Boolean {
        val fileType = document.file.mimeType?.let { Odr.fileTypeByMimetype(it) } ?: return false

        return Odr.documentTypeByFileType(fileType) == DocumentType.PRESENTATION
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
        startSession(document)
        followOpenDocument(document)

        val activity = requireActivity()
        val file = document.file

        // before the page is put in below, so it is drawn the way it is going to stay
        applyDarkening(file)

        // the mode it is meant to be in, which a save carries over to the written document
        pageView?.setEditing(document.editing, document.request.editable)
        showEditingTools(document, document.request.editable)

        analyticsManager.setCurrentScreen(activity, file.mimeType ?: UNKNOWN_FILE_TYPE)

        // clears lastSelectedTab, so what renderAgain put aside is read after it
        resetTabs()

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
            isFollowingPage = true
            addTabs(titles)
            tabLayout.getTabAt(sheet)?.select()
            isFollowingPage = false
            loadData(ReadingPosition.urlAt(document.partUris[0].toString(), sheet))
            reportSheetCut(document, sheet)
        } else if (pages > 1) {
            addTabs(titles)

            tabLayout.getTabAt(restored?.tab?.coerceIn(0, pages - 1) ?: 0)?.select()
        } else if (pages == 1) {
            // the page named in the hash too, so that a slide show does not start by turning pages
            loadData(ReadingPosition.urlAt(document.partUris[0].toString(), restored?.page))

            // with tabs it is the tab listener that says this
            reportSheetCut(document, 0)
        }

        prepareActions(document)

        // the escape hatch for a file we show rather than read: an image, an archive listing.
        // the core's answer, not the mime type: a markdown file is read as prose while its bytes
        // are still named text/plain
        if (!document.readsAsDocument) {
            offerReopen(activity, R.string.toast_hint_unsupported_file, false)
        }

        dismissProgress()

        state.endLoadIdling()

        // only a fresh open counts - reloadUri, the webview and the reload after a save reach here
        // with none pending. the ask itself waits for the document to be closed again, where
        // nothing is pending
        if (load?.fresh == true) {
            state.documentSignature = null

            ReviewInvitation.recordDocumentOpen(activity)
            (activity as? MainActivity)?.onDocumentShown(this)

            takePicture(document)
            offerKeptEdits(document)
        } else if (load != null) {
            (activity as? MainActivity)?.onDocumentReopened(
                this,
                edit = load.edit,
                saysChanged = load.saysChanged && document.request.originChanged,
                saysGone = load.saysGone,
            )
        }
    }

    /**
     * The home screen's picture of [document], where the file carries none: its first screen, a
     * moment after it is up. None of a password-protected one.
     */
    private fun takePicture(document: LoadedDocument) {
        val request = document.request
        if (!request.persistentUri || request.password != null || !document.readsAsDocument) {
            return
        }

        val context = requireContext().applicationContext
        val page = pageView ?: return
        page.postDelayed(
            {
                if (
                    !isResumed ||
                        !page.isAttachedToWindow ||
                        state.lastDocument !== document ||
                        page.width == 0 ||
                        page.height == 0
                ) {
                    return@postDelayed
                }

                // a page's shape, from the top of the screen, copied from what the window shows
                val height = minOf(page.height, page.width * PICTURE_HEIGHT / PICTURE_WIDTH)
                val corner = IntArray(2).also { page.getLocationInWindow(it) }
                val bitmap = Bitmap.createBitmap(page.width, height, Bitmap.Config.ARGB_8888)
                // the window can lose its surface between the check and the copy
                try {
                    PixelCopy.request(
                        requireActivity().window,
                        Rect(corner[0], corner[1], corner[0] + page.width, corner[1] + height),
                        bitmap,
                        { result ->
                            if (result != PixelCopy.SUCCESS) {
                                return@request
                            }

                            Thread {
                                DocumentThumbnails.storeTaken(
                                    context,
                                    DocumentLoader.readableUri(request.uri),
                                    bitmap,
                                )
                            }
                                .start()
                        },
                        page.handler,
                    )
                } catch (e: IllegalArgumentException) {
                    // no picture this time; the next open takes one
                }
            },
            PICTURE_DELAY_MILLIS,
        )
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
            error is FileNotFoundException ->
                offerReopen(activity, R.string.toast_error_find_file, true)
            error is OutOfMemoryError ->
                offerReopen(activity, R.string.toast_error_out_of_memory, true)
            error is CoreLoader.NetworkDenied -> {
                state.endLoadIdling()
                giveUp(activity)

                offerNetworkPermission(activity)

                return
            }
            // unreadable, or named and still not openable
            else -> {
                // nothing is ever going to be shown for this file, so drop back to the
                // landing screen and let the dialog come up over that
                state.endLoadIdling()
                giveUp(activity)

                offerContact(activity)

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

        offerContact(activity)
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
            offerReopen(activity, R.string.toast_error_cannot_decrypt, true)
            giveUp(activity)

            state.endLoadIdling()

            return
        }

        askForPassword(activity, request, file)

        // after show(), so espresso does not go idle until the dialog is on screen
        state.endLoadIdling()
    }

    private fun askForPassword(activity: Activity, request: DocumentRequest, file: IdentifiedFile) {
        askForPassword = null

        val builder = AlertDialog.Builder(activity)
        builder.setTitle(R.string.toast_error_password_protected)

        val input = EditText(activity)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        builder.setView(input)

        builder.setPositiveButton(getString(android.R.string.ok)) { dialog, _ ->
            // A password continues the original open, including its review count and position.
            val load = state.pending ?: return@setPositiveButton
            if (!isAdded || load.request !== request) return@setPositiveButton
            request.password = input.text.toString()

            // close dialog before progress is shown again
            dialog.dismiss()

            // the file is already in the cache - only the key to it was missing
            beforeLoad(load)
            documentLoader.reload(request, file, restorePosition = true)
        }
        builder.setNegativeButton(getString(android.R.string.cancel)) { dialog, _ ->
            dialog.cancel()
        }
        builder.setOnCancelListener {
            if (isAdded && state.pending?.request === request) {
                askForPassword = { askForPassword(requireActivity(), request, file) }
            }
        }
        builder.show()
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

        offerReopen(activity, R.string.toast_error_illegal_file_reopen, true)
        giveUp(activity)

        state.endLoadIdling()
    }

    /** It is our copy of the edits that cannot be shown, and not the file of the user. */
    private fun sayCheckpointGone(activity: Activity) {
        val open = OpenDocuments.byId(activity, state.openId)
        if (open != null) {
            // the document itself may still be fine, and says that its edits are gone
            open.checkpoint = null
            open.hasLostEdits = true
            reopen(open)

            return
        }

        giveUp(activity)
        SnackbarHelper.show(
            activity,
            R.string.checkpoint_gone,
            null,
            isIndefinite = true,
            isError = true,
        )
    }

    override fun onSaveSuccess(
        document: LoadedDocument,
        target: Uri,
        saved: Origin,
        complete: Boolean,
    ) {
        val payload = state.saving?.payload
        if (document !== state.lastDocument || isReplaced(document.request)) {
            endSaving()
            return
        }

        state.currentEditPayload = null

        SnackbarHelper.show(
            requireActivity(),
            if (complete) R.string.toast_edit_status_saved else R.string.edits_dropped,
            null,
            isIndefinite = !complete,
            isError = !complete,
        )
        keepsMessage = true

        // nothing is typed while the written document takes the place of the page
        showProgress()
        handler.post { goOnWithSaved(document, target, saved, payload) }
    }

    /** [payload] was saved. What the page has beyond that was typed meanwhile. */
    private fun goOnWithSaved(
        document: LoadedDocument,
        target: Uri,
        saved: Origin,
        payload: String?,
    ) {
        val page = pageView
        val isReplaced = {
            !isAdded ||
                page !== pageView ||
                document !== state.lastDocument ||
                isReplaced(document.request)
        }
        if (isReplaced()) {
            endSaving()
            return
        }

        // a stale one has nothing but what was saved
        if (page == null || !page.isAlive || isStale) {
            showSaved(document, target)
            return
        }

        page.requestEditsToKeep(document.editing, evenIfBusy = true) { edits ->
            when {
                isReplaced() -> endSaving()
                edits == payload -> showSaved(document, target)
                edits == null -> stayUnsaved()
                // undone meanwhile, unless the page lost what was saved
                Autosave.isEmpty(edits) && (payload == null || state.editsDirty) ->
                    showSaved(document, target)
                else -> keepLaterEdits(document, target, saved, edits)
            }
        }
    }

    /** The page may have later edits that nothing else has. They are tried again. */
    private fun stayUnsaved() {
        keepsMessage = false
        dismissProgress()
        autosave.onEdited()
        endSaving()
    }

    /** The written document, in the mode the user left the old one in. */
    private fun showSaved(document: LoadedDocument, target: Uri) {
        endSession()
        followSave(target, checkpoint = null)
        (activity as? MainActivity)?.onSavedTo(this, target)
        loadUri(
            target,
            PersistedUriPermissions.isRetained(requireContext(), target),
            requireLastRequest().editable,
            freshOpen = false,
            // written with the password it was opened with
            password = document.request.password,
        )
        endSaving()
    }

    /** [edits] go on as the unsaved edits of the document as it was [saved] to [target]. */
    private fun keepLaterEdits(
        document: LoadedDocument,
        target: Uri,
        saved: Origin,
        edits: String,
    ) {
        val context = requireContext()
        val request =
            DocumentRequest(target, PersistedUriPermissions.isRetained(context, target)).apply {
                password = document.request.password
                editable = document.request.editable
            }
        val session = Checkpoints.Session(origin = saved)
        Checkpoints.keep(
            context,
            session,
            document.with(request),
            edits,
            currentPosition(),
            crashManager,
        ) {
            if (!isAdded || document !== state.lastDocument) {
                endSaving()
                return@keep
            }

            val kept = CheckpointStore.of(context).read(session.id)
            if (it.error != null || kept == null) {
                // the page goes on under the session it had
                Checkpoints.delete(context, session)
                stayUnsaved()

                return@keep
            }

            endSession()
            followSave(target, checkpoint = kept.id)
            (activity as? MainActivity)?.onSavedTo(this, target)
            restore(kept, request, restored = false)
            endSaving()
        }
    }

    override fun onSaveError(document: LoadedDocument, target: Uri?) {
        target?.let { (activity as? MainActivity)?.onSaveFailed(it) }
        if (target != null && target == document.request.uri) {
            state.refusedWriteBack = target
        }

        // said over another document too: nothing else tells that the edits were not written
        if (document === state.lastDocument && !isReplaced(document.request)) {
            state.currentEditPayload = null
        }

        SnackbarHelper.show(
            requireActivity(),
            R.string.toast_error_save_failed,
            null,
            isIndefinite = true,
            isError = true,
        )
        // another document would take the message away
        endSaving(isOver = false)
    }

    /**
     * Closes a failed document while retaining its error message. Password prompts keep the
     * document open.
     */
    private fun giveUp(activity: Activity) {
        (activity as MainActivity).closeFailedDocument(this)
    }

    /**
     * Explains that the app is denied a socket, as GrapheneOS does without the Network permission,
     * and offers the app's settings to grant it.
     */
    private fun offerNetworkPermission(activity: Activity) {
        analyticsManager.report("network_permission_offer")

        // strings off the activity: giveUp() already detached this fragment
        val dialog =
            AlertDialog.Builder(activity)
                .setTitle(R.string.dialog_network_denied_title)
                .setMessage(R.string.dialog_network_denied)
                .setPositiveButton(R.string.dialog_network_denied_settings) { _, _ ->
                    val intent =
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", activity.packageName, null),
                        )

                    activity.startActivity(intent)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        (activity as? MainActivity)?.holdTrialScreens(dialog)
    }

    private fun offerContact(activity: Activity) {
        analyticsManager.report("contact_offer")

        // its own content view rather than setMessage plus the builder's buttons - see
        // dialog_broken_file.xml. strings off the activity: giveUp() already detached this
        // fragment, and its own getString() would throw
        val builder = MaterialAlertDialogBuilder(activity)
        val view = LayoutInflater.from(builder.context).inflate(R.layout.dialog_broken_file, null)

        val dialog = builder.setTitle(R.string.dialog_broken_file_title).setView(view).show()
        (activity as? MainActivity)?.holdTrialScreens(dialog)

        view.findViewById<View>(R.id.dialog_broken_file_contact).setOnClickListener {
            contactSupport(activity)

            dialog.dismiss()
        }
        view.findViewById<View>(R.id.dialog_broken_file_ok).setOnClickListener {
            dialog.dismiss()
        }

        // the address is clickable too, through the same guarded launch as the button rather
        // than autoLink - TextView's own mailto handler throws where there is no mail app.
        // a translation that dropped the address just leaves the message as plain text
        val message = view.findViewById<TextView>(R.id.dialog_broken_file_message)
        val address = activity.getString(R.string.support_email)
        val text = SpannableString(message.text)
        val start = text.indexOf(address)
        if (start >= 0) {
            text.setSpan(
                object : ClickableSpan() {
                    override fun onClick(widget: View) {
                        contactSupport(activity)

                        dialog.dismiss()
                    }
                },
                start,
                start + address.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )

            message.text = text
            message.movementMethod = LinkMovementMethod.getInstance()
        }
    }

    private fun contactSupport(activity: Activity) {
        val intent =
            Intent(
                Intent.ACTION_SENDTO,
                "mailto:${activity.getString(R.string.support_email)}".toUri(),
            )
        intent.putExtra(Intent.EXTRA_SUBJECT, activity.getString(R.string.app_title))

        try {
            activity.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            // no mail app - the address is in the dialog either way, so say nothing more
            crashManager.log(e)
        }
    }

    private fun offerReopen(activity: Activity, description: Int, isIndefinite: Boolean) {
        // taken here rather than when the button is tapped: the bar is about the document that
        // raised it, and it outlives the fragment on its way over the landing screen
        val request = requireLastRequest()
        val file = state.lastFile

        analyticsManager.report(
            "reopen_offer",
            AnalyticsConstants.PARAM_CONTENT_TYPE,
            file?.mimeType,
            AnalyticsConstants.PARAM_CONTENT,
            request.uri,
        )

        SnackbarHelper.show(
            activity,
            description,
            { doReopen(activity, request, file, share = false) },
            isIndefinite = isIndefinite,
            isError = false,
        )
    }

    /**
     * Names what the sheet on screen leaves out. Nothing is offered beyond the numbers: the budget
     * is what the WebView can hold, not a preference.
     */
    private fun reportSheetCut(document: LoadedDocument, part: Int) {
        val cut = document.partCuts.getOrNull(part)

        if (cut == null) {
            if (sheetCutReported) {
                sheetCutReported = false

                SnackbarHelper.dismiss(requireActivity())
            }

            return
        }

        SnackbarHelper.show(
            requireActivity(),
            describeSheetCut(cut),
            null,
            isIndefinite = false,
            isError = false,
        )

        sheetCutReported = true
    }

    private fun describeSheetCut(cut: SheetCut): String {
        val numbers = NumberFormat.getIntegerInstance()

        return when {
            cut.rowsWereCut && cut.columnsWereCut ->
                getString(
                    R.string.toast_hint_sheet_cut_rows_and_columns,
                    numbers.format(cut.renderedRows),
                    numbers.format(cut.contentRows),
                    numbers.format(cut.renderedColumns),
                    numbers.format(cut.contentColumns),
                )
            cut.columnsWereCut ->
                getString(
                    R.string.toast_hint_sheet_cut_columns,
                    numbers.format(cut.renderedColumns),
                    numbers.format(cut.contentColumns),
                )
            else ->
                getString(
                    R.string.toast_hint_sheet_cut_rows,
                    numbers.format(cut.renderedRows),
                    numbers.format(cut.contentRows),
                )
        }
    }

    fun openWith(activity: Activity) {
        doReopen(activity, requireLastRequest(), state.lastFile, share = false)
    }

    fun share(activity: Activity) {
        doReopen(activity, requireLastRequest(), state.lastFile, share = true)
    }

    private fun doReopen(
        activity: Activity,
        request: DocumentRequest,
        file: IdentifiedFile?,
        share: Boolean,
    ) {
        // nothing was read whole, so there is no copy of ours to hand on
        if (file == null) {
            startReopen(activity, request.uri, null, true, share)

            return
        }

        // having a file is having read it whole: what is handed on is our copy, under a name the
        // receiving app can make sense of
        documentLoader.copyForHandover(file) { handoverUri ->
            // the reopen bar outlives the fragment, and the copy outlives the tap
            if (activity.isFinishing || activity.isDestroyed) {
                return@copyForHandover
            }

            startReopen(activity, handoverUri ?: request.uri, file.mimeType, true, share)
        }
    }

    private fun startReopen(
        activity: Activity,
        reopenUri: Uri,
        fileType: String?,
        grantPermission: Boolean,
        share: Boolean,
    ) {
        val intent = Intent()

        intent.action = if (share) Intent.ACTION_SEND else Intent.ACTION_VIEW

        if (fileType != null) {
            intent.setDataAndType(reopenUri, fileType)
        } else {
            intent.data = reopenUri
        }

        if (share) {
            intent.putExtra(Intent.EXTRA_STREAM, reopenUri)
        }

        if (grantPermission) {
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        val logPrefix = if (share) "share" else "reopen"

        val chooserIntent =
            Intent.createChooser(intent, activity.getString(R.string.reopen_chooser_title))

        try {
            activity.startActivity(chooserIntent)

            analyticsManager.report(
                logPrefix + "_success",
                AnalyticsConstants.PARAM_CONTENT_TYPE,
                fileType,
            )
        } catch (e: Throwable) {
            crashManager.log(e)

            analyticsManager.report(
                logPrefix + "_failed",
                AnalyticsConstants.PARAM_CONTENT_TYPE,
                fileType,
            )

            if (grantPermission) {
                // if we're trying to reopen the originalUri, the provider might decline the request
                startReopen(activity, reopenUri, fileType, false, share)
            }
        }
    }

    /** Each half waits for a document of its own. */
    private val progressTag: String
        get() = ProgressDialogFragment.FRAGMENT_TAG + tag

    private fun showProgress() {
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

    private fun dismissProgress() {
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

    private val tabSelectedListener =
        object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                val lastDocument = requireLastDocument()

                if (lastDocument.wholeWorkbook) {
                    if (!isFollowingPage && state.lastSelectedTab != tab.position) {
                        state.lastSelectedTab = tab.position
                        pageView?.showSheet(tab.position)
                        // an edit can have moved the sheet, its name is the same
                        reportSheetCut(lastDocument, lastDocument.partTitles.indexOf(tab.text))
                    }

                    return
                }

                // an edited document must not switch away from the page being edited,
                // so the previous tab is re-selected instead
                if (lastDocument.request.editable && state.lastSelectedTab >= 0) {
                    // reselecting from inside onTabSelected() does not take effect
                    tabLayout.postDelayed(
                        { tabLayout.getTabAt(state.lastSelectedTab)?.select() },
                        1,
                    )

                    return
                }

                // in every mode, so restoreTabs() puts the indicator back on the page
                // the user was looking at after the view is recreated
                state.lastSelectedTab = tab.position

                loadData(lastDocument.partUris[tab.position].toString())

                reportSheetCut(lastDocument, tab.position)
            }

            override fun onTabUnselected(tab: TabLayout.Tab) {}

            override fun onTabReselected(tab: TabLayout.Tab) {
                if (!isFollowingPage && editsSheets()) {
                    showSheetMenu(tab)
                }
            }
        }

    private fun loadData(url: String) {
        if (hasTools) {
            editingTools.onNewPage()
        }
        pageView?.loadUrl(url)
    }

    private fun requireLastRequest(): DocumentRequest =
        checkNotNull(state.lastRequest) { "nothing was loaded yet" }

    private fun requireLastDocument(): LoadedDocument =
        checkNotNull(state.lastDocument) { "no document is open" }

    /** Our copy of the open document, which tells it from any other. */
    val cacheUri: Uri?
        get() = state.lastDocument?.file?.cacheUri

    @get:VisibleForTesting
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

        page.requestEditsToKeep(document.editing, evenIfBusy = true) { edits ->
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
        signatureDialog?.dismiss()
        signatureDialog = null
        commentDialog?.dismiss()
        commentDialog = null
        if (::overview.isInitialized) {
            overview.close()
        }

        // the row outlives this view, and closing a document ends no edit mode here
        if (::editingTools.isInitialized && editingTools.listener === editingToolsListener) {
            editingTools.hide()
            editingTools.listener = null
        }

        if (::documentLoader.isInitialized) {
            documentLoader.listener = null
        }

        // no callback is coming, except on a configuration change - there the recreated
        // fragment inherits both the listener and the view model
        if (!requireActivity().isChangingConfigurations) {
            state.endLoadIdling()
            endSaving(isOver = false)
            dismissProgress()
            leaveWithWindow()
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
            autosave.destroy(it)
        }
    }

    private companion object {
        /** The documents that are drawings, their templates too. */
        const val DRAWING_TYPE = "application/vnd.oasis.opendocument.graphics"

        const val SHEET_LEFT = 1
        const val SHEET_RIGHT = 2
        const val SHEET_DELETE = 3

        const val COMMENTS = "comments"
        const val COMMENT_AUTHOR = "author"

        /** The shape of the home screen's picture of a document, and how long it waits for it. */
        const val PICTURE_WIDTH = 3
        const val PICTURE_HEIGHT = 4
        const val PICTURE_DELAY_MILLIS = 1500L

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
