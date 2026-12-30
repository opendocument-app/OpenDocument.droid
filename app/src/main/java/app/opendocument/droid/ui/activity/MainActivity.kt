package app.opendocument.droid.ui.activity

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.view.ActionMode
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.ActionMode as SupportActionMode
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import app.opendocument.core.FileType
import app.opendocument.core.Odr
import app.opendocument.droid.R
import app.opendocument.droid.background.CatchAllSetting
import app.opendocument.droid.background.Checkpoint
import app.opendocument.droid.background.Checkpoints
import app.opendocument.droid.background.DocumentLoader
import app.opendocument.droid.background.DocumentThumbnails
import app.opendocument.droid.background.NewDocument
import app.opendocument.droid.background.NightModeSetting
import app.opendocument.droid.background.OpenDocument
import app.opendocument.droid.background.OpenDocuments
import app.opendocument.droid.background.PaginationSetting
import app.opendocument.droid.background.PersistedUriPermissions
import app.opendocument.droid.background.PrintingManager
import app.opendocument.droid.background.RecentDocumentsUtil
import app.opendocument.droid.background.ReviewInvitation
import app.opendocument.droid.background.WhatsNew
import app.opendocument.droid.nonfree.AdManager
import app.opendocument.droid.nonfree.AnalyticsConstants
import app.opendocument.droid.nonfree.AnalyticsManager
import app.opendocument.droid.nonfree.BillingManager
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.nonfree.InAppReview
import app.opendocument.droid.nonfree.PlayServices
import app.opendocument.droid.ui.CheckpointTime
import app.opendocument.droid.ui.EditActionModeCallback
import app.opendocument.droid.ui.OpenDocumentsSheet
import app.opendocument.droid.ui.OpenFileIdling
import app.opendocument.droid.ui.SnackbarHelper
import app.opendocument.droid.ui.TtsActionModeCallback
import app.opendocument.droid.ui.widget.DocumentActions
import app.opendocument.droid.ui.widget.DocumentHalf
import app.opendocument.droid.ui.widget.DocumentTabs
import app.opendocument.droid.ui.widget.EditingTools
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup

class MainActivity : AppCompatActivity(), OpenDocuments.Window {

    private lateinit var handler: Handler

    private lateinit var landingContainer: View
    private lateinit var documentContainer: View
    private lateinit var adContainer: LinearLayout

    /**
     * The document the bar, the buttons and the keys act on: side by side, the one last touched.
     */
    private var documentFragment: DocumentFragment? = null

    /** The document in the other half, or null where there is one half. */
    private val otherFragment: DocumentFragment?
        get() = documentFragments.firstOrNull { it !== documentFragment }

    private val documentFragments: List<DocumentFragment>
        get() =
            listOf(DOCUMENT_FRAGMENT_TAG, SECOND_FRAGMENT_TAG).mapNotNull {
                supportFragmentManager.findFragmentByTag(it) as DocumentFragment?
            }

    /** The open documents on this screen. */
    val shownIds: List<String>
        get() = documentFragments.mapNotNull { it.openId }

    private lateinit var documentTabs: DocumentTabs

    /** The same tabs in the bar of the edit mode, while that is up. */
    private var tabsInBar: DocumentTabs? = null

    private var openDocumentsSheet: OpenDocumentsSheet? = null
    private val followOpenDocuments: () -> Unit = { showOpenDocuments() }

    /** The document on screen is being left, and what comes after it. */
    private var isLeaving = false
    private var afterLeaving: (() -> Unit)? = null

    /** An open document to save as soon as it is shown. */
    private var saveWhenShown: String? = null

    private val landingFragment: LandingFragment?
        get() =
            supportFragmentManager.findFragmentByTag(LandingFragment.FRAGMENT_TAG)
                as LandingFragment?

    private val settingsFragment: SettingsFragment?
        get() =
            supportFragmentManager.findFragmentByTag(SettingsFragment.FRAGMENT_TAG)
                as SettingsFragment?

    private var fullscreen = false

    /** A presentation shown one slide at a time, over the whole screen - see [present]. */
    private var presenting = false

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

                if (presenting) {
                    leavePresenting()

                    return
                }

                if (fullscreen) {
                    leaveFullscreen()

                    return
                }

                if (
                    documentFragment != null && (!documentOpenedExternally || otherFragment != null)
                ) {
                    analyticsManager.report("back_to_landing")

                    confirmLeavingEdits {
                        closeDocument()

                        // a document read and put down again: the best moment there is to ask, and
                        // the reason onLoadSuccess does not - that one lands on a document the user
                        // just asked for and is about to read
                        if (documentFragment == null) {
                            askForReviewIfEarned()
                        }
                    }

                    return
                }

                // an externally opened document leaves the app rather than the document, and
                // carries unsaved edits out just the same
                confirmLeavingEdits {
                    OpenDocuments.remove(this@MainActivity, documentFragment?.openId)

                    // the only moment a document opened from another app is put down again
                    val asked =
                        documentFragment != null &&
                            !consentBlocksPrompts() &&
                            !trialScreenPending() &&
                            preparedReview?.showIfReady(
                                onAsked = { ReviewInvitation.recordAsk(this@MainActivity) },
                                onDone = { leaveApp() },
                            ) == true
                    preparedReview = null

                    if (!asked) {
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

    private var checkpointDialog: AlertDialog? = null
    private var nextOffer: (() -> Unit)? = null

    // kept because onPause has to stop it
    private var ttsActionMode: TtsActionModeCallback? = null

    /** Kept because the page's undo state is reported to the bar this owns. */
    var editActionMode: EditActionModeCallback? = null
        private set

    /** The action mode on screen, so [closeDocument] and [onDestroy] can take it down with them. */
    private var currentActionMode: SupportActionMode? = null

    lateinit var crashManager: CrashManager
        private set

    lateinit var analyticsManager: AnalyticsManager
        private set

    private lateinit var adManager: AdManager
    private lateinit var billingManager: BillingManager
    private lateinit var printingManager: PrintingManager

    private var lastUri: Uri? = null
    private var loadOnStart: Uri? = null
    private var lastSaveUri: Uri? = null

    // back returns to the calling app for these, rather than to the landing screen
    private var documentOpenedExternally = false

    // set before we start an activity of our own, so coming back from it is not counted as
    // the user opening the app. saved, or a rotation under the picker resets it
    private var leftForOwnActivity = false

    // requestReviewFlow answers asynchronously, so a second qualifying moment before recordAsk
    // lands would pass isEarned again. never reset: one hand-off per activity is plenty
    private var reviewRequested = false
    private var reviewWaitingForConsent = false

    // fetched while an externally opened document is read: back must not wait on the network
    private var preparedReview: InAppReview.Prepared? = null

    /** The trial's start or end screen while it is up. */
    private var trialDialog: AlertDialog? = null

    /** A dialog the trial's screens wait for, such as why a document failed to open. */
    private var heldBy: android.app.Dialog? = null

    /**
     * What's new is due and the app came from its icon. It waits for the home screen and for the
     * trial, and a trial screen at this launch puts it off to the next one.
     */
    private var whatsNewWaiting = false

    // set by "Support us with ads", and thanked for once the consent flow has settled
    private var thankForAds = false

    // the end screen comes back on every resume until answered, and is counted once per launch
    private var trialEndReported = false

    /**
     * Loads and saves the open document. Scoped to the activity, so it survives a configuration
     * change and [DocumentFragment] finds it already there rather than waiting for a binding.
     */
    lateinit var documentLoader: DocumentLoader
        private set

    /** Each half has a loader, and a server, of its own. */
    fun loaderOf(fragment: DocumentFragment): DocumentLoader =
        if (fragment.tag == SECOND_FRAGMENT_TAG)
            ViewModelProvider(this)[SECOND_FRAGMENT_TAG, DocumentLoader::class.java]
        else documentLoader

    fun isFocused(fragment: DocumentFragment): Boolean =
        documentFragment == null || documentFragment === fragment

    // ACTION_OPEN_DOCUMENT, dispatched to a file manager the user picked
    private val openDocumentLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            OpenFileIdling.decrement()

            val data = result.data
            if (result.resultCode != Activity.RESULT_OK || data == null) {
                return@registerForActivityResult
            }

            val uri = data.data ?: return@registerForActivityResult

            crashManager.log("open document result")

            loadUri(uri)
        }

    // ACTION_CREATE_DOCUMENT, the target the current document is saved to
    private val createDocumentLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val saved = savingFile
            savingFile = null
            val outFile = result.data?.data
            if (result.resultCode != Activity.RESULT_OK || outFile == null) {
                loadStale()
                return@registerForActivityResult
            }

            PersistedUriPermissions.takeRead(this, outFile)

            // another app can have opened another document over the picker
            val fragment = documentFragments.firstOrNull { saved != null && it.cacheUri == saved }
            if (fragment == null) {
                onSaveFailed(outFile)
                SnackbarHelper.show(
                    this,
                    R.string.toast_error_save_failed,
                    null,
                    isIndefinite = true,
                    isError = true,
                )
                return@registerForActivityResult
            }

            if (isFocused(fragment)) {
                lastSaveUri = outFile
            }
            fragment.save(outFile)
        }

    /** The copy of the document a place is being picked for. */
    private var savingFile: Uri? = null

    /**
     * Loads what was on screen as the process ended. The document a place is being picked for waits
     * for that: its edits are still here. The window can have come back too narrow for two.
     */
    private fun loadStale() {
        for (fragment in documentFragments.filter { it.isStale }) {
            if (savingFile != null && fragment.cacheUri == savingFile) {
                continue
            }
            if (fragment !== documentFragment && !hasRoomForTwo) {
                leaveHalf(fragment)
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
        if (isFocused(fragment)) {
            lastUri = uri
        }
    }

    /** Back ends the edit mode in the window's callback, before the activity hears of the key. */
    private fun closeOverviewBeforeEditMode() {
        val callback = window.callback
        window.callback =
            object : Window.Callback by callback {
                override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                    val isBack = event.keyCode == KeyEvent.KEYCODE_BACK
                    if (isBack && currentActionMode != null) {
                        if (event.action == KeyEvent.ACTION_DOWN) {
                            closesOverview = documentFragment?.fillsWithOverview == true
                        }
                        if (closesOverview) {
                            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                                documentFragment?.closeFullOverview()
                            }
                            return true
                        }
                    }

                    return callback.dispatchKeyEvent(event)
                }

                // defaults of the interface, which the delegation leaves out
                override fun onProvideKeyboardShortcuts(
                    data: List<KeyboardShortcutGroup>?,
                    menu: Menu?,
                    deviceId: Int,
                ) = callback.onProvideKeyboardShortcuts(data, menu, deviceId)

                override fun onPointerCaptureChanged(hasCapture: Boolean) =
                    callback.onPointerCaptureChanged(hasCapture)
            }
    }

    private var closesOverview = false

    override fun onCreate(savedInstanceState: Bundle?) {
        // before super: appcompat applies a mode the moment it is told, so setting it afterwards
        // recreates the activity that has just been created
        delegate.localNightMode = NightModeSetting.mode(this)

        super.onCreate(savedInstanceState)

        setContentView(R.layout.main)
        closeOverviewBeforeEditMode()

        onBackPressedDispatcher.addCallback(this, backCallback)

        // before the fragments below: a restored DocumentFragment reaches for it in onViewCreated
        documentLoader = ViewModelProvider(this)[DocumentLoader::class.java]

        handler = Handler(Looper.getMainLooper())

        adContainer = findViewById(R.id.ad_container)
        landingContainer = findViewById(R.id.landing_container)
        documentContainer = findViewById(R.id.document_container)
        documentTabs = findViewById(R.id.open_document_tabs)
        documentTabs.listener = tabsListener
        for (tag in HALVES.keys) {
            findViewById<DocumentHalf>(HALVES.getValue(tag)).onTouched = {
                (supportFragmentManager.findFragmentByTag(tag) as DocumentFragment?)?.let {
                    focus(it)
                }
            }
        }

        applyWindowInsets()

        if (supportFragmentManager.findFragmentByTag(LandingFragment.FRAGMENT_TAG) == null) {
            supportFragmentManager
                .beginTransaction()
                .replace(R.id.landing_container, LandingFragment(), LandingFragment.FRAGMENT_TAG)
                .commitNow()
        }

        printingManager = PrintingManager()
        initializeManagers()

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

        documentFragment = focusedFragment(savedInstanceState?.getString(SAVED_KEY_FOCUSED))

        if (savedInstanceState != null) {
            documentOpenedExternally =
                savedInstanceState.getBoolean(SAVED_KEY_OPENED_EXTERNALLY, false)
            leftForOwnActivity =
                savedInstanceState.getBoolean(SAVED_KEY_LEFT_FOR_OWN_ACTIVITY, false)
            @Suppress("DEPRECATION") // the typed getParcelable overload needs API 33
            savingFile = savedInstanceState.getParcelable(SAVED_KEY_SAVING_FILE)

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
            whatsNewWaiting =
                WhatsNew.isDue(this) &&
                    savedInstanceState == null &&
                    data == null &&
                    intent.action == Intent.ACTION_MAIN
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

        documentFragment = focusedFragment(documentFragment?.tag)

        if (documentFragment != null) {
            landingContainer.visibility = View.GONE
            documentContainer.visibility = View.VISIBLE

            landingFragment?.setLandingVisible(false)
        }

        for (id in shownIds) {
            OpenDocuments.byId(this, id)?.window = this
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
                askForReviewIfEarned()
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
        val now = System.currentTimeMillis()
        val shown = shownIds.mapNotNull { OpenDocuments.byId(this, it) }
        shown.forEach { it.seen = now }
        if (shown.isNotEmpty()) {
            OpenDocuments.changed(this)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)

        outState.putString(SAVED_KEY_FOCUSED, documentFragment?.tag)

        outState.putParcelable(SAVED_KEY_LAST_CACHE_URI, lastUri)
        outState.putParcelable(SAVED_KEY_SAVING_FILE, savingFile)
        outState.putBoolean(SAVED_KEY_OPENED_EXTERNALLY, documentOpenedExternally)
        outState.putBoolean(SAVED_KEY_LEFT_FOR_OWN_ACTIVITY, leftForOwnActivity)
        outState.putBoolean(SAVED_KEY_PRESENTING, presenting)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)

        // the banner's size follows the orientation; the consent flow behind it does not
        adManager.refreshAds()

        editActionMode?.layOut()

        val other = otherFragment
        if (other != null && !hasRoomForTwo) {
            leaveHalf(other)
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

    private val hasRoomForTwo: Boolean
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
                isFocused(documentFragment) && !documentFragment.isApartFromOriginal
            } ?: documentFragment.writableOriginal()
        if (lastSaveUri != null && !asCopy) {
            documentFragment.save(lastSaveUri)

            return
        }

        try {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            intent.addCategory(Intent.CATEGORY_OPENABLE)

            intent.type = documentFragment.lastFileType

            // the picker opens with an empty name field otherwise, and what the user wants to
            // call the copy is almost always what the document is already called
            documentFragment.lastFilename?.let { intent.putExtra(Intent.EXTRA_TITLE, it) }

            leftForOwnActivity = true
            savingFile = documentFragment.cacheUri
            createDocumentLauncher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            // a device with nothing handling ACTION_CREATE_DOCUMENT - there is nowhere to save to
            savingFile = null
            crashManager.log(e)
        }
    }

    private fun initializeManagers() {
        // the play services dialog can bring us back here; the first manager still owns a slot,
        // and the first billing manager a connection
        if (::adManager.isInitialized) {
            adManager.destroyAds()
        }
        if (::billingManager.isInitialized) {
            billingManager.destroy()
        }

        // the ad and consent sdks are the only thing left that needs play services on the device,
        // and a flavor without them never asks - the dialog would offer a fix for nothing
        val adsAvailable =
            Features.withAds && PlayServices.isAvailableOrOffersFix(this, GOOGLE_REQUEST_CODE)

        crashManager = CrashManager()
        crashManager.initialize()

        analyticsManager = AnalyticsManager()
        analyticsManager.initialize(this)

        adManager = AdManager()
        adManager.setEnabled(adsAvailable && !Features.adsOff)
        adManager.setAdContainer(adContainer)
        // the landing screen is drawn long before the consent update comes back, and the privacy
        // options row only exists once it has
        adManager.setConsentListener {
            refreshLanding()

            // also after the privacy options form, which may have been over a due screen
            showTrialScreenIfDue()

            if (reviewWaitingForConsent) {
                reviewWaitingForConsent = false
                if (
                    documentFragment == null &&
                        settingsFragment == null &&
                        lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                ) {
                    askForReviewIfEarned()
                }
            }

            if (thankForAds) {
                thankForAds = false

                SnackbarHelper.show(
                    this,
                    R.string.trial_ads_thanks,
                    null,
                    isIndefinite = false,
                    isError = false,
                )
            }
        }
        adManager.setPurchaseListener { offerPass(null) }
        adManager.initialize(this, analyticsManager, crashManager)

        billingManager = BillingManager()
        billingManager.setEnabled(adsAvailable)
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
                trialDialog?.dismiss()
            }

            refreshLanding()

            showTrialScreenIfDue()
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
            initializeManagers()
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
        if (checkpointDialog?.isShowing == true) {
            // the other half has lost edits too
            if (fragment != null) {
                nextOffer = { offerCheckpoint(checkpoint, fragment) }
            }

            return
        }

        analyticsManager.report("checkpoint_offer")

        checkpointDialog =
            AlertDialog.Builder(this)
                .setTitle(checkpoint.filename)
                .setMessage(
                    getString(
                        R.string.checkpoint_offer,
                        CheckpointTime.format(this, checkpoint.time),
                    )
                )
                .setPositiveButton(R.string.checkpoint_restore) { _, _ ->
                    analyticsManager.report("checkpoint_restore")

                    if (fragment != null) {
                        focus(fragment)
                    }
                    currentActionMode?.finish()
                    restore(checkpoint)
                }
                .setNegativeButton(R.string.alert_discard_changes) { _, _ ->
                    analyticsManager.report("checkpoint_discard")

                    val half = fragment ?: documentFragment
                    if (half?.shows(checkpoint) == true) {
                        // the page shows an older state of these edits
                        half.forgetDiscardedEdits()
                        half.discardEdits()
                    } else {
                        Checkpoints.delete(this, checkpoint.id)
                    }
                    OpenDocuments.forgetCheckpoint(this, checkpoint.id)
                }
                .setOnDismissListener {
                    val next = nextOffer
                    nextOffer = null
                    // posted: the answer to this one comes first
                    handler.post { next?.invoke() }
                }
                // the next edit on an older state would replace the newer one
                .setCancelable((fragment ?: documentFragment)?.shows(checkpoint) != true)
                .show()
    }

    /** At a start that opens no document, the edits of any are offered, once in a run. */
    private fun offerCheckpointAtStart() {
        if (documentFragment != null || trialScreenPending()) {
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
                null,
                isIndefinite = true,
                isError = true,
            )
        } else if (saysChanged) {
            sayOriginalChanged(fragment)
        }

        if (saveWhenShown == fragment.openId) {
            if (!saysGone) {
                fragment.saveWhenLoaded()
            }
            saveWhenShown = null
        }
    }

    /** The edits of [fragment] are of an older file than the original is now. */
    fun sayOriginalChanged(fragment: DocumentFragment) {
        SnackbarHelper.show(
            this,
            getString(R.string.action_save_copy),
            getString(R.string.checkpoint_original_changed, fragment.lastFilename.orEmpty()),
            { fragment.prepareSave { requestSave(fragment, asCopy = true) } },
            isIndefinite = true,
            isError = false,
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
        val shown = documentFragments.firstOrNull { open != null && it.openId == open.id }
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
            showOpenDocument(open.id)

            return
        }

        leaveShown {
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

        var documentFragment = this.documentFragment
        if (documentFragment == null) {
            landingContainer.visibility = View.GONE
            documentContainer.visibility = View.VISIBLE

            landingFragment?.setLandingVisible(false)

            // the manager can still be holding one the field has not been handed yet, e.g. after
            // the process was recreated - taking that one keeps whatever it had already loaded
            documentFragment = focusedFragment(null) ?: addHalf(DOCUMENT_FRAGMENT_TAG)

            this.documentFragment = documentFragment
            showHalves()
        }

        return documentFragment
    }

    /** The document on screen makes room, unless there are edits that could not be kept. */
    private fun leaveShown(then: () -> Unit) {
        if (isLeaving) {
            afterLeaving = then

            return
        }

        val fragment = documentFragment
        if (fragment == null) {
            then()

            return
        }

        isLeaving = true
        afterLeaving = then
        fragment.leave { left ->
            isLeaving = false
            val next = afterLeaving
            afterLeaving = null
            if (!left) {
                saveWhenShown = null
            } else if (next != null && !isFinishing && !isDestroyed) {
                if (fragment in documentFragments) {
                    // the other half may have been touched meanwhile, and was not left
                    focus(fragment)
                    next()
                } else {
                    leaveShown(next)
                }
            }
        }
    }

    /** Shows the open document [id], in place of the one on screen where it is not itself there. */
    fun showOpenDocument(id: String) {
        val open = OpenDocuments.byId(this, id) ?: return
        val shown = documentFragments.firstOrNull { it.openId == id }
        if (shown != null) {
            focus(shown)
            shown.askForPasswordAgain()

            return
        }

        val window = open.window
        if (window != null && window !== this) {
            window.handOver(id, discard = false) { left ->
                if (left) {
                    open.window = null
                    open.session = null
                    showOpenDocument(id)
                } else {
                    saveWhenShown = null
                }
            }

            return
        }
        if (window == null && open.session != null) {
            // its last window just went, and may still owe the edits
            Checkpoints.settle { if (!isDestroyed) showOpenDocument(id) }

            return
        }

        analyticsManager.report("open_document_shown")
        leaveShown {
            val external = documentOpenedExternally && documentFragment != null
            prepareToShow(open.uri, external).reopen(open)
        }
    }

    /** The one shown before, of those that are not on screen. One in another window comes last. */
    private fun previousDocument(): OpenDocument? =
        OpenDocuments.all(this)
            .filter { it.id !in shownIds }
            .maxWithOrNull(compareBy<OpenDocument> { it.window == null }.thenBy { it.seen })

    /** Closes the open document [id], which asks about edits no save has written. */
    fun closeOpenDocument(id: String) {
        val open = OpenDocuments.byId(this, id) ?: return
        analyticsManager.report("open_document_closed")

        val shown = documentFragments.firstOrNull { it.openId == id }
        if (shown != null) {
            focus(shown)
            shown.askForEdits { isEdited ->
                confirmLeavingEdits(isEdited = { isEdited }) { closeShown(shown) }
            }

            return
        }

        if (!open.hasUnsavedEdits) {
            discardOpenDocument(open)

            return
        }

        askAboutEdits(
            open.file.filename,
            save = {
                saveWhenShown = id
                showOpenDocument(id)
            },
            discard = { discardOpenDocument(open) },
        )
    }

    private fun discardOpenDocument(open: OpenDocument) {
        val checkpoint = open.checkpoint ?: open.session
        val window = open.window
        OpenDocuments.remove(this, open.id)
        if (window != null) {
            window.handOver(open.id, discard = true) {}
        } else if (checkpoint != null) {
            Checkpoints.settle { Checkpoints.delete(applicationContext, checkpoint) }
        }
    }

    /** The document shown before takes the place of the closed one. */
    private fun closeShown(fragment: DocumentFragment) {
        // not one that another window shows, which would be left without it
        val previous = previousDocument()?.takeIf { it.window == null }
        if (otherFragment != null || previous == null) {
            closeDocument()

            return
        }

        OpenDocuments.remove(this, fragment.openId)
        fragment.letGo()
        showOpenDocument(previous.id)
    }

    override fun handOver(id: String, discard: Boolean, onLeft: (Boolean) -> Unit) {
        val fragment = documentFragments.firstOrNull { it.openId == id }
        if (fragment == null) {
            onLeft(true)

            return
        }
        if (discard) {
            fragment.letGo()
            removeHalf(fragment)
            onLeft(true)

            return
        }

        fragment.leave { left ->
            if (left && !isDestroyed) {
                removeHalf(fragment)
            }
            onLeft(left)
        }
    }

    private val tabsListener =
        object : DocumentTabs.Listener {
            override fun onTabClicked(id: String) = showOpenDocument(id)

            override fun onTabClosed(id: String) = closeOpenDocument(id)

            override fun onListClicked() = listOpenDocuments()

            override fun onSideBySideClicked() = toggleSideBySide()
        }

    private fun listOpenDocuments() {
        analyticsManager.report("open_documents")

        openDocumentsSheet?.dismiss()
        openDocumentsSheet = OpenDocumentsSheet(this).also { it.show() }
    }

    /** The tabs for the bar of the edit mode, where there are any. */
    fun newTabsForBar(): DocumentTabs? {
        tabsInBar =
            if (hasTabs)
                DocumentTabs(this).also {
                    it.layoutParams =
                        ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                    it.listener = tabsListener
                }
            else null
        handler.post { showOpenDocuments() }

        return tabsInBar
    }

    private val hasTabs: Boolean
        get() = isWide && documentFragment != null && OpenDocuments.all(this).size > 1

    /** The tabs or the number, the dots and the home screen follow the open documents. */
    private fun showOpenDocuments() {
        val documents = OpenDocuments.all(this)
        val count = if (isWide) 0 else documents.size
        documentFragments.forEach { it.setOpenDocuments(count) }

        val inBar = tabsInBar
        documentTabs.visibility =
            if (hasTabs && inBar == null && !fullscreen && !presenting) View.VISIBLE else View.GONE
        if (hasTabs) {
            val state =
                DocumentTabs.State(
                    documents,
                    documentFragment?.openId,
                    shownIds.toSet(),
                    if (hasRoomForTwo) otherFragment != null else null,
                )
            (inBar ?: documentTabs).show(state)
        }

        if (documentFragment == null) {
            landingFragment?.refresh()

            // a window that was just closed may let go of its document after this one is up
            if (
                documents.any { it.isLost && it.checkpoint !in offeredCheckpoints } &&
                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            ) {
                offerCheckpointAtStart()
            }
        }
    }

    /** The half of [preferred], or whichever there is. */
    private fun focusedFragment(preferred: String?): DocumentFragment? {
        val fragments = documentFragments

        return fragments.firstOrNull { it.tag == preferred } ?: fragments.firstOrNull()
    }

    private fun addHalf(tag: String): DocumentFragment {
        val fragment = DocumentFragment()
        supportFragmentManager
            .beginTransaction()
            .replace(HALVES.getValue(tag), fragment, tag)
            // the window may be in the background once another one has handed the document over
            .commitNowAllowingStateLoss()

        return fragment
    }

    /** Takes [fragment] off the screen; the other half fills it, or else the home screen. */
    private fun removeHalf(fragment: DocumentFragment) {
        val other = documentFragments.firstOrNull { it !== fragment }
        if (other == null) {
            showLanding(keepMessage = false)

            return
        }

        endModeOf(fragment)
        // the window may be in the background, where another one took the document over
        supportFragmentManager.beginTransaction().remove(fragment).commitNowAllowingStateLoss()
        documentFragment = null
        focus(other)
        showHalves()
    }

    private fun leaveHalf(fragment: DocumentFragment) {
        fragment.leave { left ->
            if (left && !isDestroyed) {
                removeHalf(fragment)
            }
        }
    }

    /** Next to the document on screen goes the one shown before it. */
    private fun toggleSideBySide() {
        val other = otherFragment
        analyticsManager.report(if (other == null) "side_by_side" else "side_by_side_end")
        if (other != null) {
            leaveHalf(other)

            return
        }

        val shown = documentFragment ?: return
        val open = previousDocument() ?: return
        val window = open.window
        if (window != null && window !== this) {
            window.handOver(open.id, discard = false) { left ->
                if (left) {
                    open.window = null
                    open.session = null
                    toggleSideBySide()
                }
            }

            return
        }
        if (window == null && open.session != null) {
            Checkpoints.settle { if (!isDestroyed) toggleSideBySide() }

            return
        }

        val free = HALVES.keys.first { it != shown.tag }
        addHalf(free).reopen(open)
        showHalves()
    }

    private fun showHalves() {
        val isSplit = otherFragment != null
        for (fragmentTag in HALVES.keys) {
            val fragment = documentFragments.firstOrNull { it.tag == fragmentTag }
            val half: ViewGroup = findViewById(HALVES.getValue(fragmentTag))
            half.visibility = if (fragment == null) View.GONE else View.VISIBLE
            half.getChildAt(0).visibility =
                if (isSplit && fragment === documentFragment) View.VISIBLE else View.GONE
        }
        findViewById<View>(R.id.document_halves_divider).visibility =
            if (isSplit) View.VISIBLE else View.GONE
        updateDocumentActionsVisible()
        showOpenDocuments()
    }

    /** The bar and the strip go over to [fragment], the document last touched. */
    private fun focus(fragment: DocumentFragment) {
        val last = documentFragment
        if (last === fragment) {
            return
        }

        leavePresenting()
        if (last != null) {
            last.editWhenFocused = last.editWhenFocused || last.isEditing()
            endModeOf(last)
        }
        documentFragment = fragment
        lastSaveUri = null
        lastUri = OpenDocuments.byId(this, fragment.openId)?.uri
        fragment.takeTools()
        editIfDue(fragment)
        showHalves()
    }

    /** Ends the edit mode, or the reading aloud, of [fragment], which keeps its edits. */
    fun endModeOf(fragment: DocumentFragment) {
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

                offerSupport()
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
                if (fullscreen) {
                    analyticsManager.report("menu_fullscreen_leave")

                    leaveFullscreen()
                } else {
                    analyticsManager.report("menu_fullscreen_enter")

                    val insetsController =
                        WindowCompat.getInsetsController(window, window.decorView)
                    insetsController.systemBarsBehavior =
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    insetsController.hide(WindowInsetsCompat.Type.statusBars())

                    // delay offer to wait for fullscreen animation to finish
                    handler.postDelayed(
                        {
                            if (isFinishing) {
                                return@postDelayed
                            }

                            offerPurchase()
                        },
                        1000,
                    )
                }

                fullscreen = !fullscreen

                updateDocumentActionsVisible()
            }

            DocumentActions.ACTION_OPEN_ANOTHER -> {
                analyticsManager.report("menu_open_another")

                findDocument()
            }

            DocumentActions.ACTION_OPEN_DOCUMENTS -> listOpenDocuments()

            DocumentActions.ACTION_PREVIOUS_DOCUMENT ->
                previousDocument()?.let { showOpenDocument(it.id) }

            DocumentActions.ACTION_OVERVIEW -> {
                analyticsManager.report("menu_overview")

                documentFragment?.openOverview()
            }

            DocumentActions.ACTION_PRESENT -> {
                analyticsManager.report("menu_present")

                present()
            }

            DocumentActions.ACTION_NIGHT_MODE ->
                confirmLeavingEdits(documentFragments) {
                    val night = !NightModeSetting.isNight(this)

                    analyticsManager.report(
                        if (night) "menu_night_mode_enter" else "menu_night_mode_leave"
                    )

                    // Changing the theme recreates the WebView and loses any unsaved edits.
                    delegate.localNightMode = NightModeSetting.setNight(this, night)
                }

            DocumentActions.ACTION_DOCUMENT_DARKENING -> {
                analyticsManager.report("menu_document_darkening")

                documentFragment?.toggleDarkening()
            }

            DocumentActions.ACTION_PAGE_MARGINS ->
                confirmLeavingEdits {
                    val margins = !PaginationSetting.isEnabled(this)

                    analyticsManager.report(
                        if (margins) "menu_page_margins_on" else "menu_page_margins_off"
                    )

                    PaginationSetting.setEnabled(this, margins)

                    documentFragment?.renderAgain()
                }

            DocumentActions.ACTION_PAGE_BY_PAGE -> {
                analyticsManager.report("menu_page_by_page")

                // a render of its own, like Present, which the page's edits do not survive
                confirmLeavingEdits { documentFragment?.togglePageByPage() }
            }

            DocumentActions.ACTION_PRINT -> {
                analyticsManager.report("menu_print")

                val original = documentFragment?.printableOriginal()
                if (original != null) {
                    printingManager.print(this, original)
                } else {
                    documentFragment?.pageView?.let { pageView ->
                        val pageSize = documentFragment.pageSize
                        pageView.preparePrint { finished ->
                            printingManager.print(this, pageView, pageSize, finished)
                        }
                    }
                }
            }

            DocumentActions.ACTION_TTS -> {
                analyticsManager.report("menu_tts")

                documentFragment?.pageView?.let { pageView ->
                    val ttsActionMode =
                        TtsActionModeCallback(this, pageView, documentFragment.locale, crashManager)
                    this.ttsActionMode = ttsActionMode

                    currentActionMode = startSupportActionMode(ttsActionMode)
                }
            }

            DocumentActions.ACTION_EDIT_ENCRYPTED -> {
                analyticsManager.report("menu_edit_encrypted")

                SnackbarHelper.show(
                    this,
                    R.string.edit_refused_encrypted,
                    null,
                    isIndefinite = false,
                    isError = false,
                )
            }

            DocumentActions.ACTION_EDIT -> {
                analyticsManager.report("menu_edit")

                // the button stands on the core's answer, and every edition opens what it
                // names: what lite does not sell is the tool, which says so in the strip
                val kind = documentFragment?.editingKind ?: return
                if (!Features.offersEditing(kind)) {
                    return
                }

                documentFragment?.let { fragment ->
                    val editActionMode = EditActionModeCallback(this, fragment)
                    this.editActionMode = editActionMode

                    currentActionMode = startSupportActionMode(editActionMode)
                }
            }
        }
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
            {
                analyticsManager.report("present_offer_clicked")

                offerPass(null)
            },
            isIndefinite = true,
            isError = false,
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
        val isVisible = actionModes == 0 && !fullscreen && !presenting
        for (fragment in documentFragments) {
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
        tabsInBar = null
        showOpenDocuments()

        // what waited for the edit or the reading to end; posted, as the fragment hears of it too
        handler.post { showTrialScreenIfDue() }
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

    /**
     * Whether "Support the app" is offered: in lite while the pass is for sale, and always in foss.
     * Queried after manager initialization and Play Services retries.
     */
    fun offersSupport(): Boolean =
        when {
            !Features.promotesSupport -> false
            Features.withAds -> ::billingManager.isInitialized && billingManager.offersPass()
            else -> true
        }

    /** Reads the trial's phase again, never under an open document; the counters follow. */
    private fun recheckTrial() {
        if (!::billingManager.isInitialized) {
            return
        }

        billingManager.recheckTrial()
        refreshLanding()
    }

    /** Keeps the trial's screens back while [dialog] is up, and checks for them once it closes. */
    fun holdTrialScreens(dialog: android.app.Dialog) {
        heldBy = dialog

        dialog.setOnDismissListener {
            if (heldBy === dialog) {
                heldBy = null
            }

            showTrialScreenIfDue()
        }
    }

    /** The pro trial's days left while it runs, rounded up; null otherwise. */
    fun trialDaysLeft(): Int? =
        if (::billingManager.isInitialized) billingManager.trialDaysLeft() else null

    /**
     * The trial's screens: the start once, and the end until one of its answers is picked - also
     * after "Pay once" or a purchase that did not go through, when the user comes back. Over a
     * document only once it has rendered, and never in the edit mode.
     */
    private fun showTrialScreenIfDue() {
        if (
            trialDialog != null ||
                heldBy?.isShowing == true ||
                isFinishing ||
                isDestroyed ||
                !::billingManager.isInitialized ||
                !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        ) {
            return
        }

        val documentFragment = this.documentFragment
        if (
            loadOnStart != null ||
                ttsActionMode != null ||
                (documentFragment != null &&
                    (!documentFragment.isShowingDocument() || documentFragment.isEditing()))
        ) {
            return
        }

        when {
            billingManager.isTrialIntroDue() -> showTrialIntro()
            billingManager.isTrialEndDue() -> showTrialEnd()
            else -> showWhatsNewIfDue()
        }
    }

    /**
     * One screen opens by itself per launch: the consent form, else the trial's, else this one. The
     * consent flow calls back here once it has settled, and a form it showed was the screen.
     */
    private fun showWhatsNewIfDue() {
        if (
            !whatsNewWaiting ||
                billingManager.isTrialScreenPending() ||
                (::adManager.isInitialized && adManager.isConsentPending)
        ) {
            return
        }

        // a document opened first, or the consent form: the next launch from the icon
        whatsNewWaiting = false
        if (documentFragment != null || (::adManager.isInitialized && adManager.askedThisLaunch)) {
            return
        }

        showWhatsNew(onRequest = false)
    }

    /**
     * Most documents arrive from other apps, and the pages wait for a launch from the icon that may
     * never come. A bar over the document points at them instead, once per release.
     */
    private fun hintWhatsNewIfDue() {
        if (
            !documentOpenedExternally ||
                documentFragment?.isEditing() == true ||
                trialScreenPending() ||
                consentBlocksPrompts() ||
                // the document's own bar, such as a sheet cut short or the offer to reopen it,
                // came first and matters more; the hint waits for the next document
                SnackbarHelper.isShowing() ||
                !WhatsNew.isHintDue(this)
        ) {
            return
        }

        WhatsNew.markHinted(this)
        analyticsManager.report("whats_new_hint")
        SnackbarHelper.show(
            this,
            R.string.whats_new_hint,
            R.string.whats_new_hint_see,
            {
                analyticsManager.report("whats_new_hint_open")
                showWhatsNew(onRequest = true)
            },
            false,
            false,
        )
    }

    /** Coming back from the pages is not the user opening the app, see [askForReviewIfEarned]. */
    fun showWhatsNew(onRequest: Boolean) {
        // over a document onStart does not read the flag, and it would skip a later ask
        leftForOwnActivity = documentFragment == null
        startActivity(WhatsNewActivity.intent(this, onRequest))
    }

    private fun showTrialIntro() {
        whatsNewWaiting = false
        val message =
            listOf(
                    R.string.trial_start_body,
                    R.string.trial_start_after,
                    R.string.trial_privacy,
                )
                .joinToString("\n\n") { getString(it) }

        trialDialog =
            AlertDialog.Builder(this)
                .setTitle(R.string.trial_start_title)
                .setMessage(message)
                .setPositiveButton(R.string.trial_got_it, null)
                // back and a tap outside close it too
                .setOnDismissListener {
                    trialDialog = null

                    billingManager.setTrialIntroShown()
                }
                .show()
    }

    /**
     * The purchase sheet once the trial is over, with "Support us with ads" in place of "Not now".
     * It is not cancelable, and returns until an answer is picked. An old ad removal has no ads to
     * choose, and closes it instead.
     */
    private fun showTrialEnd() {
        whatsNewWaiting = false
        if (!trialEndReported) {
            trialEndReported = true

            analyticsManager.report("trial_end_shown")
        }

        val offersAds = billingManager.trialEndOffersAds()

        val view = layoutInflater.inflate(R.layout.dialog_pass, null)
        val lead = view.findViewById<TextView>(R.id.pass_lead)
        lead.setText(R.string.trial_end_body)
        lead.visibility = View.VISIBLE
        view.findViewById<View>(R.id.pass_why).visibility = View.GONE
        view.findViewById<View>(R.id.pass_privacy).visibility = View.VISIBLE

        val builder =
            AlertDialog.Builder(this)
                .setTitle(R.string.trial_end_title)
                .setView(view)
                .setCancelable(false)
                .setOnDismissListener { trialDialog = null }
        if (!offersAds) {
            builder.setNegativeButton(R.string.trial_end_close) { _, _ ->
                analyticsManager.report("trial_end_closed")

                billingManager.settleTrial()
                refreshLanding()
            }
        }

        val dialog = builder.show()
        trialDialog = dialog

        bindPassButtons(view, dialog, null)

        if (offersAds) {
            val adsButton = view.findViewById<View>(R.id.pass_ads)
            adsButton.visibility = View.VISIBLE
            view.findViewById<View>(R.id.pass_ads_note).visibility = View.VISIBLE

            adsButton.setOnClickListener {
                analyticsManager.report("trial_chose_ads")

                thankForAds = true
                billingManager.chooseAds()

                dialog.dismiss()
                refreshLanding()
            }
        }
    }

    /** The pass in lite, the sponsors anywhere else. */
    fun offerSupport() {
        if (Features.withAds) {
            offerPass(null)
        } else {
            openSponsorPage()
        }
    }

    /**
     * Ad privacy settings: in the app with ads, always, trial and pass included, as on ios. Never
     * in the others. A tap brings the form, or says there is none to show where the phone is.
     */
    fun offersPrivacyOptions(): Boolean = Features.withAds && ::adManager.isInitialized

    /** Only from a tap - the sdk preloads the form for exactly this. */
    fun showPrivacyOptions() {
        adManager.showPrivacyOptions()
    }

    /** The pro app's listing: the way to pay once, and the edition without the ads sdk. */
    /** Whether the listing opened: a device can have nothing that takes the link. */
    fun openProListing(): Boolean {
        analyticsManager.report(AnalyticsConstants.EVENT_ADD_TO_CART)

        // the play listing id is the applicationId, not the renamed java package
        return try {
            startActivity(
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse(
                        "https://play.google.com/store/apps/details?id=at.tomtasche.reader.pro"
                    ),
                )
            )

            true
        } catch (e: ActivityNotFoundException) {
            crashManager.log(e)

            false
        }
    }

    /**
     * Offers the yearly pass, with a link to the pro app beside it. Lite only. From the gate,
     * [feature] says what was just tried; null from every other way in.
     */
    fun offerPass(feature: ProFeature?) {
        if (feature != null) {
            // the names OpenDocument.ios reports the same gate under
            analyticsManager.report("pro_gate_shown", "feature", feature.name.lowercase())
        } else {
            analyticsManager.report("pass_shown")
        }

        val view = layoutInflater.inflate(R.layout.dialog_pass, null)
        val featureView = view.findViewById<TextView>(R.id.pass_feature)

        if (feature != null) {
            featureView.setText(feature.message)
            featureView.visibility = View.VISIBLE
        }

        // during the trial the sheet is the counter's, and says what subscribing keeps
        val trialDays = billingManager.trialDaysLeft()
        if (trialDays != null) {
            val lead = view.findViewById<TextView>(R.id.pass_lead)
            lead.setText(R.string.trial_pass_line)
            lead.visibility = View.VISIBLE
        }

        val dialog =
            AlertDialog.Builder(this)
                .setTitle(
                    when {
                        feature != null -> getString(R.string.pro_offer_title)
                        trialDays != null ->
                            resources.getQuantityString(
                                R.plurals.trial_counter,
                                trialDays,
                                trialDays,
                            )
                        else -> getString(R.string.pass_title)
                    }
                )
                .setView(view)
                .setNegativeButton(R.string.not_now, null)
                .show()

        bindPassButtons(view, dialog, feature)
    }

    /** The two ways to pay on the purchase sheet: the pass, and the pro app's listing. */
    private fun bindPassButtons(view: View, dialog: AlertDialog, feature: ProFeature?) {
        val buyButton = view.findViewById<Button>(R.id.pass_buy)
        val proButton = view.findViewById<View>(R.id.pass_get_pro)

        // the button is up from the start, and shows the price once play gives one. without play,
        // a tap says so
        billingManager.queryPassPrice { price ->
            if (price == null || !dialog.isShowing) {
                return@queryPassPrice
            }

            buyButton.text = getString(R.string.pass_buy, price)
        }

        buyButton.setOnClickListener {
            analyticsManager.report("pass_tapped", "feature", feature?.name?.lowercase() ?: "none")
            if (feature != null) {
                // the gate's purchase, as OpenDocument.ios reports it
                analyticsManager.report("pro_gate_tapped", "feature", feature.name.lowercase())
            }

            dialog.dismiss()

            billingManager.buyPass(this) {
                SnackbarHelper.show(
                    this,
                    R.string.pass_unavailable,
                    null,
                    isIndefinite = false,
                    isError = true,
                )
            }
        }

        proButton.setOnClickListener {
            if (feature != null) {
                analyticsManager.report("pro_gate_tapped", "feature", feature.name.lowercase())
            }

            // the sheet stays up until the listing is: the end screen leaves no moment without it,
            // and stays where nothing takes the link
            if (openProListing()) {
                dialog.dismiss()
            }
        }
    }

    /**
     * Says thank you after a purchase, or that a purchase is restored, and gives the open document
     * the editing scope that pro brings.
     */
    private fun onUnlocked(purchased: Boolean) {
        analyticsManager.report(if (purchased) "pass_unlocked" else "pass_restored")

        val editing = documentFragment?.isEditing() == true

        // first: rendering again dismisses whatever snackbar is up
        documentFragments.forEach { it.onUnlocked() }

        SnackbarHelper.show(
            this,
            when {
                purchased && editing -> R.string.pass_unlocked_editing
                purchased -> R.string.pass_unlocked
                editing -> R.string.pass_restored_editing
                else -> R.string.pass_restored
            },
            null,
            isIndefinite = false,
            isError = false,
        )
    }

    /** What pro adds, as the reader runs into it. */
    enum class ProFeature(@param:StringRes val message: Int) {
        /** Formatting text past the highlighter, and starting or joining a paragraph. */
        FORMATTING(R.string.pro_offer_formatting),

        /** Formatting cells past the fill. */
        SHEET(R.string.pro_offer_sheet),

        /** Marking up a pdf past the highlighter. */
        PDF(R.string.pro_offer_markup),

        /** Formatting a presentation, and adding, deleting or moving its slides. */
        SLIDES(R.string.pro_offer_slides),

        /** A document of one's own from New. */
        NEW_DOCUMENT(R.string.pro_offer_new_document),
    }

    /** What [offerPass] is for a build with nothing to sell. */
    fun openSponsorPage() {
        analyticsManager.report(AnalyticsConstants.EVENT_ADD_TO_CART)

        startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/sponsors/opendocument-app"))
        )
    }

    /**
     * The slides one at a time as the page plays them, landscape, with no bars and no buttons. Back
     * leaves; a swipe from an edge brings the bars back for a moment.
     */
    private fun present() {
        val documentFragment = this.documentFragment ?: return

        leaveFullscreen()

        presenting = true
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE

        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insetsController.hide(WindowInsetsCompat.Type.systemBars())

        updateDocumentActionsVisible()

        // beside a camera cutout, where the page does not reach
        insetRoot.setBackgroundColor(Color.BLACK)
        documentFragment.setPresenting(true)
    }

    fun leavePresenting() {
        if (!presenting) {
            return
        }

        presenting = false
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

        WindowCompat.getInsetsController(window, window.decorView)
            .show(WindowInsetsCompat.Type.systemBars())

        updateDocumentActionsVisible()

        insetRoot.setBackgroundColor(Color.TRANSPARENT)
        documentFragment?.setPresenting(false)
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

    private fun leaveFullscreen() {
        if (!fullscreen) {
            return
        }

        WindowCompat.getInsetsController(window, window.decorView)
            .show(WindowInsetsCompat.Type.statusBars())

        fullscreen = false

        updateDocumentActionsVisible()

        analyticsManager.report("fullscreen_end")
    }

    /** Closes [fragment] while retaining the failure snackbar and its reopen action. */
    fun closeFailedDocument(fragment: DocumentFragment) {
        if (fragment !in documentFragments) {
            return
        }

        analyticsManager.report("close_failed_document")
        if (saveWhenShown == fragment.openId) {
            saveWhenShown = null
        }

        closeDocument(fragment, hasFailed = true)

        // what was edited in it, if the page was lost on the way
        offerCheckpointAtStart()
    }

    /**
     * Asks before walking away from edits that are only in the pages of [fragments], then runs
     * [leave]. Saving does not also leave: it opens the create-document picker, which still needs
     * the page the edits come from.
     */
    fun confirmLeavingEdits(
        fragments: List<DocumentFragment> = listOfNotNull(documentFragment),
        isEdited: (DocumentFragment) -> Boolean = { it.hasUnsavedEdits() },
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

            askAboutEdits(
                fragment.lastFilename.takeIf { edited.size > 1 },
                save = { fragment.prepareSave { requestSave(fragment) } },
                discard = { askAbout(index + 1) },
            )
        }
        askAbout(0)
    }

    /** [name] says which document it is about, where that is not the one on screen. */
    private fun askAboutEdits(name: String?, save: () -> Unit, discard: () -> Unit) {
        analyticsManager.report("show_alert_unsaved_changes")

        val question = getString(R.string.alert_save_now)
        AlertDialog.Builder(this)
            .setTitle(R.string.alert_unsaved_changes)
            .setMessage(if (name == null) question else name + "\n\n" + question)
            .setPositiveButton(R.string.action_edit_save) { _, _ ->
                analyticsManager.report("alert_unsaved_changes_yes")

                save()
            }
            .setNegativeButton(R.string.alert_discard_changes) { _, _ ->
                analyticsManager.report("alert_unsaved_changes_no")

                discard()
            }
            .setNeutralButton(android.R.string.cancel, null)
            .show()
    }

    private fun consentBlocksPrompts() =
        ::adManager.isInitialized && (adManager.isConsentPending || adManager.askedThisLaunch)

    /** The trial's start or end screen is up or still to come: no review prompt beside it. */
    private fun trialScreenPending(): Boolean =
        trialDialog != null ||
            (::billingManager.isInitialized && billingManager.isTrialScreenPending())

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
        showTrialScreenIfDue()

        hintWhatsNewIfDue()

        if (
            !documentOpenedExternally ||
                reviewRequested ||
                trialScreenPending() ||
                !ReviewInvitation.isEarned(this)
        ) {
            return
        }

        reviewRequested = true
        preparedReview = InAppReview.prepare(this, analyticsManager)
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

    /**
     * The kinds New makes, in the format its switch is set to, which it keeps. Pro's in the free
     * app: the trial opens it, and after it the purchase sheet does instead.
     */
    fun offerNewDocument() {
        if (!Features.advancedEditing) {
            offerPass(ProFeature.NEW_DOCUMENT)

            return
        }

        val sheet = BottomSheetDialog(this)
        val content = layoutInflater.inflate(R.layout.dialog_new_document, null) as ViewGroup

        var office = NewDocument.office(this)
        val endings = mutableListOf<Pair<TextView, NewDocument.Kind>>()

        for (kind in NewDocument.KINDS) {
            val row = layoutInflater.inflate(R.layout.item_new_document, content, false)
            row.findViewById<ImageView>(R.id.new_document_icon).setImageResource(kind.icon)
            row.findViewById<TextView>(R.id.new_document_label).setText(kind.label)
            endings += row.findViewById<TextView>(R.id.new_document_ending) to kind
            row.setOnClickListener {
                sheet.dismiss()
                createDocument(kind.type(office), kind.label)
            }

            content.addView(row)
        }

        fun showEndings() {
            for ((ending, kind) in endings) ending.text = NewDocument.endingOf(kind.type(office))
        }
        showEndings()

        val format = content.findViewById<MaterialButtonToggleGroup>(R.id.new_document_format)
        format.addOnButtonCheckedListener { _, id, checked ->
            // the tick says which one is set, not only the shade
            format
                .findViewById<MaterialButton>(id)
                .setIconResource(if (checked) R.drawable.ic_check else 0)
            if (!checked) return@addOnButtonCheckedListener
            office = id == R.id.new_document_office
            NewDocument.setOffice(this, office)
            showEndings()
        }
        format.check(if (office) R.id.new_document_office else R.id.new_document_opendocument)

        sheet.setContentView(content)
        sheet.show()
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
                    null,
                    isIndefinite = false,
                    isError = true,
                )

                return
            }

        loadUri(uri, openedExternally = false, edit = true)
    }

    /** Deliberately not from [closeFailedDocument], the last moment on earth to ask for stars. */
    private fun askForReviewIfEarned() {
        if (
            reviewRequested ||
                whatsNewWaiting ||
                trialScreenPending() ||
                !ReviewInvitation.isEarned(this)
        ) {
            return
        }

        if (consentBlocksPrompts()) {
            reviewWaitingForConsent = adManager.isConsentPending && !adManager.askedThisLaunch
            return
        }

        reviewRequested = true
        InAppReview.request(this, analyticsManager) { ReviewInvitation.recordAsk(this) }
    }

    /** Closes the document last touched, for the other half or else the home screen. */
    private fun closeDocument() {
        documentFragment?.let { closeDocument(it, hasFailed = false) }
    }

    private fun closeDocument(fragment: DocumentFragment, hasFailed: Boolean) {
        val open = OpenDocuments.byId(this, fragment.openId)
        // one that failed to come back still has its edits, and the fragment sees to those of a
        // page that failed later
        if (open?.checkpoint != null) {
            open.window = null
        } else if (!hasFailed || open?.isDirty != true) {
            OpenDocuments.remove(this, open?.id)
        }

        if (documentFragments.size > 1) {
            removeHalf(fragment)
        } else {
            showLanding(keepMessage = hasFailed)
        }
    }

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
            supportFragmentManager.beginTransaction().remove(fragment).commitNowAllowingStateLoss()

            documentFragment = null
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
        handler.post { showTrialScreenIfDue() }

        analyticsManager.setCurrentScreen(this, "screen_main")
    }

    /**
     * The newest recent document the picker can be pointed at, so it opens in that folder rather
     * than in Recent. Only a document uri works; one handed over by ACTION_VIEW does not.
     */
    private fun lastPickedDocument(): Uri? =
        RecentDocumentsUtil.getRecentDocuments(this)
            .map { Uri.parse(it.uri) }
            .firstOrNull { DocumentsContract.isDocumentUri(this, it) }

    fun findDocument() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        // no EXTRA_MIME_TYPES: the picker leaves out what fails the filter rather than greying it,
        // and providers report types the core's table does not spell, so documents went missing
        intent.type = "*/*"

        lastPickedDocument()?.let { intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }

        intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        // Use the system picker for installed document providers.
        try {
            OpenFileIdling.increment()

            leftForOwnActivity = true
            openDocumentLauncher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            OpenFileIdling.decrement()

            crashManager.log(e)

            SnackbarHelper.show(
                this,
                R.string.crouton_error_open_app,
                { findDocument() },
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

        if (::adManager.isInitialized) {
            adManager.pauseAds()
        }

        super.onPause()
    }

    override fun onResume() {
        super.onResume()

        if (::billingManager.isInitialized) {
            if (documentFragment == null) {
                recheckTrial()
            }

            showTrialScreenIfDue()
        }
        offerCheckpointAtStart()

        if (::adManager.isInitialized) {
            adManager.resumeAds()
        }
    }

    override fun onDestroy() {
        // a ui mode change recreates the activity; the next one shows it again. not a dismissal
        // by the user, so the intro is not marked as seen
        trialDialog?.setOnDismissListener(null)
        trialDialog?.dismiss()
        trialDialog = null
        nextOffer = null
        checkpointDialog?.dismiss()
        checkpointDialog = null
        openDocumentsSheet?.dismiss()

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
        const val SAVED_KEY_SAVING_FILE = "SAVING_FILE"
        const val SAVED_KEY_OPENED_EXTERNALLY = "OPENED_EXTERNALLY"
        const val SAVED_KEY_PRESENTING = "PRESENTING"
        const val SAVED_KEY_LEFT_FOR_OWN_ACTIVITY = "LEFT_FOR_OWN_ACTIVITY"
        const val GOOGLE_REQUEST_CODE = 1993
        const val SAVED_KEY_FOCUSED = "FOCUSED"
        const val DOCUMENT_FRAGMENT_TAG = "document_fragment"
        const val SECOND_FRAGMENT_TAG = "second_document_fragment"

        /** The view each document is in, from the start side. */
        val HALVES =
            mapOf(
                DOCUMENT_FRAGMENT_TAG to R.id.document_half_first,
                SECOND_FRAGMENT_TAG to R.id.document_half_second,
            )

        /** From this width on, two documents fit side by side. */
        const val SIDE_BY_SIDE_DP = 800
    }
}
