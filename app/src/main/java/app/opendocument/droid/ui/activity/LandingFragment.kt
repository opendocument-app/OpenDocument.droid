package app.opendocument.droid.ui.activity

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.appcompat.widget.PopupMenu
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.opendocument.droid.R
import app.opendocument.droid.background.OpenDocuments
import app.opendocument.droid.background.RecentDocumentList
import app.opendocument.droid.nonfree.AnalyticsConstants
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.ui.OpenDocumentsSheet
import app.opendocument.droid.ui.SnackbarHelper
import app.opendocument.droid.ui.widget.LandingAdapter
import app.opendocument.droid.ui.widget.LandingItem
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton

/**
 * The screen the app opens on: New document and the documents the user was last working on, as a
 * grid of pictures. The favorites lead; a search filters them all by name.
 */
class LandingFragment : Fragment(), LandingAdapter.Listener {

    // ViewModelProvider rather than the by viewModels() delegate, which lives in fragment-ktx -
    // this project sticks to the non-ktx androidx artifacts. same as DocumentFragment.
    private lateinit var viewModel: LandingViewModel

    private lateinit var adapter: LandingAdapter
    private lateinit var search: EditText

    private var lastState: LandingViewModel.State? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.fragment_landing, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        viewModel = ViewModelProvider(this)[LandingViewModel::class.java]

        adapter = LandingAdapter(this)

        val columns = maxOf(MIN_COLUMNS, resources.configuration.screenWidthDp / COLUMN_DP)
        val grid = GridLayoutManager(requireContext(), columns)
        grid.spanSizeLookup =
            object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int =
                    if (adapter.isFullWidth(position)) columns else 1
            }

        val list: RecyclerView = view.findViewById(R.id.landing_list)
        list.layoutManager = grid
        list.adapter = adapter

        val fab: ExtendedFloatingActionButton = view.findViewById(R.id.landing_open_fab)
        fab.setOnClickListener {
            mainActivity.analyticsManager.report("fab_open")

            mainActivity.findDocument()
        }
        // shrinks to its icon while the grid scrolls down, so it covers less of it
        list.addOnScrollListener(
            object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (dy > 0) fab.shrink() else if (dy < 0) fab.extend()
                }
            }
        )

        view.findViewById<View>(R.id.landing_settings).setOnClickListener {
            mainActivity.analyticsManager.report("settings_opened")

            mainActivity.showSettings()
        }

        search = view.findViewById(R.id.landing_search)
        search.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit

                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit

                override fun afterTextChanged(s: Editable?) {
                    lastState?.let { render(it) }
                }
            }
        )

        viewModel.state.observe(viewLifecycleOwner) { state -> render(state) }
    }

    override fun onResume() {
        super.onResume()

        // a document may have been opened from another app while we were in the background, and a
        // grant may have been revoked or an sd card pulled - so this is a reload, not a refresh
        viewModel.reload()
    }

    /**
     * Refreshes recents when MainActivity reveals this fragment; hiding it does not stop its
     * lifecycle.
     */
    fun setLandingVisible(visible: Boolean) {
        // MainActivity can swap the containers before the view exists, on a launch that goes
        // straight into a document; onViewCreated reloads anyway once it gets there
        if (!::viewModel.isInitialized) {
            return
        }

        if (visible) {
            viewModel.reload()
        }
    }

    /** Re-renders what the screen does not own: the trial's days, and New's lock. */
    fun refresh() {
        if (!::viewModel.isInitialized) {
            return
        }

        viewModel.refresh()
    }

    private fun render(state: LandingViewModel.State) {
        lastState = state

        search.visibility = if (state.documents.isEmpty()) View.GONE else View.VISIBLE

        // Removing the last match can also remove the search field. A hidden filter would
        // leave the reader with "No match" and no way to get back to New.
        if (state.documents.isEmpty() && search.text.isNotEmpty()) {
            search.text.clear()
            return // the text watcher renders the unfiltered list
        }

        val query = search.text.toString().trim()
        val documents =
            state.documents
                .filter { query.isEmpty() || it.filename.contains(query, ignoreCase = true) }
                .filter { OpenDocuments.find(requireContext(), Uri.parse(it.uri)) == null }
                .sortedByDescending { it.favorite }
        val items = ArrayList<LandingItem>()
        val open =
            OpenDocuments.all(requireContext())
                .filter { query.isEmpty() || it.file.filename.contains(query, ignoreCase = true) }
                .sortedByDescending { it.seen }

        if (query.isEmpty()) {
            // pro's, as the strip's tools are: marked during the trial, dimmed after it
            val locked = !Features.advancedEditing
            items.add(
                LandingItem.New(
                    proDot = locked || mainActivity.trialDaysLeft() != null,
                    locked = locked,
                )
            )
        }

        for (document in open) {
            val favorite = state.documents.any { it.favorite && it.uri == document.uri.toString() }
            items.add(
                OpenDocumentsSheet.itemOf(
                    mainActivity,
                    document,
                    closable = false,
                    time = getString(R.string.open_document_state),
                    favorite = favorite,
                )
            )
        }
        if (open.isNotEmpty() && documents.isNotEmpty()) {
            items.add(LandingItem.RowEnd)
        }

        for ((index, document) in documents.withIndex()) {
            // the rest start on a row of their own, under the favorites
            if (index > 0 && documents[index - 1].favorite && !document.favorite) {
                items.add(LandingItem.RowEnd)
            }

            items.add(
                LandingItem.Document(
                    document.filename,
                    Uri.parse(document.uri),
                    lastOpenedLabel(document.lastOpenedAt),
                    document.fileType,
                    document.favorite,
                    state.pictures[document.uri],
                )
            )
        }

        when {
            query.isNotEmpty() && documents.isEmpty() && open.isEmpty() ->
                items.add(LandingItem.NoMatch)
            state.documents.isEmpty() && open.isEmpty() -> items.add(LandingItem.Intro)
        }

        // lite's pass, or foss's sponsors; the same row counts the trial's days while it runs.
        // asked here rather than carried in the state: what billing knows lives on the activity
        if (query.isEmpty() && mainActivity.offersSupport()) {
            val trialDays = mainActivity.trialDaysLeft()
            items.add(
                LandingItem.Action(
                    LandingItem.ACTION_SUPPORT,
                    if (trialDays != null) R.string.trial_row else R.string.menu_support,
                    R.drawable.ic_favorite,
                    trialDays?.let {
                        resources.getQuantityString(R.plurals.trial_days_left, it, it)
                    },
                )
            )
        }

        adapter.submitList(items)
    }

    /** "2 hours ago", or nothing at all for entries written before this was recorded. */
    private fun lastOpenedLabel(lastOpenedAt: Long): String? {
        if (lastOpenedAt <= 0) {
            return null
        }

        return DateUtils.getRelativeTimeSpanString(
                lastOpenedAt,
                System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS,
            )
            .toString()
    }

    override fun onNewClicked() {
        mainActivity.analyticsManager.report("landing_new")

        mainActivity.offerNewDocument()
    }

    override fun onDocumentClicked(document: LandingItem.Document) {
        mainActivity.analyticsManager.report(
            AnalyticsConstants.EVENT_SELECT_CONTENT,
            AnalyticsConstants.PARAM_CONTENT_TYPE,
            "recent",
        )

        val open = document.open
        if (open != null) mainActivity.showOpenDocument(open)
        else mainActivity.loadUri(document.uri)
    }

    /** The menu under the full name: the star, sharing, and taking the tile away. */
    override fun onDocumentHeld(document: LandingItem.Document, anchor: View) {
        val menu = PopupMenu(requireContext(), anchor)
        menu.menu.add(document.filename).isEnabled = false
        if (document.open != null) {
            menu.menu.add(0, MENU_CLOSE, 0, R.string.close_document)
        }
        val isRecent = lastState?.documents?.any { it.uri == document.uri.toString() } == true
        menu.menu.add(
            0,
            MENU_FAVORITE,
            0,
            if (document.favorite) R.string.landing_unfavorite else R.string.landing_favorite,
        )
        menu.menu.add(0, MENU_SHARE, 0, R.string.landing_share)
        menu.menu.add(0, MENU_REMOVE, 0, R.string.landing_remove)
        menu.menu.findItem(MENU_FAVORITE).isVisible = isRecent
        menu.menu.findItem(MENU_REMOVE).isVisible = isRecent && document.open == null
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_CLOSE -> document.open?.let { mainActivity.closeOpenDocument(it) }
                MENU_FAVORITE -> {
                    mainActivity.analyticsManager.report(
                        if (document.favorite) "recent_unfavorite" else "recent_favorite"
                    )
                    viewModel.setFavorite(document.uri, !document.favorite)
                }
                MENU_SHARE -> share(document)
                MENU_REMOVE -> removeWithUndo(document)
            }
            true
        }
        menu.show()
    }

    private fun share(document: LandingItem.Document) {
        mainActivity.analyticsManager.report("recent_shared")

        val intent =
            Intent(Intent.ACTION_SEND)
                .setType(requireContext().contentResolver.getType(document.uri) ?: "*/*")
                .putExtra(Intent.EXTRA_STREAM, document.uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        startActivity(Intent.createChooser(intent, null))
    }

    private fun removeWithUndo(document: LandingItem.Document) {
        val documents = lastState?.documents ?: return
        val uri = document.uri.toString()
        val index = documents.indexOfFirst { it.uri == uri }
        val entry: RecentDocumentList.Entry = documents.getOrNull(index) ?: return

        mainActivity.analyticsManager.report("recent_removed")

        viewModel.removeRecentDocument(document.uri)

        // its grant and its picture are kept for the undo; the next launch prunes both
        SnackbarHelper.show(
            requireActivity(),
            R.string.landing_recent_removed,
            R.string.landing_undo,
            { viewModel.restoreRecentDocument(entry, index) },
            isIndefinite = false,
            isError = false,
        )
    }

    override fun onActionClicked(action: Int) {
        if (action == LandingItem.ACTION_SUPPORT) {
            mainActivity.analyticsManager.report("landing_support")

            mainActivity.offerSupport()
        }
    }

    override fun onOpenClicked() {
        mainActivity.analyticsManager.report("landing_open")

        mainActivity.findDocument()
    }

    private val mainActivity: MainActivity
        get() = requireActivity() as MainActivity

    companion object {
        const val FRAGMENT_TAG: String = "landing_fragment"

        /** A phone's columns, and how wide a column gets before a wider screen adds one. */
        private const val MIN_COLUMNS = 3
        private const val COLUMN_DP = 120

        private const val MENU_FAVORITE = 1
        private const val MENU_SHARE = 2
        private const val MENU_REMOVE = 3
        private const val MENU_CLOSE = 4
    }
}
