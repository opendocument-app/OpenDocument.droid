package app.opendocument.droid.ui.widget

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PointF
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.Base64
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.Keep
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import app.opendocument.droid.background.CoreLoader
import app.opendocument.droid.background.EditingKind
import app.opendocument.droid.background.InsertedPicture
import app.opendocument.droid.background.ReadingPosition
import app.opendocument.droid.background.StreamUtil
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.ui.activity.DocumentFragment
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * The WebView the documents are displayed in, plus the javascript bridge the page talks back on.
 */
@SuppressLint("SetJavaScriptEnabled")
class PageView
@SuppressLint("AddJavascriptInterface")
constructor(context: Context, attributeSet: AttributeSet?) : WebView(context, attributeSet) {

    private lateinit var documentFragment: DocumentFragment
    private lateinit var crashManager: CrashManager

    /** Told what the page's editor reports, on the main thread - see [postMessage]. */
    var editingListener: EditingListener? = null

    /** Told what the page's search reports, on the main thread - see [postMessage]. */
    var searchListener: SearchListener? = null

    /** Told what the page's `odr.readAloud` sends, on the main thread - see [postMessage]. */
    var readAloudListener: ReadAloudListener? = null

    /**
     * The text size of the page on screen, or null where it has none: odrcore scales the text of a
     * text document only. Asked as each page finishes loading.
     */
    var textScale: Float? = null
        private set

    /** Told which page is shown, 0-based, as it changes: a sheet's place among the sheets. */
    var pageListener: ((Int) -> Unit)? = null

    /** Told when the page's answer to [textScale] arrives, or changes. */
    var textScaleListener: ((Float?) -> Unit)? = null

    /** What the page on screen takes while editing, or null until it has answered. */
    var offers: EditingTools.Offers? = null
        private set

    /** Told of each answer to [offers], and whether it is the first of the page that was loaded. */
    var offersListener: ((Boolean) -> Unit)? = null

    /** Whether the page holds a whole workbook and shows one sheet - see [showSheet]. */
    var showsWorkbook = false

    /** What [preparePrint] calls once the page has answered; null while none is waiting. */
    private var onPrintReady: (() -> Unit)? = null
    private val printTimeout = Runnable { finishPrintPreparation() }

    /** What [setEditing] was last told, applied again to every page that loads. */
    private var editingKind = EditingKind.NONE
    private var isEditing = false

    /**
     * Progress 100 reported before the page commits leaves it blank
     * (https://stackoverflow.com/q/48082474/198996), so onPageFinished schedules a reload for
     * whatever never committed.
     */
    private val buggyWebViewHandler = Handler(Looper.getMainLooper())

    private var wasCommitCalled = false

    /** What [loadUrl] was last given: the only page whose failure is this document's. */
    private var loadedUrl: String? = null

    /** Whether the page on screen is being replaced - see [expectNewPage]. */
    private var isAwaitingNewPage = false

    private var isBridgeAttached = false
    private var destroyed = false

    /** Where the second tap of a double-tap went down, until the finger moves on or lifts. */
    private var secondTap: PointF? = null

    /** Plays a double-tap's zoom. */
    private val pinch = PinchAnimator(context) { event -> super.onTouchEvent(event) }

    /** The scroll that follows a zoom, while it waits for the page to be resized. */
    private var zoomScroll: Runnable? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val doubleTapDetector =
        GestureDetector(
            context,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    secondTap = PointF(e.x, e.y)
                    return true
                }

                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    turnPageAt(e.x)
                    return true
                }

                override fun onFling(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    velocityX: Float,
                    velocityY: Float,
                ): Boolean {
                    turnPageByFling(velocityX, velocityY)
                    return true
                }
            },
        )

    /**
     * Whether a tap on either third, a sideways swipe and [turnPage] go to the next or the previous
     * page. For a render with one page at a time - see `LoadedDocument.singlePage`.
     */
    var turnsPages = false

    /**
     * Whether the page plays its slides over itself, with their transitions and builds, from the
     * slide on screen. It takes its own taps and swipes then, and stays at the slide shown last.
     */
    var presenting = false
        set(value) {
            if (field == value) {
                return
            }
            field = value

            // an audience sees the slides as they were made
            applyDarkening()

            if (value) {
                cancelZoom()
                startSlideShow()
            } else {
                evaluateJavascript(
                    "window.odr && odr.presentation && void odr.presentation.stop()",
                    null,
                )
            }
        }

    /** Told when the show ends by itself, as Escape does in the page, or has no slide to show. */
    var slideShowEnded: (() -> Unit)? = null

    /** From [slide], or the one on screen. A page still loading starts when it has finished. */
    private fun startSlideShow(slide: Int? = null) {
        evaluateJavascript(if (slide != null) "$slide" else FIRST_SLIDE_SHOWN) { from ->
            if (destroyed || !presenting) {
                return@evaluateJavascript
            }

            // for the keys of a keyboard or a presenter's remote
            requestFocus()
            // the show fills the window, not the part a zoomed page shows
            zoomBy(0.02f)
            // null is a page still loading; a show that throws has covered the page already
            evaluateJavascript(
                "(function () { if (!window.odr || !odr.presentation) return null;" +
                    // a page that finishes loading under its show would start it over
                    (if (slide == null) "if (odr.presentation.state()) return true;" else "") +
                    "try { return odr.presentation" +
                    ".start(${from?.toIntOrNull()?.coerceAtLeast(0) ?: 0}); }" +
                    "catch (e) { console.error(e); return false; } })()"
            ) {
                if (it == "false") {
                    endSlideShow()
                }
            }
        }
    }

    private fun endSlideShow() {
        if (presenting) {
            slideShowEnded?.invoke()
        }
    }

    init {
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.setSupportZoom(true)
        settings.defaultTextEncodingName = StreamUtil.ENCODING
        settings.javaScriptEnabled = true
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false

        // Allow small document text without WebView enlarging it and overlapping adjacent content.
        settings.minimumFontSize = 1
        // the same floor again, for the sizes the page leaves to the browser - keywords,
        // percentages, anything inherited - which the first of the two does not cover
        settings.minimumLogicalFontSize = 1

        // The default follows the system font size, which enlarges the text of a page whose
        // layout is fixed: words overlap and run off the right edge.
        settings.textZoom = 100

        attachBridge(true)

        keepScreenOn = true

        webViewClient =
            object : WebViewClient() {

                override fun onPageFinished(view: WebView, url: String) {
                    super.onPageFinished(view, url)

                    if (destroyed || isAwaitingNewPage || (loadedUrl != null && !isLoaded(url))) {
                        return
                    }

                    val slide = ReadingPosition(0, placeToRestore).page
                    applyPlaceToRestore()

                    if (isOwnContent(url) && presenting) {
                        startSlideShow(slide)
                    }

                    // the page that was asked is gone
                    if (onPrintReady != null) {
                        requestPrintPreparation()
                    }

                    // a sheet loads a page per tab, and each one is a page of its own to wire up
                    if (isOwnContent(url) && isEditing) {
                        applyEditing()
                    }

                    if (isOwnContent(url)) {
                        applyColorScheme()
                        askForTextScale()
                        askForOffers()
                    }

                    buggyWebViewHandler.postDelayed(
                        {
                            // Retry only this URL; callbacks from a replaced page may arrive late.
                            if (!wasCommitCalled && isLoaded(url)) {
                                crashManager.log(RuntimeException("commit was not called"))

                                restorePlace(place)
                                loadUrl(url)
                            }
                        },
                        2500,
                    )
                }

                override fun onPageCommitVisible(view: WebView, url: String) {
                    if (isLoaded(url)) {
                        wasCommitCalled = true
                    }
                }

                // a failed load otherwise leaves chrome's error page on screen and tells nobody
                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError,
                ) {
                    super.onReceivedError(view, request, error)

                    if (!request.isForMainFrame) {
                        return
                    }

                    failPage(
                        request.url,
                        "loading ${request.url} failed: ${error.errorCode} ${error.description}",
                    )
                }

                /**
                 * An error status is the only shape a rendering failure has here: the core
                 * translates a page on the server thread, long after `CoreLoader` reported success.
                 * [onReceivedError] never sees it - the server did answer.
                 */
                override fun onReceivedHttpError(
                    view: WebView,
                    request: WebResourceRequest,
                    errorResponse: WebResourceResponse,
                ) {
                    super.onReceivedHttpError(view, request, errorResponse)

                    if (!request.isForMainFrame) {
                        return
                    }

                    failPage(
                        request.url,
                        "serving ${request.url} failed: " +
                            "${errorResponse.statusCode} ${errorResponse.reasonPhrase}",
                    )
                }

                override fun onRenderProcessGone(
                    view: WebView,
                    detail: RenderProcessGoneDetail,
                ): Boolean {
                    crashManager.log("WebView renderer exited; crashed=${detail.didCrash()}")
                    (parent as? ViewGroup)?.removeView(this@PageView)
                    destroy()
                    documentFragment.onPageFailed()
                    return true
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean = !request.isForMainFrame || openExternal(request.url)
            }

        setDownloadListener { url, _, _, _, _ -> openExternal(Uri.parse(url)) }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (presenting) {
            return super.onTouchEvent(event)
        }

        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            secondTap = null
            cancelZoom()
        }

        doubleTapDetector.onTouchEvent(event)

        val tap = secondTap
        if (tap == null || isEditing) {
            return super.onTouchEvent(event)
        }

        if (
            hypot(event.x - tap.x, event.y - tap.y) > touchSlop ||
                event.pointerCount > 1 ||
                event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout()
        ) {
            // a scroll, a pinch or a hold to select text after all
            secondTap = null
        } else if (event.actionMasked == MotionEvent.ACTION_UP) {
            secondTap = null
            // Chromium zooms on a double-tap too, where it finds the page too wide. Cancelled, it
            // never sees the second tap.
            event.action = MotionEvent.ACTION_CANCEL
            super.onTouchEvent(event)
            toggleZoom(tap.x, tap.y)
            return true
        }

        return super.onTouchEvent(event)
    }

    /**
     * Zooms in on ([x], [y]), keeping it under the finger, or out to the fitted page when zoomed
     * in. Not while editing, where a double-tap belongs to the text or the pen.
     */
    // onScaleChanged, the suggested replacement, does not tell the limits of the zoom
    @Suppress("DEPRECATION")
    private fun toggleZoom(x: Float, y: Float) {
        if (canZoomOut()) {
            // the page is as wide as the screen once it fits
            zoomAround(x, y, width.toFloat() / computeHorizontalScrollRange())
        } else if (canZoomIn()) {
            zoomAround(x, y, DOUBLE_TAP_ZOOM)
        }
    }

    /**
     * A pinch at once rather than over time drifts on WebView 91, so with the system's animations
     * off the page is zoomed around its middle and then scrolled.
     */
    private fun zoomAround(x: Float, y: Float, factor: Float) {
        if (ValueAnimator.areAnimatorsEnabled()) {
            pinch.start(x, y, factor)

            return
        }

        val range = computeHorizontalScrollRange()
        val pageX = scrollX + x
        val pageY = scrollY + y
        // zoomBy throws outside of these
        zoomBy(factor.coerceIn(0.01f, 100f))

        afterZoom(range, ZOOM_FRAMES) {
            // the page may have stopped short of the factor
            val zoomed = computeHorizontalScrollRange().toFloat() / range
            val right = max(0, computeHorizontalScrollRange() - width)
            val bottom = max(0, computeVerticalScrollRange() - height)
            scrollTo(
                (pageX * zoomed - x).roundToInt().coerceIn(0, right),
                (pageY * zoomed - y).roundToInt().coerceIn(0, bottom),
            )
        }
    }

    /** Calls [scroll] once the page is no longer [range] wide: until then it scrolls no further. */
    private fun afterZoom(range: Int, frames: Int, scroll: () -> Unit) {
        val next = Runnable {
            zoomScroll = null
            if (computeHorizontalScrollRange() != range) {
                scroll()
            } else if (frames > 0) {
                afterZoom(range, frames - 1, scroll)
            }
        }
        zoomScroll = next
        postOnAnimation(next)
    }

    /** A touch or a new page moves on from where the zoom is. */
    private fun cancelZoom() {
        pinch.cancel()
        zoomScroll?.let { removeCallbacks(it) }
        zoomScroll = null
    }

    /** A zoomed-in page pans instead. */
    @Suppress("DEPRECATION")
    private val canTurnPages: Boolean
        get() = turnsPages && !canZoomOut()

    private fun turnPageAt(x: Float) {
        // an edited page takes its own taps
        if (!canTurnPages || isEditing) {
            return
        }

        when {
            x < width / 3f -> turnPage(-1)
            x > width * 2 / 3f -> turnPage(1)
        }
    }

    private fun turnPageByFling(velocityX: Float, velocityY: Float) {
        if (!canTurnPages || abs(velocityX) < abs(velocityY) * 2) {
            return
        }

        // a swipe to the left brings the next page in from the right
        val by = if (velocityX < 0) 1 else -1
        if (isEditing) turnPageUnlessMarking(by) else turnPage(by)
    }

    /** During an edit a swipe may also be a stroke of a pen, or the end of a selection. */
    private fun turnPageUnlessMarking(by: Int) {
        evaluateJavascript(
            "(function(){if(!window.odr||!odr.setPage||!getSelection().isCollapsed||" +
                "(odr.annotation&&odr.annotation.getTool())||" +
                "(odr.editing&&odr.editing.getTool&&odr.editing.getTool()))return;" +
                "odr.setPage(odr.getPage()+($by))})()",
            null,
        )
    }

    /**
     * Shows the page [by] pages on from the current one; past either end it stays. A slide show
     * goes one build or slide on, or back.
     */
    fun turnPage(by: Int) {
        if (presenting) {
            val step = if (by > 0) "next" else "previous"
            evaluateJavascript("window.odr && odr.presentation && odr.presentation.$step()", null)

            return
        }

        evaluateJavascript("window.odr && odr.setPage && odr.setPage(odr.getPage() + $by)", null)
    }

    private fun openExternal(uri: Uri): Boolean {
        if (uri.scheme in setOf("file", "content", "javascript")) {
            return true
        }
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
            )
        } catch (e: Exception) {
            crashManager.log(e)
        }
        // Never load external content with the document's JavaScript bridge.
        return true
    }

    /**
     * The url of the page last asked for, without the page the core's script keeps in its hash.
     * [getUrl] can fall back to the page before while the next one loads.
     */
    val shownPart: String?
        get() = (loadedUrl ?: url)?.substringBefore('#')

    /**
     * Where the reader is, as `odr.getPosition()` last answered; null until it has. Asked for
     * whenever a scroll or the layout ends, for the page cannot be asked any more once it is being
     * left.
     */
    var place: String? = null
        private set

    /** What the next page loaded is put back to. */
    private var placeToRestore: String? = null

    /** Counts the pages loaded, to tell the answer of one that has been replaced. */
    private var pageLoads = 0

    private val placeRequest = Runnable { askForPlace() }

    /** Puts the next page loaded at [place], which is what [PageView.place] answered before. */
    fun restorePlace(place: String?) {
        this.place = place
        placeToRestore = place
    }

    private fun applyPlaceToRestore() {
        val place = placeToRestore
        placeToRestore = null

        if (place == null) {
            requestPlace()

            return
        }

        // the page waits for its layout, and holds the place until it stands still or is touched
        evaluateJavascript("void (window.odr && odr.setPosition && odr.setPosition($place))", null)
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)

        requestPlace()
    }

    /** Not during a scroll: far down a long text the answer takes longer than a frame. */
    private fun requestPlace() {
        removeCallbacks(placeRequest)
        postDelayed(placeRequest, PLACE_DELAY_MS)
    }

    private fun askForPlace() {
        // a page not put back yet would answer the top
        if (destroyed || isAwaitingNewPage || placeToRestore != null) {
            return
        }

        // nor the page before, which can still be there
        if (url?.substringBefore('#') != shownPart) {
            return
        }

        val asked = pageLoads
        evaluateJavascript("window.odr && odr.getPosition ? odr.getPosition() : null") {
            if (asked == pageLoads && it != null && it != "null") {
                place = it
            }
        }
    }

    /** What [setDarkeningAllowed] was last set to, whether or not printing has it suspended. */
    var isDarkeningAllowed = false
        private set

    /**
     * How many print jobs are still reading the page. Counted rather than a flag: the framework
     * keeps reading well after `print()` returns, so a second job can start while the first is
     * still spooling, and the page may only darken again once the last of them is done.
     */
    private var darkeningSuspensions = 0

    /**
     * Allows document darkening when the app theme is dark. [DocumentFragment] selects the document
     * policy.
     */
    fun setDarkeningAllowed(allowed: Boolean) {
        isDarkeningAllowed = allowed

        applyDarkening()
    }

    /**
     * Holds the page light while the print framework reads it - printing a darkened document wastes
     * ink. Every call has to be matched by a [resumeDarkening], or the rest of the document is read
     * in light mode.
     */
    private fun suspendDarkening() {
        darkeningSuspensions++

        applyDarkening()
    }

    private fun resumeDarkening() {
        if (destroyed) return

        if (darkeningSuspensions > 0) {
            darkeningSuspensions--
        }

        applyDarkening()
    }

    private val darkens: Boolean
        get() = isDarkeningAllowed && darkeningSuspensions == 0 && !presenting

    @Suppress("DEPRECATION") // setForceDarkAllowed and setForceDark are the pre-webkit-1.6 api
    private fun applyDarkening() {
        val darken = darkens

        applyColorScheme()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            isForceDarkAllowed = darken
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, darken)
        } else if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            // invert rather than stand aside for the page's own dark theme, which is the default.
            // Every page carries one now, but a webview old enough for this branch answers
            // prefers-color-scheme by the system alone, so standing aside leaves the page light
            if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK_STRATEGY)) {
                WebSettingsCompat.setForceDarkStrategy(
                    settings,
                    WebSettingsCompat.DARK_STRATEGY_USER_AGENT_DARKENING_ONLY,
                )
            }

            // ON rather than AUTO on the pre-webkit-1.6 api: AUTO is the platform's smart dark,
            // which an app declaring a dark theme is deliberately left out of, so it never fires
            // here. Asking the app whether it is in night mode is what AUTO cannot do for us
            WebSettingsCompat.setForceDark(
                settings,
                if (darken && isInNightMode()) WebSettingsCompat.FORCE_DARK_ON
                else WebSettingsCompat.FORCE_DARK_OFF,
            )
        }
    }

    /**
     * The core's own dark rules sit behind prefers-color-scheme, which the webview answers with the
     * app's theme whatever darkening allows, so a document kept light has to be told.
     */
    private fun applyColorScheme() {
        val scheme = if (darkens) "null" else "'light'"
        evaluateJavascript("window.odr && odr.setColorScheme && odr.setColorScheme($scheme)", null)
    }

    private fun isInNightMode() =
        resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES

    /** Ignores failures from the old page while the core replaces its translation. */
    fun expectNewPage() {
        isAwaitingNewPage = true

        stopLoading()

        // the reload waiting in onPageFinished would load the old page back over the new one
        buggyWebViewHandler.removeCallbacksAndMessages(null)
    }

    override fun loadUrl(url: String) {
        // Bridge changes take effect on the next page load.
        if (!url.startsWith(JAVASCRIPT_SCHEME)) {
            wasCommitCalled = false
            attachBridge(isOwnContent(url))
            cancelZoom()

            // Cancel retries for the previous page before loading its replacement.
            buggyWebViewHandler.removeCallbacksAndMessages(null)

            loadedUrl = url
            isAwaitingNewPage = false

            place = placeToRestore
            pageLoads++
            textScale = null
            offers = null

            readAloudListener?.onPageReplaced()
            searchListener?.onPageReplaced()
        }

        super.loadUrl(url)
    }

    /** What [onCheckIsTextEditor] last said on the main thread. */
    @Volatile private var wasTextEditor = false

    /**
     * Android 10 also asks from the keyboard's thread, holding a lock that the main thread may be
     * waiting for. The WebView would wait for the main thread there, and end the app after 4 s.
     */
    override fun onCheckIsTextEditor(): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            return wasTextEditor
        }

        return super.onCheckIsTextEditor().also { wasTextEditor = it }
    }

    /** Whether there is a page to ask: its renderer can have ended. */
    val isAlive: Boolean
        get() = !destroyed

    override fun destroy() {
        if (destroyed) return
        // the reload is scheduled 2.5s out, and this also runs when a second document
        // replaces the view - so it must not land on a WebView that is gone
        buggyWebViewHandler.removeCallbacksAndMessages(null)

        cancelZoom()

        readAloudListener?.onPageReplaced()
        readAloudListener = null
        slideShowEnded = null
        editingListener = null
        searchListener = null
        removeCallbacks(placeRequest)
        removeCallbacks(printTimeout)
        onPrintReady = null
        destroyed = true
        super.destroy()
    }

    /** Reports a page that will never appear. [description] is all there is of the cause. */
    private fun failPage(url: Uri, description: String) {
        crashManager.log(RuntimeException(description))

        // Ignore failures outside the core's document server.
        if (!isOwnContent(url.toString())) {
            return
        }

        // and only the page being shown. A request made for a document already closed can still be
        // answered here, long after the page moved on, and the document on screen is not the one
        // that failed
        if (loadedUrl != null && !isLoaded(url.toString())) {
            return
        }

        // nor the page that is being replaced right now, whose url is the one replacing it
        if (isAwaitingNewPage) {
            return
        }

        documentFragment.onPageFailed()
    }

    /** Whether [url] is the page [loadUrl] was last given, whichever page of it the hash names. */
    private fun isLoaded(url: String): Boolean =
        url.substringBefore('#') == loadedUrl?.substringBefore('#')

    /** Whether [url] belongs to the active core server. */
    private fun isOwnContent(url: String): Boolean = CoreLoader.isHostedUri(Uri.parse(url))

    private fun attachBridge(attach: Boolean) {
        if (attach == isBridgeAttached) {
            return
        }

        if (attach) {
            addJavascriptInterface(this, BRIDGE_NAME)
        } else {
            removeJavascriptInterface(BRIDGE_NAME)
        }

        isBridgeAttached = attach
    }

    fun setDocumentFragment(documentFragment: DocumentFragment) {
        this.documentFragment = documentFragment
        this.crashManager = documentFragment.crashManager
    }

    /** Calls `odr.readAloud`; [callback] gets whether the page took it. */
    fun readAloud(call: String, callback: ((Boolean) -> Unit)? = null) {
        if (destroyed) {
            return
        }

        evaluateJavascript("!!(window.odr && odr.readAloud && odr.readAloud.$call)") {
            callback?.invoke(it == "true")
        }
    }

    /**
     * Loads every part of the page with its fonts and images, then calls [then] on the main thread:
     * a print shows what has not loaded as empty space. Gives up after [PRINT_TIMEOUT_MS] and calls
     * [then] all the same. Only an accepted job holds this page light. The adapter must call the
     * supplied callback once it has finished reading the page.
     */
    fun preparePrint(then: (finished: () -> Unit) -> Unit) {
        if (destroyed || onPrintReady != null) return

        suspendDarkening()
        onPrintReady = { then(::resumeDarkening) }

        // the page has a timeout too, but a page that hangs or is replaced never answers
        postDelayed(printTimeout, PRINT_TIMEOUT_MS)
        requestPrintPreparation()
    }

    /** The page answers with `printReady`, whether or not all of it loaded. */
    private fun requestPrintPreparation() {
        if (showsWorkbook) {
            // on paper too, only the sheet on screen
            evaluateJavascript(
                "(function () { if (document.getElementById('odr-app-print')) return;" +
                    "var s = document.createElement('style'); s.id = 'odr-app-print';" +
                    "s.textContent = '@media print { .odr-page:not(.odr-page-current)" +
                    " { display: none !important } }';" +
                    "document.head.appendChild(s); })()",
                null,
            )
        }
        evaluateJavascript(
            "!!(window.odr && odr.preparePrint && odr.preparePrint({timeout: $PRINT_TIMEOUT_MS}))"
        ) {
            if (it != "true") {
                finishPrintPreparation()
            }
        }
    }

    private fun finishPrintPreparation() {
        removeCallbacks(printTimeout)

        val then = onPrintReady ?: return
        onPrintReady = null
        if (!destroyed) {
            then()
        }
    }

    private fun askForTextScale() {
        val loads = pageLoads
        evaluateJavascript("window.odr && odr.getTextScale ? odr.getTextScale() : null") {
            if (destroyed || loads != pageLoads) {
                return@evaluateJavascript
            }
            textScale = it?.toFloatOrNull()
            textScaleListener?.invoke(textScale)
        }
    }

    private fun askForOffers() {
        val loads = pageLoads
        evaluateJavascript(
            "window.odr && odr.getCapabilities ? odr.getCapabilities().editing : null"
        ) { result ->
            if (destroyed || loads != pageLoads) {
                return@evaluateJavascript
            }
            val editing =
                try {
                    JSONTokener(result ?: "null").nextValue() as? JSONObject
                } catch (e: Exception) {
                    crashManager.log(e)
                    null
                }
            val isFirst = offers == null
            offers =
                EditingTools.Offers(
                    strings(editing?.optJSONArray("gestures")).toSet(),
                    strings(editing?.optJSONArray("formats")).toSet(),
                )
            offersListener?.invoke(isFirst)
        }
    }

    private fun strings(array: JSONArray?): List<String> =
        (0 until (array?.length() ?: 0)).map { array!!.optString(it) }

    /** Lays the text out anew at [scale], keeping the place; the file keeps its own sizes. */
    fun setTextScale(scale: Float) {
        if (textScale == null) {
            return
        }
        evaluateJavascript("window.odr && odr.setTextScale && odr.setTextScale($scale)", null)
    }

    /** Turns the page's edit mode on or off. A pdf has no mode, so leaving only disarms. */
    fun setEditing(kind: EditingKind, editing: Boolean) {
        editingKind = kind
        isEditing = editing

        applyEditing()
    }

    private fun applyEditing() {
        evaluateJavascript(
            when {
                editingKind == EditingKind.ANNOTATION ->
                    if (isEditing) "void 0"
                    else "window.odr && odr.annotation && odr.annotation.setTool(null)"
                isEditing ->
                    "window.odr && odr.editing && (odr.editing.enable(), $REPORT_TABLE_CARET)"
                else -> "window.odr && odr.editing && odr.editing.disable()"
            },
            null,
        )
    }

    fun undo() {
        evaluateJavascript(
            if (editingKind == EditingKind.ANNOTATION)
                "window.odr && odr.annotation && odr.annotation.undo()"
            else "window.odr && odr.editing && odr.editing.undo()",
            null,
        )
    }

    fun redo() {
        evaluateJavascript(
            if (editingKind == EditingKind.ANNOTATION)
                "window.odr && odr.annotation && odr.annotation.redo()"
            else "window.odr && odr.editing && odr.editing.redo()",
            null,
        )
    }

    /** Flips `bold`, `italic`, `underline` or `strikethrough` on the selection. */
    fun toggleStyle(property: String) {
        evaluateJavascript("odr.editing.toggle(${JSONObject.quote(property)})", null)
    }

    /** States [style] on the selection, in the keys `odr.editing.format` takes. */
    fun formatStyle(style: JSONObject) {
        evaluateJavascript("odr.editing.format($style)", null)
    }

    /** Colours authored on the current rendered page, without applying its night theme. */
    fun requestDocumentColors(callback: (List<Int>) -> Unit) {
        if (destroyed || isAwaitingNewPage || url?.let { isOwnContent(it) } != true) {
            callback(emptyList())
            return
        }
        val requestedUrl = url
        val script = "window.odr && odr.editing ? odr.editing.documentColors() : []"
        evaluateJavascript(script) { result ->
            if (destroyed || isAwaitingNewPage || url != requestedUrl) {
                callback(emptyList())
                return@evaluateJavascript
            }
            val colors =
                try {
                    val array = JSONArray(result ?: "[]")
                    (0 until minOf(array.length(), 32)).mapNotNull { index ->
                        val value = array.optString(index)
                        if (value.matches(Regex("#[0-9a-fA-F]{6}")))
                            android.graphics.Color.parseColor(value)
                        else null
                    }
                } catch (_: Exception) {
                    emptyList()
                }
            callback(colors)
        }
    }

    /**
     * Calls [function] of `odr.editing`, such as `insertRows`, on the selected rows or columns. In
     * a text it is the call for the table the caret is in.
     */
    fun editStructure(function: String, where: String?) {
        val argument = where?.let { JSONObject.quote(it) } ?: ""
        val after = where == "below" || where == "right"
        evaluateJavascript(
            when {
                editingKind != EditingKind.DOCUMENT -> "odr.editing.$function($argument)"
                function == "insertRows" -> "odr.editing.insertTableRow({after: $after})"
                function == "insertColumns" -> "odr.editing.insertTableColumn({after: $after})"
                function == "deleteRows" -> "odr.editing.removeTableRow()"
                else -> "odr.editing.removeTableColumn()"
            },
            null,
        )
    }

    /** Moves the selected paragraphs in, or [out]; items of a list by a level. */
    fun shiftIndent(out: Boolean) {
        evaluateJavascript("odr.editing.shiftIndent($out)", null)
    }

    fun insertTable() {
        evaluateJavascript("odr.editing.insertTable({rows: 3, columns: 3})", null)
    }

    fun removeTable() {
        evaluateJavascript("odr.editing.removeTable()", null)
    }

    /**
     * Whether the page has a caret for an insert. Where it has none, the pen goes down, as it takes
     * the caret away.
     */
    fun askForCaret(callback: (hasCaret: Boolean) -> Unit) {
        evaluateJavascript(
            "(function () { if (getSelection().rangeCount) return true;" +
                " if (odr.editing.getTool()) odr.editing.setTool(null); return false; })()"
        ) {
            callback(it == "true")
        }
    }

    /** Remembers the selection, which a picker or a dialog over the page can take away. */
    fun keepSelection() {
        evaluateJavascript(
            "(function () { var s = getSelection();" +
                "window.odrAppRange = s.rangeCount ? s.getRangeAt(0).cloneRange() : null; })()",
            null,
        )
    }

    /** Puts [picture] at the kept selection, or in the middle of the [CURRENT_SLIDE]. */
    fun insertPicture(picture: InsertedPicture) {
        val request =
            JSONObject()
                .put("data", Base64.encodeToString(picture.data, Base64.NO_WRAP))
                .put("type", picture.type)
                .put("width", picture.width)
                .put("height", picture.height)
        if (editingKind == EditingKind.PRESENTATION) {
            evaluateSlideEdit(
                "if (i < 0) return false; var picture = $request; picture.page = i;" +
                    "return odr.editing.insertImage(picture);"
            )
        } else {
            evaluateJavascript(
                "(function () { $RESTORE_SELECTION return odr.editing.insertImage($request); })()",
                null,
            )
        }
    }

    /** Puts a comment at the kept selection. The page takes one line without tabs. */
    fun insertComment(text: String, author: String) {
        val request = JSONObject().put("text", text).put("author", author)
        evaluateJavascript(
            "(function () { $RESTORE_SELECTION return odr.editing.insertComment($request); })()",
            null,
        )
    }

    /**
     * Arms `pen` or `eraser`, or puts it down where it is armed. With [recolor] the pen only takes
     * [color]. [callback] gets the tool left armed.
     */
    fun pressDrawTool(
        tool: String,
        color: Int,
        recolor: Boolean,
        callback: (armed: String?) -> Unit,
    ) {
        val name = JSONObject.quote(tool)
        val pen =
            "e.setPen({color: '${String.format("#%06x", color and 0xffffff)}', width: '2pt'});"
        val arm = "e.setTool(e.getTool() === $name ? null : $name);"
        evaluateJavascript(
            "(function () { var e = window.odr && odr.editing; if (!e) return null;" +
                (if (tool == EditingTools.PEN_TOOL) pen else "") +
                (if (recolor) "" else arm) +
                "return e.getTool(); })()"
        ) {
            callback(decodeString(it))
        }
    }

    /** The names of a workbook's sheets, in order, and the one shown. */
    fun sheets(callback: (names: List<String>, shown: Int) -> Unit) {
        val loads = pageLoads
        evaluateJavascript(
            "window.odr && odr.editing ? {names: odr.editing.sheetNames(), shown: odr.getPage()}" +
                " : null"
        ) { result ->
            if (destroyed || loads != pageLoads) {
                return@evaluateJavascript
            }
            val answer =
                try {
                    JSONTokener(result ?: "null").nextValue() as? JSONObject
                } catch (e: Exception) {
                    crashManager.log(e)
                    null
                }
            val names = strings(answer?.optJSONArray("names"))
            if (names.isNotEmpty()) {
                callback(names, answer?.optInt("shown") ?: 0)
            }
        }
    }

    /** Shows the sheet at [index] of a page that holds the whole workbook. */
    fun showSheet(index: Int) {
        // a turn to the sheet that shows would scroll it to its top, and the editor of an open cell
        // would stay over the other sheet
        evaluateJavascript(
            "window.odr && odr.setPage && odr.getPage() !== $index &&" +
                " (document.activeElement && document.activeElement.blur(), odr.setPage($index))",
            null,
        )
    }

    /** Goes to the page or slide at [index]. */
    fun showPage(index: Int) = showSheet(index)

    /**
     * A page or slide as it is now. [id] stays with it through edits. [source] is its place in the
     * file, or for a slide in the edited one; null for a blank page. [turn] is not saved yet.
     */
    class ShownPage(val id: Int, val source: Int?, val turn: Int, val ratio: Float)

    /** The pages or slides, the current one, and the unsaved operations of a presentation. */
    fun pages(callback: (pages: List<ShownPage>, current: Int, operations: String?) -> Unit) {
        val loads = pageLoads
        evaluateJavascript(PAGES) { result ->
            if (destroyed || loads != pageLoads) {
                return@evaluateJavascript
            }
            val answer =
                try {
                    JSONTokener(result ?: "null").nextValue() as? JSONObject
                } catch (e: Exception) {
                    crashManager.log(e)
                    null
                } ?: return@evaluateJavascript
            val pages = answer.getJSONArray("pages")
            callback(
                (0 until pages.length()).map { index ->
                    val page = pages.getJSONObject(index)
                    ShownPage(
                        page.getInt("id"),
                        page.optInt("source", -1).takeIf { it >= 0 },
                        page.optInt("turn"),
                        page.getDouble("ratio").toFloat(),
                    )
                },
                answer.optInt("current"),
                answer.optString("operations").takeIf { it.isNotEmpty() },
            )
        }
    }

    /** Turns the page of a pdf by a quarter. */
    fun rotatePage(index: Int) {
        evaluateJavascript("odr.annotation.rotatePage($index)", null)
    }

    fun insertBlankPage(index: Int) {
        evaluateJavascript("odr.annotation.insertPage($index) && odr.setPage($index)", null)
    }

    fun removePage(index: Int) {
        evaluateJavascript("odr.annotation.removePage($index)", null)
    }

    fun movePage(from: Int, to: Int) {
        evaluateJavascript("odr.annotation.movePage($from, $to) && odr.setPage($to)", null)
    }

    fun insertSlide(layout: Int, index: Int) {
        evaluateJavascript(
            "odr.editing.insertSlide({layout: $layout, index: $index}) && odr.setPage($index)",
            null,
        )
    }

    fun removeSlide(index: Int) {
        evaluateJavascript("odr.editing.removeSlide({page: $index})", null)
    }

    fun moveSlide(from: Int, to: Int) {
        evaluateJavascript(
            "odr.editing.moveSlide({page: $from, index: $to}) && odr.setPage($to)",
            null,
        )
    }

    /** Adds an empty sheet after the one at [index], and shows it. */
    fun insertSheet(index: Int) {
        evaluateJavascript("odr.editing.insertSheet({index: ${index + 1}})", null)
    }

    fun removeSheet(index: Int) {
        evaluateJavascript("odr.editing.removeSheet({sheet: $index})", null)
    }

    fun moveSheet(index: Int, to: Int) {
        evaluateJavascript("odr.editing.moveSheet({sheet: $index, index: $to})", null)
    }

    /** The names of the layouts `odr.editing.insertSlide` counts, in its order. */
    fun slideLayouts(callback: (List<String>) -> Unit) {
        evaluateJavascript(
            "window.odr && odr.editing && odr.editing.slideLayouts ? odr.editing.slideLayouts() : []"
        ) { result ->
            val names =
                try {
                    val array = JSONArray(result ?: "[]")
                    (0 until array.length()).map { array.optString(it) }
                } catch (_: Exception) {
                    emptyList()
                }
            callback(names)
        }
    }

    /** Inserts a slide of the [layout]-th layout after the [CURRENT_SLIDE]. */
    fun insertSlide(layout: Int) {
        evaluateSlideEdit(
            "if (i < 0) return false;" +
                "return odr.editing.insertSlide({layout: $layout, index: i + 1});"
        )
    }

    /** Removes the [CURRENT_SLIDE]. [callback] gets false where it is the only one, and is left. */
    fun removeSlide(callback: (Boolean) -> Unit) {
        evaluateSlideEdit(
            "if (i < 0) return false;" +
                "if (all.length < 2) return 'only';" +
                "return odr.editing.removeSlide({page: i});"
        ) {
            callback(it != "\"only\"")
        }
    }

    /** Moves the [CURRENT_SLIDE] [by] places, and keeps it in view. Nothing past either end. */
    fun moveSlide(by: Int) {
        evaluateSlideEdit(
            "var to = i + ($by);" +
                "if (i < 0 || to < 0 || to >= all.length) return false;" +
                "var moved = odr.editing.moveSlide({page: i, index: to});" +
                "p.scrollIntoView({block: 'nearest'});" +
                "return moved;"
        )
    }

    /** Puts an empty text box on the [CURRENT_SLIDE], ready to type into. */
    fun insertTextBox() {
        requestFocus()
        // the caret can be placed before the page has the focus, and then takes no typing
        evaluateSlideEdit(
            "if (i < 0 || !odr.editing.insertTextBox({page: i})) return false;" +
                "document.body.focus({preventScroll: true});" +
                "return true;"
        ) {
            if (it == "true") {
                context.getSystemService(InputMethodManager::class.java).showSoftInput(this, 0)
            }
        }
    }

    /** Runs [body] with `all`, `p` and `i` of [CURRENT_SLIDE] in scope. */
    private fun evaluateSlideEdit(body: String, callback: ((String?) -> Unit)? = null) {
        evaluateJavascript(
            "(function () { if (!(window.odr && odr.editing)) return false; $CURRENT_SLIDE $body })()",
            callback,
        )
    }

    /**
     * A marking tool pressed, or given a new colour; [callback] gets the tool left armed. The page
     * marks a standing selection, and arms where there is none.
     */
    fun pressMarkTool(
        tool: String,
        color: Int,
        width: Float,
        recolor: Boolean,
        callback: (armed: String?) -> Unit,
    ) {
        val rgb =
            "[${android.graphics.Color.red(color) / 255f}," +
                "${android.graphics.Color.green(color) / 255f}," +
                "${android.graphics.Color.blue(color) / 255f}]"
        val method = if (recolor) "recolor" else "press"

        evaluateJavascript(
            "window.odr && odr.annotation ? odr.annotation.$method(" +
                "${JSONObject.quote(tool)}, {color: $rgb, width: $width}) : null"
        ) {
            callback(decodeString(it))
        }
    }

    /**
     * Arms the stamp tool with [strokes], `[[x0, y0, x1, y1, ...], ...]`: a tap places them as ink
     * of [color] and [width]. [toggle] disarms it instead where it is armed already, as the other
     * tools do. [callback] gets the tool left armed.
     */
    fun armStamp(
        strokes: JSONArray,
        color: Int,
        width: Float,
        toggle: Boolean,
        callback: (armed: String?) -> Unit,
    ) {
        val rgb =
            "[${android.graphics.Color.red(color) / 255f}," +
                "${android.graphics.Color.green(color) / 255f}," +
                "${android.graphics.Color.blue(color) / 255f}]"
        val arm =
            if (toggle) "a.press('stamp', {color: $rgb, width: $width});"
            else "a.setColor($rgb); a.setWidth($width); a.setTool('stamp');"

        evaluateJavascript(
            "(function () { var a = window.odr && odr.annotation; if (!a) return null;" +
                "a.setStamp({strokes: $strokes}); $arm return a.getTool(); })()"
        ) {
            callback(decodeString(it))
        }
    }

    /** Marks every hit of [text] and selects the first; [searchListener] hears the count. */
    fun search(text: String) {
        evaluateJavascript(
            "window.odr && odr.search && odr.search(${JSONObject.quote(text)})",
            null,
        )
    }

    /** Selects the hit after or before the current one; searches first if [text] is new. */
    fun searchNext(text: String, forward: Boolean) {
        val function = if (forward) "searchNext" else "searchPrevious"
        evaluateJavascript(
            "window.odr && odr.$function && odr.$function(${JSONObject.quote(text)})",
            null,
        )
    }

    fun resetSearch() {
        evaluateJavascript("window.odr && odr.resetSearch && odr.resetSearch()", null)
    }

    /** What a save hands the core: the page's operations, or a pdf's marks. Null if none. */
    fun requestEditPayload(kind: EditingKind, callback: (String?) -> Unit) {
        val expression =
            if (kind == EditingKind.ANNOTATION) {
                "window.odr && odr.annotation ? odr.annotation.getAnnotations() : null"
            } else {
                "window.odr && odr.editing ? odr.editing.getOperations() : null"
            }

        evaluateJavascript("(function(){return $expression;})()") { callback(decodeString(it)) }
    }

    /**
     * Like [requestEditPayload], but answers null while a word is composed or a line drawn, unless
     * [evenIfBusy]. Only reads: the caret and an open cell editor stay as they are.
     */
    fun requestEditsToKeep(
        kind: EditingKind,
        evenIfBusy: Boolean,
        callback: (String?) -> Unit,
    ) {
        evaluateJavascript(WATCH_INPUT) { busy ->
            if (busy == "true" && !evenIfBusy) callback(null)
            else requestEditPayload(kind, callback)
        }
    }

    /** A string evaluateJavascript answered with, which arrives as a json literal. */
    private fun decodeString(result: String?): String? =
        try {
            JSONTokener(result ?: "null").nextValue() as? String
        } catch (e: Exception) {
            crashManager.log(e)

            null
        }

    /**
     * Every `odr.on*` callback of the page, as `{type, detail}` - see
     * `HtmlConfig.hostMessageHandler` in `CoreLoader`. Called on the javabridge thread, so it posts
     * to the main one.
     */
    @JavascriptInterface
    @Keep
    fun postMessage(json: String) {
        val message =
            try {
                JSONObject(json)
            } catch (e: Exception) {
                crashManager.log(e)

                return
            }
        val detail = message.optJSONObject("detail") ?: JSONObject()

        post {
            when (message.optString("type")) {
                "searchChange" ->
                    searchListener?.onSearchChanged(
                        detail.optInt("count"),
                        detail.optInt("current", -1),
                        detail.optBoolean("complete"),
                    )
                "readAloud" ->
                    if (message.isNull("detail")) {
                        readAloudListener?.onReadAloudFinished()
                    } else {
                        readAloudListener?.onReadAloud(
                            detail.optString("id"),
                            detail.optString("text"),
                            detail.optBoolean("flush"),
                        )
                    }
                // one page at a time turns without a scroll
                "pageChange" -> {
                    requestPlace()
                    pageListener?.invoke(detail.optInt("page"))
                }
                "tableCaret" -> editingListener?.onTableCaret(detail.optBoolean("inside"))
                // laying a text out moves it without a scroll as well
                "paginationChange" -> requestPlace()
                "printReady" -> finishPrintPreparation()
                "editChange" ->
                    editingListener?.onEditChanged(
                        detail.optBoolean("dirty"),
                        detail.optBoolean("canUndo"),
                        detail.optBoolean("canRedo"),
                    )
                "editRefused" -> editingListener?.onEditRefused(detail.optString("reason"))
                "selectionChange" -> editingListener?.onSelectionChanged(detail)
                "annotationChange" ->
                    editingListener?.onEditChanged(
                        detail.optInt("count") > 0,
                        detail.optBoolean("canUndo"),
                        detail.optBoolean("canRedo"),
                    )
                // a placed stamp lets go of its tool by itself
                "annotationToolChange" ->
                    editingListener?.onMarkToolChanged(
                        detail.optString("tool").takeIf { !detail.isNull("tool") }
                    )
                "textScaleChange" -> {
                    textScale = message.optDouble("detail").toFloat().takeIf { !it.isNaN() }
                    textScaleListener?.invoke(textScale)
                }
                "presentationChange" -> if (!detail.optBoolean("running")) endSlideShow()
                "cellsStale" ->
                    editingListener?.onCellsStale(detail.optJSONArray("cells")?.length() ?: 0)
            }
        }
    }

    interface EditingListener {

        fun onEditChanged(dirty: Boolean, canUndo: Boolean, canRedo: Boolean)

        /** [reason] is the page's name for it, such as `outOfScope` or `range`. */
        fun onEditRefused(reason: String)

        /** What the selection shows, a key per property the runs under it agree on. */
        fun onSelectionChanged(style: JSONObject)

        /** The marking tool armed now, or null. */
        fun onMarkToolChanged(tool: String?)

        /** The caret of a text went into a table, or out of one. */
        fun onTableCaret(inside: Boolean)

        /** How many formula cells an edit left showing an old result. */
        fun onCellsStale(count: Int)
    }

    interface ReadAloudListener {

        /** Speak [text] next; [flush] replaces what was sent before. */
        fun onReadAloud(id: String, text: String, flush: Boolean)

        /** Nothing is left to read. */
        fun onReadAloudFinished()

        /** The page that was read is gone. */
        fun onPageReplaced()
    }

    fun interface SearchListener {

        /**
         * [current] is the place of the selected hit, -1 if none; [complete] once all are counted.
         */
        fun onSearchChanged(count: Int, current: Int, complete: Boolean)

        /** Another sheet or a reload took the page, and its marks with it. */
        fun onPageReplaced() {}
    }

    companion object {

        /**
         * The slide a slide tool acts on: the one holding the selection while it is on screen, else
         * the one across the middle of the screen. The page's own default keeps a selection that
         * was scrolled away from, which would delete a slide the user cannot see.
         */
        private const val CURRENT_SLIDE =
            "var all = Array.prototype.slice.call(" +
                "document.querySelectorAll('.odr-pages > [data-odr-page]'));" +
                "var v = window.visualViewport;" +
                "var top = v ? v.offsetTop : 0, height = v ? v.height : innerHeight;" +
                "function shown(e) { var r = e.getBoundingClientRect();" +
                " return r.bottom > top && r.top < top + height; }" +
                "var s = getSelection(), p = null;" +
                "if (s && s.rangeCount) { var n = s.getRangeAt(0).startContainer;" +
                " var e = n.nodeType === 1 ? n : n.parentElement;" +
                " p = e && e.closest('[data-odr-page]'); }" +
                "if (!p || all.indexOf(p) < 0 || !shown(p)) {" +
                " var middle = top + height / 2;" +
                " p = all.filter(function (e) { var r = e.getBoundingClientRect();" +
                "  return r.top <= middle && r.bottom >= middle; })[0]" +
                "  || all.filter(shown)[0] || null; }" +
                "var i = all.indexOf(p);"

        /** The first slide shown to its middle, else the one across the middle of the screen. */
        private const val FIRST_SLIDE_SHOWN =
            "(function () { var v = window.visualViewport;" +
                "var top = v ? v.offsetTop : 0, height = v ? v.height : innerHeight;" +
                "var slides = Array.prototype.map.call(" +
                "document.querySelectorAll('.odr-pages > [data-odr-page]')," +
                " function (e) { return e.getBoundingClientRect(); });" +
                "var i = slides.findIndex(function (r) { var middle = (r.top + r.bottom) / 2;" +
                " return middle >= top && middle <= top + height; });" +
                "return i >= 0 ? i : slides.findIndex(function (r) {" +
                " return r.bottom >= top + height / 2; }); })()"

        private const val BRIDGE_NAME = "odrHost"

        /**
         * Whether a pointer is down on the page, or a composition changed a moment ago. An Android
         * keyboard keeps a word composed for as long as the caret is in it, so an older one is not
         * waited for. The first call starts watching.
         */
        private const val WATCH_INPUT =
            "(function () { var w = window.odrAppInput; if (!w) {" +
                " w = window.odrAppInput = {composed: 0, down: 0};" +
                " var on = function (names, act) { names.forEach(function (name) {" +
                "  document.addEventListener(name, act, true); }); };" +
                " on(['compositionstart', 'compositionupdate']," +
                "  function () { w.composed = Date.now(); });" +
                " on(['compositionend'], function () { w.composed = 0; });" +
                " on(['pointerdown'], function () { w.down = Date.now(); });" +
                " on(['pointerup', 'pointercancel'], function () { w.down = 0; }); }" +
                "return Date.now() - w.composed < 1500 || Date.now() - w.down < 20000; })()"

        /** What [pages] reads. An element keeps its id, also where an undo puts it back. */
        private const val PAGES =
            "(function () { if (!window.odr) return null;" +
                "var all = document.querySelectorAll('.odr-pages > [data-odr-page]');" +
                "if (!all.length) all = document.querySelectorAll('.odr-page');" +
                "var kept = odr.annotation && odr.annotation.getPages &&" +
                " !(odr.editing && odr.editing.slideLayouts && odr.editing.slideLayouts().length)" +
                " ? odr.annotation.getPages() : null;" +
                "if (kept && kept.length !== all.length) kept = null;" +
                "var ratio = 0.707, ops = '';" +
                "if (!kept && odr.editing && odr.editing.getOperations) {" +
                " ops = odr.editing.getOperations();" +
                " if (!JSON.parse(ops).ops.length) ops = ''; }" +
                "return {current: odr.getPage() || 0," +
                " operations: ops," +
                " pages: Array.prototype.map.call(all, function (e, i) {" +
                "  window.odrAppPages = window.odrAppPages || 0;" +
                "  if (!e.odrAppPage) e.odrAppPage = ++window.odrAppPages;" +
                "  if (e.offsetHeight) ratio = e.offsetWidth / e.offsetHeight;" +
                "  var k = kept && kept[i];" +
                "  return {id: e.odrAppPage, source: k ? (k.blank ? -1 : k.page) : i," +
                "   turn: k ? ((k.rotate % 360) + 360) % 360 : 0, ratio: ratio}; })}; })()"

        /** Puts the selection of [keepSelection] back where the page lost it. */
        private const val RESTORE_SELECTION =
            "if (window.odrAppRange && !getSelection().rangeCount)" +
                " getSelection().addRange(window.odrAppRange); window.odrAppRange = null;"

        /**
         * Has the page say whether the caret of a text is in a table: now, and when it goes into
         * one or out of it.
         */
        private const val REPORT_TABLE_CARET =
            "(function () { if (!odr.editing.supports('insertTableRow')) return;" +
                " function report(again) {" +
                " var s = getSelection(), n = s && s.anchorNode;" +
                " var e = n && (n.nodeType === 1 ? n : n.parentElement);" +
                " var inside = !!(e && e.closest('td'));" +
                " if (!again && inside === window.odrAppTableCaret.inside) return;" +
                " window.odrAppTableCaret.inside = inside;" +
                " $BRIDGE_NAME.postMessage(JSON.stringify(" +
                "{type: 'tableCaret', detail: {inside: inside}})); }" +
                " if (!window.odrAppTableCaret) {" +
                " window.odrAppTableCaret = {inside: false};" +
                " document.addEventListener('selectionchange', function () { report(false); }); }" +
                " report(true); })()"

        /** [postMessage], as the page finds it from `window`. */
        const val HOST_MESSAGE_HANDLER = "$BRIDGE_NAME.postMessage"

        private const val JAVASCRIPT_SCHEME = "javascript:"

        private const val PLACE_DELAY_MS = 150L

        private const val DOUBLE_TAP_ZOOM = 2.5f

        /** How long a zoom may take to resize the page. */
        private const val ZOOM_FRAMES = 30

        /** How long a print waits for the page. */
        private const val PRINT_TIMEOUT_MS = 30000L
    }
}
