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
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.ActionMode as SupportActionMode
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import app.opendocument.core.FileType
import app.opendocument.core.Odr
import app.opendocument.droid.R
import app.opendocument.droid.background.CatchAllSetting
import app.opendocument.droid.background.Checkpoint
import app.opendocument.droid.background.Checkpoints
import app.opendocument.droid.background.DocumentThumbnails
import app.opendocument.droid.background.NewDocument
import app.opendocument.droid.background.NightModeSetting
import app.opendocument.droid.background.OpenDocument
import app.opendocument.droid.background.OpenDocuments
import app.opendocument.droid.background.PaginationSetting
import app.opendocument.droid.background.PersistedUriPermissions
import app.opendocument.droid.background.PrintingManager
import app.opendocument.droid.background.RecentDocumentsUtil
import app.opendocument.droid.background.WhatsNew
import app.opendocument.droid.nonfree.AdManager
import app.opendocument.droid.nonfree.AnalyticsConstants
import app.opendocument.droid.nonfree.AnalyticsManager
import app.opendocument.droid.nonfree.BillingManager
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.nonfree.PlayServices
import app.opendocument.droid.ui.CheckpointDialog
import app.opendocument.droid.ui.DocumentHalves
import app.opendocument.droid.ui.EditActionModeCallback
import app.opendocument.droid.ui.LaunchPrompts
import app.opendocument.droid.ui.NewDocumentSheet
import app.opendocument.droid.ui.OpenDocumentPicker
import app.opendocument.droid.ui.OpenDocumentSwitcher
import app.opendocument.droid.ui.OpenDocumentsBar
import app.opendocument.droid.ui.OverviewBackCallback
import app.opendocument.droid.ui.ProFeature
import app.opendocument.droid.ui.SaveDocumentPicker
import app.opendocument.droid.ui.ScreenMode
import app.opendocument.droid.ui.SnackbarHelper
import app.opendocument.droid.ui.SupportOffers
import app.opendocument.droid.ui.TrialScreens
import app.opendocument.droid.ui.TtsActionModeCallback
import app.opendocument.droid.ui.UnsavedEditsDialog
import app.opendocument.droid.ui.widget.DocumentActions
import app.opendocument.droid.ui.widget.DocumentTabs
import app.opendocument.droid.ui.widget.EditingTools

class MainActivity : AppCompatActivity(), OpenDocumentSwitcher.Host {

    private lateinit var handler: Handler

    private lateinit var landingContainer: View
    private lateinit var documentContainer: View
    private lateinit var adContainer: LinearLayout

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

    // kept because onPause has to stop it
    private var ttsActionMode: TtsActionModeCallback? = null

    /** Kept because the page's undo state is reported to the bar this owns. */
    var editActionMode: EditActionModeCallback? = null
        private set

    /** The action mode on screen, so [closeFocused] and [onDestroy] can take it down with them. */
    private var currentActionMode: SupportActionMode? = null

    lateinit var crashManager: CrashManager
        private set

    lateinit var analyticsManager: AnalyticsManager
        private set

    private lateinit var adManager: AdManager
    private lateinit var billingManager: BillingManager

    lateinit var support: SupportOffers
        private set

    lateinit var prompts: LaunchPrompts
        private set

    private lateinit var openDocumentsBar: OpenDocumentsBar
    private lateinit var checkpointDialog: CheckpointDialog
    private lateinit var screen: ScreenMode

    private lateinit var printingManager: PrintingManager

    private var lastUri: Uri? = null
    private var loadOnStart: Uri? = null
    private var lastSaveUri: Uri? = null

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

    private val savePicker = SaveDocumentPicker(this, ::saveTo, onCancelled = { loadStale() })

    /** The place picked for the document that has [copy]. */
    private fun saveTo(copy: Uri?, target: Uri) {
        PersistedUriPermissions.takeRead(this, target)

        // another app can have opened another document over the picker
        val fragment = halves.all.firstOrNull { copy != null && it.cacheUri == copy }
        if (fragment == null) {
            onSaveFailed(target)
            SnackbarHelper.show(
                this,
                R.string.toast_error_save_failed,
                isIndefinite = true,
                isError = true,
            )
            return
        }

        if (halves.isFocused(fragment)) {
            lastSaveUri = target
        }
        fragment.save(target)
    }

    /**
     * Loads what was on screen as the process ended. The document a place is being picked for waits
     * for that: its edits are still here. The window can have come back too narrow for two.
     */
    private fun loadStale() {
        for (fragment in halves.all.filter { it.isStale }) {
            if (savePicker.savingCopy != null && fragment.cacheUri == savePicker.savingCopy) {
                continue
            }
            if (fragment !== documentFragment && !hasRoomForTwo) {
                switcher.leaveHalf(fragment)
            } else {
                fragment.loadAgain()
            }
        }
    }

    fun onSaveFailed(target: Uri) {
        // the next save asks where to instead
        if (lastSaveUri == target) {
            lastSaveUri = null
        }
        loadStale()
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
        window.callback =
            OverviewBackCallback(window.callback, halves) { currentActionMode != null }

        onBackPressedDispatcher.addCallback(this, backCallback)

        handler = Handler(Looper.getMainLooper())

        adContainer = findViewById(R.id.ad_container)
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
        printingManager = PrintingManager()

        checkpointDialog = CheckpointDialog(this, analyticsManager)
        prompts = LaunchPrompts(this, promptsHost, analyticsManager)
        screen = ScreenMode(this, insetRoot) { updateDocumentActionsVisible() }
        switcher = OpenDocumentSwitcher(this, this, halves, analyticsManager)
        initializeStore()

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
            savePicker.restoreState(savedInstanceState)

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
        savePicker.saveState(outState)
        outState.putBoolean(SAVED_KEY_OPENED_EXTERNALLY, documentOpenedExternally)
        outState.putBoolean(SAVED_KEY_LEFT_FOR_OWN_ACTIVITY, leftForOwnActivity)
        outState.putBoolean(SAVED_KEY_PRESENTING, screen.isPresenting)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)

        // the banner's size follows the orientation; the consent flow behind it does not
        adManager.refreshAds()

        editActionMode?.layOut()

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

    /**
     * Saves the document of [documentFragment]. [asCopy] asks for a place also where the edits
     * could go back into the document.
     */
    fun requestSave(documentFragment: DocumentFragment, asCopy: Boolean = false) {
        // edits go back into the document they were made in, where it can be written. not kept
        // in lastSaveUri: once that write fails, the next save asks where instead
        val lastSaveUri =
            this.lastSaveUri?.takeIf {
                halves.isFocused(documentFragment) && !documentFragment.isApartFromOriginal
            } ?: documentFragment.writableOriginal()
        if (lastSaveUri != null && !asCopy) {
            documentFragment.save(lastSaveUri)

            return
        }

        try {
            leftForOwnActivity = true
            savePicker.launch(
                documentFragment.cacheUri,
                documentFragment.lastFileType,
                documentFragment.lastFilename,
            )
        } catch (e: ActivityNotFoundException) {
            // a device with nothing handling ACTION_CREATE_DOCUMENT - there is nowhere to save to
            crashManager.log(e)
        }
    }

    /** The ads and what is for sale. */
    private fun initializeStore() {
        // the play services dialog can bring us back here; the first manager still owns a slot,
        // and the first billing manager a connection
        if (::adManager.isInitialized) {
            adManager.destroyAds()
        }
        if (::billingManager.isInitialized) {
            prompts.close()
            billingManager.destroy()
        }

        // the ad and consent sdks are the only thing left that needs play services on the device,
        // and a flavor without them never asks - the dialog would offer a fix for nothing
        val adsAvailable =
            Features.withAds && PlayServices.isAvailableOrOffersFix(this, GOOGLE_REQUEST_CODE)

        // first: what the ads ask to show reaches the trial's screens
        billingManager = BillingManager()
        billingManager.setEnabled(adsAvailable)
        support = SupportOffers(this, analyticsManager, crashManager, billingManager)
        val trialScreens =
            TrialScreens(
                this,
                analyticsManager,
                billingManager,
                support,
                onAdsChosen = { prompts.onAdsChosen() },
                onAnswered = { refreshLanding() },
            )

        adManager = AdManager()
        prompts.follow(adManager, trialScreens)
        adManager.setEnabled(adsAvailable && !Features.adsOff)
        adManager.setAdContainer(adContainer)
        // the landing screen is drawn long before the consent update comes back, and the privacy
        // options row only exists once it has
        adManager.setConsentListener {
            refreshLanding()

            prompts.onConsentSettled()
        }
        adManager.setPurchaseListener { support.offerPass(null) }
        adManager.initialize(this, analyticsManager, crashManager)

        // the support row goes once play reports a purchase, and the open document is rendered
        // again with the editing scope the pass brings
        billingManager.setEntitlementListener { unlocked, purchased ->
            refreshLanding()

            if (unlocked) {
                onUnlocked(purchased)
            }
        }
        // the intro waits for play, and goes again if play says pro is held
        billingManager.setTrialListener {
            if (billingManager.isPro()) {
                trialScreens.dismiss()
            }

            refreshLanding()

            prompts.showScreenIfDue()
        }
        billingManager.initialize(this, adManager, crashManager)

        if (billingManager.startedTrial()) {
            analyticsManager.report("trial_started")
        }
    }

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
            initializeStore()
        }
    }

    fun loadUri(uri: Uri) {
        loadUri(uri, false)
    }

    /**
     * Asks what to do with edits an earlier run left behind. Closing the question keeps them, and
     * asks again at the next start. [fragment] is the half that shows the document, if one does.
     */
    fun offerCheckpoint(checkpoint: Checkpoint, fragment: DocumentFragment? = null) {
        if (isFinishing || isDestroyed) {
            return
        }
        if (checkpointDialog.isShowing) {
            // the other half has lost edits too
            if (fragment != null) {
                checkpointDialog.afterwards { offerCheckpoint(checkpoint, fragment) }
            }

            return
        }

        checkpointDialog.show(
            checkpoint,
            // the next edit on an older state would replace the newer one
            isCancelable = (fragment ?: documentFragment)?.shows(checkpoint) != true,
            restore = {
                if (fragment != null) {
                    focus(fragment)
                }
                currentActionMode?.finish()
                restore(checkpoint)
            },
            discard = { discard(checkpoint, fragment ?: documentFragment) },
        )
    }

    private fun discard(checkpoint: Checkpoint, fragment: DocumentFragment?) {
        if (fragment?.shows(checkpoint) == true) {
            // the page shows an older state of these edits
            fragment.forgetDiscardedEdits()
            fragment.discardEdits()
        } else {
            Checkpoints.delete(this, checkpoint.id)
        }
        OpenDocuments.forgetCheckpoint(this, checkpoint.id)
    }

    /** At a start that opens no document, the edits of any are offered, once in a run. */
    private fun offerCheckpointAtStart() {
        if (documentFragment != null || prompts.isTrialScreenPending) {
            return
        }

        // those of the other open documents wait in the list
        Checkpoints.find(this, except = OpenDocuments.checkpoints(this)) {
            if (documentFragment == null && offeredCheckpoints.add(it.id)) {
                offerCheckpoint(it)
            }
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
                fragment.prepareSave { requestSave(fragment, asCopy = true) }
            },
            isIndefinite = true,
        )
    }

    /** Goes on with an edit mode that ended with the focus, or as the document was left. */
    private fun editIfDue(fragment: DocumentFragment) {
        if (fragment.editWhenFocused && fragment.isShowingDocument()) {
            fragment.editWhenFocused = false
            onDocumentAction(DocumentActions.ACTION_EDIT)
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
                shown.askForPasswordAgain()
                return
            }
            // with nothing to lose it is read again, as the file may be another one by now
            if (open.hasUnsavedEdits || shown.isEditing()) {
                shown.followOriginal()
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
            fragment.loadUri(uri, isPersistentUri)
        }
    }

    /** [checkpoint] takes the place of the document it is of, on screen or not. */
    private fun restore(checkpoint: Checkpoint) {
        val open = OpenDocuments.all(this).firstOrNull { it.checkpoint == checkpoint.id }
        val fragment = prepareToShow(checkpoint.uri, documentOpenedExternally)
        if (fragment.openId == null) {
            fragment.openId = (open ?: OpenDocuments.find(this, checkpoint.uri))?.id
        }
        fragment.restore(checkpoint)
    }

    override fun prepareToShow(open: OpenDocument): DocumentFragment =
        prepareToShow(open.uri, documentOpenedExternally && documentFragment != null)

    /** Puts up the half a document is about to be loaded into. */
    private fun prepareToShow(uri: Uri, openedExternally: Boolean): DocumentFragment {
        adManager.onDocumentClosed()
        // a document opened from another app comes in as a column, over a slide show
        leavePresenting()
        // the new document is rendered with the trial's phase as it stands now
        if (documentFragment?.isEditing() != true) {
            recheckTrial()
        }

        documentOpenedExternally = openedExternally
        // only the document New made goes straight into editing, not one opened while it loads
        editWhenShown = false

        lastSaveUri = null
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
                OpenDocuments.all(this).any { it.isLost && it.checkpoint !in offeredCheckpoints } &&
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
        lastSaveUri = null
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

        editActionMode?.asksAboutEdits = false
        currentActionMode?.finish()
    }

    /**
     * A button of the open document was tapped. These used to be the toolbar menu, and the ids are
     * now [DocumentActions]' own - the handling stays here, where the action modes and the printing
     * manager already live.
     */
    fun onDocumentAction(action: Int) {
        val documentFragment = this.documentFragment

        when (action) {
            DocumentActions.ACTION_SUPPORT -> {
                analyticsManager.report("menu_support")

                support.offerSupport()
            }

            DocumentActions.ACTION_SEARCH -> {
                if (documentFragment?.startSearch() != true) {
                    return
                }

                analyticsManager.report("menu_search")
                analyticsManager.report(AnalyticsConstants.EVENT_SEARCH)
            }

            DocumentActions.ACTION_OPEN_WITH -> {
                documentFragment?.openWith(this)

                analyticsManager.report("menu_open_with")
            }

            DocumentActions.ACTION_SAVE -> {
                documentFragment?.prepareSave { requestSave(documentFragment) }

                analyticsManager.report("menu_save")
            }

            DocumentActions.ACTION_SHARE -> {
                documentFragment?.share(this)

                analyticsManager.report("menu_share")
            }

            DocumentActions.ACTION_FULLSCREEN -> {
                if (screen.isFullscreen) {
                    analyticsManager.report("menu_fullscreen_leave")

                    leaveFullscreen()
                } else {
                    enterFullscreen()
                }
            }

            DocumentActions.ACTION_OPEN_ANOTHER -> {
                analyticsManager.report("menu_open_another")

                findDocument()
            }

            DocumentActions.ACTION_OPEN_DOCUMENTS -> openDocumentsBar.showList()

            DocumentActions.ACTION_PREVIOUS_DOCUMENT -> switcher.showPrevious()

            DocumentActions.ACTION_OVERVIEW -> {
                analyticsManager.report("menu_overview")

                documentFragment?.openOverview()
            }

            DocumentActions.ACTION_PRESENT -> {
                analyticsManager.report("menu_present")

                present()
            }

            DocumentActions.ACTION_NIGHT_MODE -> toggleNightMode()

            DocumentActions.ACTION_DOCUMENT_DARKENING -> {
                analyticsManager.report("menu_document_darkening")

                documentFragment?.toggleDarkening()
            }

            DocumentActions.ACTION_PAGE_MARGINS -> togglePageMargins()

            DocumentActions.ACTION_PAGE_BY_PAGE -> {
                analyticsManager.report("menu_page_by_page")

                // a render of its own, like Present, which the page's edits do not survive
                confirmLeavingEdits { documentFragment?.togglePageByPage() }
            }

            DocumentActions.ACTION_PRINT -> print()

            DocumentActions.ACTION_TTS -> readAloud()

            DocumentActions.ACTION_EDIT_ENCRYPTED -> {
                analyticsManager.report("menu_edit_encrypted")

                SnackbarHelper.show(
                    this,
                    R.string.edit_refused_encrypted,
                )
            }

            DocumentActions.ACTION_EDIT -> startEditing()
        }
    }

    private fun toggleNightMode() {
        confirmLeavingEdits(halves.all) {
            val night = !NightModeSetting.isNight(this)

            analyticsManager.report(if (night) "menu_night_mode_enter" else "menu_night_mode_leave")

            // Changing the theme recreates the WebView and loses any unsaved edits.
            delegate.localNightMode = NightModeSetting.setNight(this, night)
        }
    }

    private fun togglePageMargins() {
        confirmLeavingEdits {
            val margins = !PaginationSetting.isEnabled(this)

            analyticsManager.report(
                if (margins) "menu_page_margins_on" else "menu_page_margins_off"
            )

            PaginationSetting.setEnabled(this, margins)

            documentFragment?.renderAgain()
        }
    }

    private fun print() {
        analyticsManager.report("menu_print")

        val fragment = documentFragment ?: return
        val original = fragment.printableOriginal()
        if (original != null) {
            printingManager.print(this, original)

            return
        }

        val pageView = fragment.pageView ?: return
        val pageSize = fragment.pageSize
        pageView.preparePrint { finished ->
            printingManager.print(this, pageView, pageSize, finished)
        }
    }

    private fun readAloud() {
        analyticsManager.report("menu_tts")

        val fragment = documentFragment ?: return
        val pageView = fragment.pageView ?: return
        val mode = TtsActionModeCallback(this, pageView, fragment.locale, crashManager)
        ttsActionMode = mode
        currentActionMode = startSupportActionMode(mode)
    }

    private fun startEditing() {
        analyticsManager.report("menu_edit")

        // the button stands on the core's answer, and every edition opens what it
        // names: what lite does not sell is the tool, which says so in the strip
        val fragment = documentFragment ?: return
        if (!Features.offersEditing(fragment.editingKind)) {
            return
        }

        val mode = EditActionModeCallback(this, fragment)
        editActionMode = mode
        currentActionMode = startSupportActionMode(mode)
    }

    private fun offerPurchase() {
        // an ended pass brings the ads back only at the next launch, and so does this offer
        if (!billingManager.showsAds()) {
            return
        }

        analyticsManager.report("present_offer")
        SnackbarHelper.show(
            this,
            R.string.crouton_pass,
            SnackbarHelper.Action {
                analyticsManager.report("present_offer_clicked")

                support.offerPass(null)
            },
            isIndefinite = true,
        )
    }

    /**
     * Hides document actions during fullscreen or action modes. Counts overlapping framework and
     * AppCompat modes.
     */
    private var actionModes = 0

    /** The search bar closed: Edit and the menu come back, unless something else holds them. */
    fun onSearchEnded() {
        updateDocumentActionsVisible()
    }

    private fun updateDocumentActionsVisible() {
        val isVisible = actionModes == 0 && screen.isReading
        for (fragment in halves.all) {
            // side by side, the buttons are on the half they act on
            fragment.setActionsVisible(isVisible && fragment === documentFragment)
        }
        showOpenDocuments()
    }

    // the appcompat ones, which is what startSupportActionMode() raises: find, tts and edit
    override fun onSupportActionModeStarted(mode: androidx.appcompat.view.ActionMode) {
        super.onSupportActionModeStarted(mode)

        actionModes++

        updateDocumentActionsVisible()
    }

    override fun onSupportActionModeFinished(mode: androidx.appcompat.view.ActionMode) {
        super.onSupportActionModeFinished(mode)

        actionModes--

        updateDocumentActionsVisible()

        currentActionMode = null
        ttsActionMode = null
        editActionMode = null
        openDocumentsBar.onBarClosed()
        showOpenDocuments()

        // what waited for the edit or the reading to end; posted, as the fragment hears of it too
        handler.post { prompts.showScreenIfDue() }
    }

    // and the framework ones, which is what selecting text in the page raises
    override fun onActionModeStarted(mode: ActionMode?) {
        super.onActionModeStarted(mode)

        actionModes++

        updateDocumentActionsVisible()
    }

    override fun onActionModeFinished(mode: ActionMode?) {
        super.onActionModeFinished(mode)

        actionModes--

        updateDocumentActionsVisible()
    }

    /** Reads the trial's phase again, never under an open document; the counters follow. */
    private fun recheckTrial() {
        billingManager.recheckTrial()
        refreshLanding()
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
                        ttsActionMode != null ||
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

    /** Only from a tap - the sdk preloads the form for exactly this. */
    fun showPrivacyOptions() {
        adManager.showPrivacyOptions()
    }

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
        if (by == 0 || pageView == null || actionModes > 0) {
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

    private fun confirmLeavingEdits(leave: () -> Unit) =
        confirmLeavingEdits(listOfNotNull(documentFragment), leave = leave)

    private fun leaveFullscreen() {
        if (screen.leaveFullscreen()) {
            analyticsManager.report("fullscreen_end")
        }
    }

    private fun enterFullscreen() {
        analyticsManager.report("menu_fullscreen_enter")

        screen.enterFullscreen()

        // once the animation is over
        handler.postDelayed({ if (!isFinishing) offerPurchase() }, PURCHASE_OFFER_DELAY_MS)
    }

    /** The slides one at a time as the page plays them. Back leaves. */
    private fun present() {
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
                save = { fragment.prepareSave { requestSave(fragment) } },
                discard = { askAbout(index + 1) },
            )
        }
        askAbout(0)
    }

    /** Called once a fresh open has rendered. */
    fun onDocumentShown(fragment: DocumentFragment) {
        adManager.onDocumentOpened()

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
        adManager.onDocumentClosed()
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
        currentActionMode?.finish()

        lastUri = null

        documentContainer.visibility = View.GONE
        landingContainer.visibility = View.VISIBLE
        showHalves()

        // the fragment is only hidden, not stopped, so it has to be told to pick the document
        // that was just closed up into the recently opened list
        landingFragment?.setLandingVisible(true)

        // what waited for the document to close. posted, so a failure's dialog shown right after
        // comes first, and the screen waits for it
        recheckTrial()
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
        ttsActionMode?.pause()

        adManager.pauseAds()

        super.onPause()
    }

    override fun onResume() {
        super.onResume()

        if (documentFragment == null) {
            recheckTrial()
        }
        prompts.showScreenIfDue()

        offerCheckpointAtStart()

        adManager.resumeAds()
    }

    override fun onDestroy() {
        // a ui mode change recreates the activity; the next one shows it again. not a dismissal
        // by the user, so the intro is not marked as seen
        prompts.close()
        checkpointDialog.close()
        openDocumentsBar.close()

        // appcompat does not finish it for us, and TtsActionModeCallback only shuts its
        // engine down when the mode is destroyed
        currentActionMode?.finish()

        printingManager.close()

        adManager.destroyAds()

        billingManager.destroy()

        try {
            // has thrown out of the WebView's focus handling for some users
            super.onDestroy()
        } catch (e: Exception) {
            crashManager.log(e)
        }
    }

    private companion object {
        /** The checkpoints this run has asked about on the home screen. */
        val offeredCheckpoints = mutableSetOf<String>()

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
