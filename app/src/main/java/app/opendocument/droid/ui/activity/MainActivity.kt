package app.opendocument.droid.ui.activity

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ActionMode
import android.view.KeyEvent
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import app.opendocument.core.FileType
import app.opendocument.core.Odr
import app.opendocument.droid.R
import app.opendocument.droid.document.DocumentThumbnails
import app.opendocument.droid.document.NewDocument
import app.opendocument.droid.library.Checkpoint
import app.opendocument.droid.library.Checkpoints
import app.opendocument.droid.library.OpenDocument
import app.opendocument.droid.library.OpenDocuments
import app.opendocument.droid.library.PersistedUriPermissions
import app.opendocument.droid.library.RecentDocumentsUtil
import app.opendocument.droid.nonfree.AnalyticsConstants
import app.opendocument.droid.nonfree.AnalyticsManager
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.settings.CatchAllSetting
import app.opendocument.droid.settings.NightModeSetting
import app.opendocument.droid.settings.WhatsNew
import app.opendocument.droid.ui.ActionModes
import app.opendocument.droid.ui.CheckpointOffers
import app.opendocument.droid.ui.DocumentCommands
import app.opendocument.droid.ui.NewDocumentSheet
import app.opendocument.droid.ui.OpenDocumentPicker
import app.opendocument.droid.ui.OpenDocumentSwitcher
import app.opendocument.droid.ui.OpenDocumentsBar
import app.opendocument.droid.ui.SaveRequests
import app.opendocument.droid.ui.ScreenMode
import app.opendocument.droid.ui.SnackbarHelper
import app.opendocument.droid.ui.UnsavedEditsDialog
import app.opendocument.droid.ui.document.DocumentHalves
import app.opendocument.droid.ui.document.OverviewBackCallback
import app.opendocument.droid.ui.support.LaunchPrompts
import app.opendocument.droid.ui.support.ProFeature
import app.opendocument.droid.ui.support.Store
import app.opendocument.droid.ui.support.SupportOffers
import app.opendocument.droid.ui.widget.DocumentAction
import app.opendocument.droid.ui.widget.DocumentActions
import app.opendocument.droid.ui.widget.DocumentTabs
import app.opendocument.droid.ui.widget.EditingTools

class MainActivity : AppCompatActivity(), OpenDocumentSwitcher.Host, DocumentActions.Listener {

    private lateinit var handler: Handler

    private lateinit var landingContainer: View
    private lateinit var documentContainer: View

    val halves = DocumentHalves(this)

    /** The document the bar, the buttons and the keys act on. */
    private val documentFragment: DocumentFragment?
        get() = halves.focused

    lateinit var switcher: OpenDocumentSwitcher
        private set

    private val followOpenDocuments: () -> Unit = { showOpenDocuments() }

    private val landingFragment: LandingFragment?
        get() =
            supportFragmentManager.findFragmentByTag(LandingFragment.FRAGMENT_TAG)
                as LandingFragment?

    private val settingsFragment: SettingsFragment?
        get() =
            supportFragmentManager.findFragmentByTag(SettingsFragment.FRAGMENT_TAG)
                as SettingsFragment?

    /** A new document goes into the edit mode once it is up. */
    private var editWhenShown = false

    // predictive back (default from targetSdk 36) delivers neither KEYCODE_BACK nor
    // onBackPressed(), so back is intercepted through the dispatcher
    private val backCallback =
        object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (settingsFragment != null && documentFragment == null) {
                    supportFragmentManager.popBackStack()

                    return
                }

                if (screen.isPresenting) {
                    leavePresenting()

                    return
                }

                if (screen.isFullscreen) {
                    leaveFullscreen()

                    return
                }

                if (
                    documentFragment != null && (!documentOpenedExternally || halves.other != null)
                ) {
                    analyticsManager.report("back_to_landing")

                    confirmLeavingEdits {
                        closeFocused()

                        // a document read and put down again: the best moment there is to ask, and
                        // the reason onLoadSuccess does not - that one lands on a document the user
                        // just asked for and is about to read
                        if (documentFragment == null) {
                            prompts.askForReviewIfEarned()
                        }
                    }

                    return
                }

                // an externally opened document leaves the app rather than the document, and
                // carries unsaved edits out just the same
                confirmLeavingEdits {
                    OpenDocuments.remove(this@MainActivity, documentFragment?.openId)

                    // the only moment a document opened from another app is put down again
                    if (!prompts.askForReviewOnLeaving(onDone = { leaveApp() })) {
                        leaveApp()
                    }
                }
            }
        }

    /** Falls through to the default back behavior, which closes the activity. */
    private fun leaveApp() {
        if (isFinishing || isDestroyed) {
            return
        }

        backCallback.isEnabled = false
        onBackPressedDispatcher.onBackPressed()
        backCallback.isEnabled = true
    }

    val actionModes = ActionModes(this)

    lateinit var crashManager: CrashManager
        private set

    lateinit var analyticsManager: AnalyticsManager
        private set

    private lateinit var store: Store

    val support: SupportOffers
        get() = store.offers

    lateinit var prompts: LaunchPrompts
        private set

    private lateinit var openDocumentsBar: OpenDocumentsBar
    private lateinit var screen: ScreenMode

    lateinit var checkpointOffers: CheckpointOffers
        private set

    lateinit var commands: DocumentCommands
        private set

    private var lastUri: Uri? = null
    private var loadOnStart: Uri? = null

    // back returns to the calling app for these, rather than to the landing screen
    private var documentOpenedExternally = false

    // set before we start an activity of our own, so coming back from it is not counted as
    // the user opening the app. saved, or a rotation under the picker resets it
    private var leftForOwnActivity = false

    private val openPicker =
        OpenDocumentPicker(this) { uri ->
            crashManager.log("open document result")

            loadUri(uri)
        }

    val saves =
        SaveRequests(
            this,
            onPicking = { leftForOwnActivity = true },
            onOver = { loadStale() },
        )

    /**
     * Loads what was on screen as the process ended. The document a place is being picked for waits
     * for that: its edits are still here. The window can have come back too narrow for two.
     */
    private fun loadStale() {
        for (fragment in halves.all.filter { it.isStale }) {
            if (saves.savingCopy != null && fragment.cacheUri == saves.savingCopy) {
                continue
            }
            if (fragment !== documentFragment && !hasRoomForTwo) {
                switcher.leaveHalf(fragment)
            } else {
                fragment.opening.loadAgain()
            }
        }
    }

    /** The document of [fragment] goes on as what is at [uri]. */
    fun onSavedTo(fragment: DocumentFragment, uri: Uri) {
        if (halves.isFocused(fragment)) {
            lastUri = uri
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // before super: appcompat applies a mode the moment it is told, so setting it afterwards
        // recreates the activity that has just been created
        delegate.localNightMode = NightModeSetting.mode(this)

        super.onCreate(savedInstanceState)

        setContentView(R.layout.main)
        window.callback = OverviewBackCallback(window.callback, halves) { actionModes.isOpen }

        onBackPressedDispatcher.addCallback(this, backCallback)

        handler = Handler(Looper.getMainLooper())

        landingContainer = findViewById(R.id.landing_container)
        documentContainer = findViewById(R.id.document_container)
        openDocumentsBar = OpenDocumentsBar(this, findViewById(R.id.open_document_tabs))
        halves.setTouchListener { focus(it) }

        applyWindowInsets()

        if (supportFragmentManager.findFragmentByTag(LandingFragment.FRAGMENT_TAG) == null) {
            supportFragmentManager
                .beginTransaction()
                .replace(R.id.landing_container, LandingFragment(), LandingFragment.FRAGMENT_TAG)
                .commitNow()
        }

        crashManager = CrashManager()
        crashManager.initialize()
        analyticsManager = AnalyticsManager()
        analyticsManager.initialize(this)

        commands = DocumentCommands(this)
        checkpointOffers =
            CheckpointOffers(this) {
                actionModes.finish()
                restore(it)
            }
        prompts = LaunchPrompts(this, promptsHost, analyticsManager)
        screen = ScreenMode(this, insetRoot) { updateDocumentActionsVisible() }
        switcher = OpenDocumentSwitcher(this, this, halves, analyticsManager)
        store =
            Store(
                this,
                findViewById(R.id.ad_container),
                prompts,
                onChanged = { refreshLanding() },
                onUnlocked = { onUnlocked(it) },
            )
        store.open(GOOGLE_REQUEST_CODE)

        // has to happen here rather than in LandingFragment: users upgrading from a version
        // with different alias defaults have to be corrected even when the app is launched
        // straight into a document and the landing screen is never shown
        val catchAllEnabled = CatchAllSetting.applyOnLaunch(this)
        analyticsManager.report(if (catchAllEnabled) "catch_all_enabled" else "catch_all_disabled")

        // reclaims the grants of documents that dropped off the recent list; hits the
        // filesystem and the permission binder, so off the main thread
        Thread {
            PersistedUriPermissions.prune(applicationContext)
            Checkpoints.expire(applicationContext)
            DocumentThumbnails.prune(
                applicationContext,
                RecentDocumentsUtil.getRecentDocuments(applicationContext).map { it.uri },
            )
        }
            .start()

        crashManager.log("onCreate")

        halves.findFocused(savedInstanceState?.getString(SAVED_KEY_FOCUSED))

        if (savedInstanceState != null) {
            documentOpenedExternally =
                savedInstanceState.getBoolean(SAVED_KEY_OPENED_EXTERNALLY, false)
            leftForOwnActivity =
                savedInstanceState.getBoolean(SAVED_KEY_LEFT_FOR_OWN_ACTIVITY, false)
            saves.restoreState(savedInstanceState)

            // posted: the restored fragment has no page view before onStart
            if (savedInstanceState.getBoolean(SAVED_KEY_PRESENTING, false)) {
                handler.post { present() }
            }
        }

        val documentFragment = this.documentFragment
        if (documentFragment != null && documentFragment.hasLastResult()) {
            // nothing else to do

            crashManager.log("onCreate nothing")
        } else if (
            savedInstanceState != null && savedInstanceState.containsKey(SAVED_KEY_LAST_CACHE_URI)
        ) {
            @Suppress("DEPRECATION") // the typed getParcelable overload needs API 33
            loadOnStart = savedInstanceState.getParcelable(SAVED_KEY_LAST_CACHE_URI)

            crashManager.log("onCreate loadOnStart")
        } else if (documentFragment == null) {
            crashManager.log("onCreate from background")

            // app was started from another app, but make sure not to load it twice
            // (i.e. after bringing app back from background)
            val data = intent.data
            if (data != null) {
                loadOnStart = data
                documentOpenedExternally = true

                analyticsManager.report(
                    AnalyticsConstants.EVENT_SELECT_CONTENT,
                    AnalyticsConstants.PARAM_CONTENT_TYPE,
                    "other",
                )
            } else {
                analyticsManager.setCurrentScreen(this, "screen_main")
            }

            // asked even when opened with a file, so a new install is told apart from an update
            val isWhatsNewDue = WhatsNew.isDue(this)
            if (
                isWhatsNewDue &&
                    savedInstanceState == null &&
                    data == null &&
                    intent.action == Intent.ACTION_MAIN
            ) {
                prompts.onLaunchedFromIcon()
            }
        } else {
            crashManager.log("onCreate empty")

            analyticsManager.setCurrentScreen(this, "screen_main")
        }
    }

    /**
     * Insets the content and the bar an action mode raises above system bars and cutouts. The
     * document ends above the gesture bar, so its last line can be scrolled clear of it at any
     * zoom: the page has no room of its own to give. The keyboard insets the document too.
     */
    private fun applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(insetRoot) { view, windowInsets ->
            val bars =
                windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                )
            val ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime())

            view.setPadding(bars.left, bars.top, bars.right, 0)

            landingContainer.setPadding(0, 0, 0, maxOf(bars.bottom, ime.bottom))
            documentContainer.setPadding(0, 0, 0, maxOf(bars.bottom, ime.bottom))

            WindowInsetsCompat.CONSUMED
        }
    }

    /** What the insets pad: the action mode's bar is the parent's, beside the content view. */
    private val insetRoot: View
        get() {
            val content: View = findViewById(android.R.id.content)

            return content.parent as? View ?: content
        }

    override fun onStart() {
        super.onStart()

        halves.findFocused(documentFragment?.tag)

        if (documentFragment != null) {
            landingContainer.visibility = View.GONE
            documentContainer.visibility = View.VISIBLE

            landingFragment?.setLandingVisible(false)
        }

        for (id in halves.shownIds) {
            OpenDocuments.byId(this, id)?.attach(this)
        }
        if (!isTablet) {
            OpenDocuments.expire(this, System.currentTimeMillis())
        }
        OpenDocuments.addListener(followOpenDocuments)
        showHalves()

        crashManager.log("onStart")

        // Ask only on an idle landing screen. onStart also handles returning to an existing task.
        if (documentFragment == null && loadOnStart == null) {
            if (leftForOwnActivity) {
                leftForOwnActivity = false
            } else {
                prompts.askForReviewIfEarned()
            }
        }

        if (documentFragment?.isStale == true) {
            lastUri = loadOnStart
            loadOnStart = null
        }
        loadStale()

        val loadOnStart = this.loadOnStart ?: return

        // loadOnStart either came from an external intent or from a restored
        // instance state, in which case documentOpenedExternally was restored too
        loadUri(loadOnStart, documentOpenedExternally)

        this.loadOnStart = null
    }

    override fun onStop() {
        super.onStop()

        OpenDocuments.removeListener(followOpenDocuments)
        halves.shownIds.forEach { OpenDocuments.byId(this, it)?.touch() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)

        outState.putString(SAVED_KEY_FOCUSED, documentFragment?.tag)

        outState.putParcelable(SAVED_KEY_LAST_CACHE_URI, lastUri)
        saves.saveState(outState)
        outState.putBoolean(SAVED_KEY_OPENED_EXTERNALLY, documentOpenedExternally)
        outState.putBoolean(SAVED_KEY_LEFT_FOR_OWN_ACTIVITY, leftForOwnActivity)
        outState.putBoolean(SAVED_KEY_PRESENTING, screen.isPresenting)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)

        store.onConfigurationChanged()

        actionModes.editing?.layOut()

        val other = halves.other
        if (other != null && !hasRoomForTwo) {
            switcher.leaveHalf(other)
        }
        showOpenDocuments()
    }

    /**
     * Whether the window has room for what a tablet shows: words in the bar, tabs at the bottom.
     */
    val isWide: Boolean
        get() = resources.configuration.screenWidthDp >= EditingTools.WIDE_DP

    private val isTablet: Boolean
        get() = resources.configuration.smallestScreenWidthDp >= EditingTools.WIDE_DP

    val hasRoomForTwo: Boolean
        get() = resources.configuration.screenWidthDp >= SIDE_BY_SIDE_DP

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)

        val data = intent.data ?: return

        crashManager.log("onNewIntent loadUri")

        loadUri(data, true)

        analyticsManager.report(
            AnalyticsConstants.EVENT_SELECT_CONTENT,
            AnalyticsConstants.PARAM_CONTENT_TYPE,
            "other",
        )
    }

    // the play services availability dialog calls startActivityForResult() itself with a request
    // code we hand it, so its result cannot come back through an ActivityResultLauncher
    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, intent: Intent?) {
        super.onActivityResult(requestCode, resultCode, intent)

        if (requestCode == GOOGLE_REQUEST_CODE) {
            store.open(GOOGLE_REQUEST_CODE)
        }
    }

    fun loadUri(uri: Uri) {
        loadUri(uri, false)
    }

    /** At a start that opens no document, the edits of any are offered, once in a run. */
    private fun offerCheckpointAtStart() {
        if (documentFragment == null && !prompts.isTrialScreenPending) {
            checkpointOffers.offerAny()
        }
    }

    /** An open document is shown again, and goes on being edited if that is how it was left. */
    fun onDocumentReopened(
        fragment: DocumentFragment,
        edit: Boolean,
        saysChanged: Boolean,
        saysGone: Boolean,
    ) {
        val isFocused = fragment === documentFragment
        // the other half may have been in the edit mode before it lost the focus
        fragment.editWhenFocused = fragment.editWhenFocused || edit
        if (isFocused) {
            editIfDue(fragment)
        }

        if (saysGone) {
            SnackbarHelper.show(
                this,
                R.string.checkpoint_gone,
                isIndefinite = true,
                isError = true,
            )
        } else if (saysChanged) {
            sayOriginalChanged(fragment)
        }

        if (switcher.takeSaveRequest(fragment.openId) && !saysGone) {
            fragment.saveWhenLoaded()
        }
    }

    /** The edits of [fragment] are of an older file than the original is now. */
    fun sayOriginalChanged(fragment: DocumentFragment) {
        SnackbarHelper.show(
            this,
            getString(R.string.checkpoint_original_changed, fragment.lastFilename.orEmpty()),
            SnackbarHelper.Action(R.string.action_save_copy) {
                fragment.prepareSave { saves.save(fragment, asCopy = true) }
            },
            isIndefinite = true,
        )
    }

    /** Goes on with an edit mode that ended with the focus, or as the document was left. */
    private fun editIfDue(fragment: DocumentFragment) {
        if (fragment.editWhenFocused && fragment.isShowingDocument()) {
            fragment.editWhenFocused = false
            onDocumentAction(DocumentAction.EDIT)
        }
    }

    /**
     * Opens the document at [uri] next to the ones that are open, in place of the one on screen.
     * One that is on screen is only shown.
     */
    private fun loadUri(uri: Uri, openedExternally: Boolean, edit: Boolean = false) {
        val open = OpenDocuments.find(this, uri)
        val shown = halves.all.firstOrNull { open != null && it.openId == open.id }
        if (open != null && shown != null) {
            focus(shown)
            if (!shown.isShowingDocument()) {
                shown.passwordPrompt.askAgain()
                return
            }
            // with nothing to lose it is read again, as the file may be another one by now
            if (open.hasUnsavedEdits || shown.isEditing()) {
                shown.opening.followOriginal()
                return
            }
        }
        // with edits it comes back as it was left. those of a crash are asked about
        if (
            open != null &&
                shown == null &&
                (open.window != null || (open.checkpoint != null && !open.isLost))
        ) {
            if (documentFragment == null) {
                documentOpenedExternally = openedExternally
            }
            switcher.show(open.id)

            return
        }

        switcher.leaveShown {
            val fragment = prepareToShow(uri, openedExternally)
            fragment.openId = open?.id
            editWhenShown = edit

            crashManager.log("loading document at: $uri")
            analyticsManager.report(
                AnalyticsConstants.EVENT_VIEW_ITEM,
                AnalyticsConstants.PARAM_ITEM_NAME,
                uri.toString(),
            )

            // Keep grants through asynchronous loads. isRetained covers documents opened from
            // recents.
            val isPersistentUri =
                PersistedUriPermissions.takeRead(this, uri) ||
                    PersistedUriPermissions.isRetained(this, uri)
            fragment.opening.load(uri, isPersistentUri)
        }
    }

    /** [checkpoint] takes the place of the document it is of, on screen or not. */
    private fun restore(checkpoint: Checkpoint) {
        val open = OpenDocuments.all(this).firstOrNull { it.checkpoint == checkpoint.id }
        val fragment = prepareToShow(checkpoint.uri, documentOpenedExternally)
        if (fragment.openId == null) {
            fragment.openId = (open ?: OpenDocuments.find(this, checkpoint.uri))?.id
        }
        fragment.opening.restore(checkpoint)
    }

    override fun prepareToShow(open: OpenDocument): DocumentFragment =
        prepareToShow(open.uri, documentOpenedExternally)

    /** Puts up the half a document is about to be loaded into. */
    private fun prepareToShow(uri: Uri, openedExternally: Boolean): DocumentFragment {
        store.onDocumentClosed()
        // a document opened from another app comes in as a column, over a slide show
        leavePresenting()
        // the new document is rendered with the trial's phase as it stands now
        if (documentFragment?.isEditing() != true) {
            store.recheckTrial()
        }

        documentOpenedExternally = openedExternally
        // only the document New made goes straight into editing, not one opened while it loads
        editWhenShown = false

        saves.forgetPlace()
        lastUri = uri

        if (documentFragment == null) {
            landingContainer.visibility = View.GONE
            documentContainer.visibility = View.VISIBLE

            landingFragment?.setLandingVisible(false)

            // the manager can still be holding one the field has not been handed yet, e.g. after
            // the process was recreated - taking that one keeps whatever it had already loaded
            halves.findFocused(null)
            if (halves.focused == null) {
                halves.focused = halves.add()
            }
            showHalves()
        }

        return checkNotNull(halves.focused)
    }

    override fun handOver(id: String, discard: Boolean, onLeft: (Boolean) -> Unit) =
        switcher.handOver(id, discard, onLeft)

    /** The tabs or the number, the dots and the home screen follow the open documents. */
    private fun showOpenDocuments() {
        openDocumentsBar.show(isVisible = screen.isReading)

        if (documentFragment == null) {
            landingFragment?.refresh()

            // a window that was just closed may let go of its document after this one is up
            if (
                checkpointOffers.hasNew() &&
                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            ) {
                offerCheckpointAtStart()
            }
        }
    }

    /** The tabs for the bar of the edit mode, where there are any. */
    fun newTabsForBar(): DocumentTabs? {
        // once they are in it
        handler.post { showOpenDocuments() }

        return openDocumentsBar.newTabsForBar()
    }

    override fun showHalves() {
        halves.layOut()
        updateDocumentActionsVisible()
    }

    /** The bar and the strip go over to [fragment], the document last touched. */
    override fun focus(fragment: DocumentFragment) {
        val last = documentFragment
        if (last === fragment) {
            return
        }

        leavePresenting()
        if (last != null) {
            last.editWhenFocused = last.editWhenFocused || last.isEditing()
            endModeOf(last)
        }
        halves.focused = fragment
        saves.forgetPlace()
        lastUri = OpenDocuments.byId(this, fragment.openId)?.uri
        fragment.takeTools()
        editIfDue(fragment)
        showHalves()
    }

    /** Ends the edit mode, or the reading aloud, of [fragment], which keeps its edits. */
    override fun endModeOf(fragment: DocumentFragment) {
        if (fragment !== documentFragment) {
            return
        }

        actionModes.finishKeepingEdits()
    }

    override fun onListOpenDocuments() = openDocumentsBar.showList()

    override fun onPreviousDocument() = switcher.showPrevious()

    override fun onDocumentAction(action: DocumentAction) = commands.run(action)

    /** The search bar closed: Edit and the menu come back, unless something else holds them. */
    fun onSearchEnded() {
        updateDocumentActionsVisible()
    }

    /** Hides document actions during fullscreen or action modes. */
    private fun updateDocumentActionsVisible() {
        val isVisible = !actionModes.isAnyOpen && screen.isReading
        for (fragment in halves.all) {
            // side by side, the buttons are on the half they act on
            fragment.setActionsVisible(isVisible && fragment === documentFragment)
        }
        showOpenDocuments()
    }

    // the appcompat ones, which is what startSupportActionMode() raises: find, tts and edit
    override fun onSupportActionModeStarted(mode: androidx.appcompat.view.ActionMode) {
        super.onSupportActionModeStarted(mode)

        actionModes.onStarted()

        updateDocumentActionsVisible()
    }

    override fun onSupportActionModeFinished(mode: androidx.appcompat.view.ActionMode) {
        super.onSupportActionModeFinished(mode)

        actionModes.onFinished()

        updateDocumentActionsVisible()

        actionModes.forget()
        openDocumentsBar.onBarClosed()
        showOpenDocuments()

        // what waited for the edit or the reading to end; posted, as the fragment hears of it too
        handler.post { prompts.showScreenIfDue() }
    }

    // and the framework ones, which is what selecting text in the page raises
    override fun onActionModeStarted(mode: ActionMode?) {
        super.onActionModeStarted(mode)

        actionModes.onStarted()

        updateDocumentActionsVisible()
    }

    override fun onActionModeFinished(mode: ActionMode?) {
        super.onActionModeFinished(mode)

        actionModes.onFinished()

        updateDocumentActionsVisible()
    }

    private val promptsHost =
        object : LaunchPrompts.Host {
            override val isStarted: Boolean
                get() = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

            override val isHomeInFront: Boolean
                get() =
                    !isDocumentShown &&
                        settingsFragment == null &&
                        lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

            override val isDocumentShown: Boolean
                get() = documentFragment != null

            override val isBusy: Boolean
                get() =
                    loadOnStart != null ||
                        actionModes.isReadingAloud ||
                        documentFragment?.let { !it.isShowingDocument() || it.isEditing() } == true

            override fun showWhatsNew(onRequest: Boolean) =
                this@MainActivity.showWhatsNew(onRequest)
        }

    /** Coming back from the pages is not the user opening the app, see [LaunchPrompts]. */
    fun showWhatsNew(onRequest: Boolean) {
        // over a document onStart does not read the flag, and it would skip a later ask
        leftForOwnActivity = documentFragment == null
        startActivity(WhatsNewActivity.intent(this, onRequest))
    }

    /**
     * Ad privacy settings: in the app with ads, always, trial and pass included, as on ios. Never
     * in the others. A tap brings the form, or says there is none to show where the phone is.
     */
    fun offersPrivacyOptions(): Boolean = Features.withAds

    fun showPrivacyOptions() = store.showPrivacyOptions()

    /**
     * Says thank you after a purchase, or that a purchase is restored, and gives the open document
     * the editing scope that pro brings.
     */
    private fun onUnlocked(purchased: Boolean) {
        analyticsManager.report(if (purchased) "pass_unlocked" else "pass_restored")

        val editing = documentFragment?.isEditing() == true

        // first: rendering again dismisses whatever snackbar is up
        halves.all.forEach { it.onUnlocked() }

        SnackbarHelper.show(
            this,
            when {
                purchased && editing -> R.string.pass_unlocked_editing
                purchased -> R.string.pass_unlocked
                editing -> R.string.pass_restored_editing
                else -> R.string.pass_restored
            },
        )
    }

    /**
     * The volume keys turn the pages of a slide show or of a render shown one page at a time, as a
     * presenter's remote does - not while an action mode, such as reading aloud, has the screen.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val by =
            when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_DOWN -> 1
                KeyEvent.KEYCODE_VOLUME_UP -> -1
                else -> 0
            }
        val pageView = documentFragment?.pageView
        if (by == 0 || pageView == null || actionModes.isAnyOpen) {
            return super.dispatchKeyEvent(event)
        }
        if (!pageView.turnsPages && !pageView.presenting) {
            return super.dispatchKeyEvent(event)
        }

        if (event.action == KeyEvent.ACTION_DOWN) {
            pageView.turnPage(by)
        }

        return true
    }

    /** Asks before the edits of the focused document go, then runs [leave]. */
    fun confirmLeavingEdits(leave: () -> Unit) =
        confirmLeavingEdits(listOfNotNull(documentFragment), leave = leave)

    private fun leaveFullscreen() {
        if (screen.leaveFullscreen()) {
            analyticsManager.report("fullscreen_end")
        }
    }

    fun toggleFullscreen() {
        if (screen.isFullscreen) {
            analyticsManager.report("menu_fullscreen_leave")

            leaveFullscreen()

            return
        }

        analyticsManager.report("menu_fullscreen_enter")

        screen.enterFullscreen()

        // once the animation is over
        handler.postDelayed({ if (!isFinishing) store.offerNoAds() }, PURCHASE_OFFER_DELAY_MS)
    }

    /** The slides one at a time as the page plays them. Back leaves. */
    fun present() {
        val documentFragment = this.documentFragment ?: return

        leaveFullscreen()
        screen.present()
        documentFragment.setPresenting(true)
    }

    fun leavePresenting() {
        if (screen.leavePresenting()) {
            documentFragment?.setPresenting(false)
        }
    }

    /** Closes [fragment] while retaining the failure snackbar and its reopen action. */
    fun closeFailedDocument(fragment: DocumentFragment) {
        if (fragment !in halves.all) {
            return
        }

        analyticsManager.report("close_failed_document")
        switcher.takeSaveRequest(fragment.openId)

        closeDocument(fragment, hasFailed = true)

        // what was edited in it, if the page was lost on the way
        offerCheckpointAtStart()
    }

    /**
     * Asks before walking away from edits that are only in the pages of [fragments], then runs
     * [leave]. Saving does not also leave: it opens the create-document picker, which still needs
     * the page the edits come from.
     */
    override fun confirmLeavingEdits(
        fragments: List<DocumentFragment>,
        isEdited: (DocumentFragment) -> Boolean,
        leave: () -> Unit,
    ) {
        // onDestroy finishes the edit mode, which asks here: a dialog on a window that is going
        // away throws BadTokenException. the edits go with the activity
        if (isFinishing || isDestroyed) {
            return
        }

        val edited = fragments.filter(isEdited)
        // nothing is given up before every answer is there
        fun askAbout(index: Int) {
            val fragment = edited.getOrNull(index)
            if (fragment == null) {
                edited.forEach { it.forgetDiscardedEdits() }
                leave()

                return
            }

            UnsavedEditsDialog.show(
                this,
                analyticsManager,
                fragment.lastFilename.takeIf { edited.size > 1 },
                save = { fragment.prepareSave { saves.save(fragment) } },
                discard = { askAbout(index + 1) },
            )
        }
        askAbout(0)
    }

    /** Called once a fresh open has rendered. */
    fun onDocumentShown(fragment: DocumentFragment) {
        store.onDocumentOpened()

        if (editWhenShown) {
            editWhenShown = false
            fragment.editWhenFocused = true
        }
        if (fragment === documentFragment) {
            editIfDue(fragment)
        }

        // a launch straight into a document gets the trial's screens once it is up
        prompts.showScreenIfDue()

        if (documentOpenedExternally) {
            prompts.onExternalDocumentShown()
        }
    }

    /** What billing or consent decided reaches the rows that show it. */
    private fun refreshLanding() {
        landingFragment?.refresh()
        settingsFragment?.refresh()
    }

    /** Over the home screen, which keeps its place and its search underneath. */
    fun showSettings() {
        if (settingsFragment != null) {
            return
        }

        supportFragmentManager
            .beginTransaction()
            .add(R.id.landing_container, SettingsFragment(), SettingsFragment.FRAGMENT_TAG)
            .addToBackStack(null)
            .commit()
    }

    /** Pro's in the free app: the trial opens it, and after it the purchase sheet does instead. */
    fun offerNewDocument() {
        if (Features.advancedEditing) {
            NewDocumentSheet(this) { type, name -> createDocument(type, name) }.show()
        } else {
            support.offerPass(ProFeature.NEW_DOCUMENT)
        }
    }

    private fun createDocument(type: FileType, @StringRes name: Int) {
        analyticsManager.report("new_document", "type", Odr.fileTypeToString(type))

        val uri =
            try {
                NewDocument.create(this, type, getString(name))
            } catch (e: Exception) {
                crashManager.log(e)
                SnackbarHelper.show(
                    this,
                    R.string.new_failed,
                    isError = true,
                )

                return
            }

        loadUri(uri, openedExternally = false, edit = true)
    }

    override fun closeFocused() {
        documentFragment?.let { closeDocument(it, hasFailed = false) }
    }

    private fun closeDocument(fragment: DocumentFragment, hasFailed: Boolean) {
        val open = OpenDocuments.byId(this, fragment.openId)
        // one that failed to come back still has its edits, and the fragment sees to those of a
        // page that failed later
        if (open?.checkpoint != null) {
            open.release()
        } else if (!hasFailed || open?.isDirty != true) {
            OpenDocuments.remove(this, open?.id)
        }

        if (halves.all.size > 1) {
            switcher.removeHalf(fragment)
        } else {
            showLanding(keepMessage = hasFailed)
        }
    }

    override fun showLanding() = showLanding(keepMessage = false)

    private fun showLanding(keepMessage: Boolean) {
        store.onDocumentClosed()
        leavePresenting()
        editWhenShown = false
        // whatever the document had to say goes with it - an indefinite "could not be opened" is
        // about a document that is no longer on the screen. unless it is the reason we are leaving
        if (!keepMessage) {
            SnackbarHelper.dismiss(this)
        }

        // the fragment goes first, so finishing the edit mode does not ask about its edits again
        documentFragment?.let { fragment ->
            halves.remove(fragment)
        }

        // an edit or tts mode would otherwise outlive the document it acts on
        actionModes.finish()

        lastUri = null
        documentOpenedExternally = false

        documentContainer.visibility = View.GONE
        landingContainer.visibility = View.VISIBLE
        showHalves()

        // the fragment is only hidden, not stopped, so it has to be told to pick the document
        // that was just closed up into the recently opened list
        landingFragment?.setLandingVisible(true)

        // what waited for the document to close. posted, so a failure's dialog shown right after
        // comes first, and the screen waits for it
        store.recheckTrial()
        handler.post { prompts.showScreenIfDue() }

        analyticsManager.setCurrentScreen(this, "screen_main")
    }

    fun findDocument() {
        leftForOwnActivity = true
        try {
            openPicker.launch()
        } catch (e: ActivityNotFoundException) {
            crashManager.log(e)

            SnackbarHelper.show(
                this,
                R.string.crouton_error_open_app,
                SnackbarHelper.Action { findDocument() },
                isIndefinite = true,
                isError = true,
            )
        }

        analyticsManager.report(
            AnalyticsConstants.EVENT_SELECT_CONTENT,
            AnalyticsConstants.PARAM_CONTENT_TYPE,
            "picker",
        )
    }

    override fun onPause() {
        actionModes.pauseReading()

        store.pause()

        super.onPause()
    }

    override fun onResume() {
        super.onResume()

        if (documentFragment == null) {
            store.recheckTrial()
        }
        prompts.showScreenIfDue()

        offerCheckpointAtStart()

        store.resume()
    }

    override fun onDestroy() {
        // a ui mode change recreates the activity; the next one shows it again. not a dismissal
        // by the user, so the intro is not marked as seen
        prompts.close()
        checkpointOffers.close()
        openDocumentsBar.close()

        // appcompat does not finish it for us, and TtsActionModeCallback only shuts its
        // engine down when the mode is destroyed
        actionModes.finish()

        commands.close()

        store.close()

        try {
            // has thrown out of the WebView's focus handling for some users
            super.onDestroy()
        } catch (e: Exception) {
            crashManager.log(e)
        }
    }

    private companion object {
        const val SAVED_KEY_LAST_CACHE_URI = "LAST_CACHE_URI"
        const val SAVED_KEY_OPENED_EXTERNALLY = "OPENED_EXTERNALLY"
        const val SAVED_KEY_PRESENTING = "PRESENTING"
        const val SAVED_KEY_LEFT_FOR_OWN_ACTIVITY = "LEFT_FOR_OWN_ACTIVITY"
        const val GOOGLE_REQUEST_CODE = 1993
        const val SAVED_KEY_FOCUSED = "FOCUSED"
        /** From this width on, two documents fit side by side. */
        const val SIDE_BY_SIDE_DP = 800

        const val PURCHASE_OFFER_DELAY_MS = 1000L
    }
}
