package app.opendocument.droid.ui.widget

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PointF
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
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
import app.opendocument.droid.background.ReadingPosition
import app.opendocument.droid.background.StreamUtil
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.ui.activity.DocumentFragment
import kotlin.math.abs
import kotlin.math.hypot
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

    /** What [loadAllChunks] calls once the page has answered; null while none is waiting. */
    private var onChunksLoaded: (() -> Unit)? = null
    private val chunkLoadTimeout = Runnable { finishChunkLoad() }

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

    /** The page on black, as an audience sees a slide. The core already drops its borders. */
    var bareSlides = false
        set(value) {
            field = value
            applyBareSlides()
        }

    private fun applyBareSlides() {
        val css = if (bareSlides) BARE_SLIDES_CSS else ""
        evaluateJavascript(
            "(function(){var s=document.getElementById('odr-host-bare');" +
                "if(!s){s=document.createElement('style');s.id='odr-host-bare';" +
                "document.head.appendChild(s)}s.textContent=${JSONObject.quote(css)}})()",
            null,
        )
    }

    /** Width over height to keep, centred in the space there is; null fills it. */
    var aspectRatio: Float? = null
        set(value) {
            field = value
            requestLayout()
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

                    restorePendingScroll(0)

                    // the page that was asked is gone
                    if (onChunksLoaded != null) {
                        requestChunks()
                    }

                    // a sheet loads a page per tab, and each one is a page of its own to wire up
                    if (isOwnContent(url) && isEditing) {
                        applyEditing()
                    }

                    if (isOwnContent(url) && bareSlides) {
                        applyBareSlides()
                    }

                    if (isOwnContent(url)) {
                        applyColorScheme()
                    }

                    buggyWebViewHandler.postDelayed(
                        {
                            // Retry only this URL; callbacks from a replaced page may arrive late.
                            if (!wasCommitCalled && isLoaded(url)) {
                                crashManager.log(RuntimeException("commit was not called"))

                                loadUrl(url)
                            }
                        },
                        2500,
                    )
                }

                override fun onScaleChanged(view: WebView, oldScale: Float, newScale: Float) {
                    super.onScaleChanged(view, oldScale, newScale)

                    onScaleChangedAfterRestore()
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
        // a touch ends holding the restored scroll: the reader moves on from there
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            restoredFraction = null
            secondTap = null
            pinch.cancel()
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
    private fun toggleZoom(x: Float, y: Float) {
        if (canZoomOut()) {
            // the page is as wide as the screen once it fits
            pinch.start(x, y, width.toFloat() / computeHorizontalScrollRange())
        } else if (canZoomIn()) {
            pinch.start(x, y, DOUBLE_TAP_ZOOM)
        }
    }

    /** A zoomed-in page pans instead, and an edited one takes its own taps. */
    @Suppress("DEPRECATION")
    private val canTurnPages: Boolean
        get() = turnsPages && !isEditing && !canZoomOut()

    private fun turnPageAt(x: Float) {
        if (!canTurnPages) {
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
        turnPage(if (velocityX < 0) 1 else -1)
    }

    /** Shows the page [by] pages on from the current one; past either end it stays. */
    fun turnPage(by: Int) {
        evaluateJavascript("window.odr && odr.setPage && odr.setPage(odr.getPage() + $by)", null)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val ratio = aspectRatio
        if (ratio == null) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)

            return
        }

        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val fitsHeight = width > height * ratio
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(
                if (fitsHeight) (height * ratio).toInt() else width,
                MeasureSpec.EXACTLY,
            ),
            MeasureSpec.makeMeasureSpec(
                if (fitsHeight) height else (width / ratio).toInt(),
                MeasureSpec.EXACTLY,
            ),
        )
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
     * Where the page sits, as a fraction of what there is to scroll.
     *
     * A fraction and not the offset: the one thing that reloads a document in place is a change to
     * how it is laid out, which changes the height an offset would mean anything against.
     */
    val verticalScrollFraction: Float
        get() {
            val scrollable = verticalScrollableHeight

            return if (scrollable <= 0) 0f
            else (computeVerticalScrollOffset().toFloat() / scrollable).coerceIn(0f, 1f)
        }

    /** How far the page can be scrolled: its height less the screenful already showing. */
    val verticalScrollableHeight: Int
        get() = computeVerticalScrollRange() - computeVerticalScrollExtent()

    private var scrollFractionToRestore: Float? = null

    /** Whether the page is still on its way to where [restoreScrollFraction] put it. */
    val isRestoringScroll: Boolean
        get() = scrollFractionToRestore != null

    /**
     * The url of the page on screen, without the page the core's script keeps in its hash, and
     * which page that is - see [ReadingPosition.pageOf].
     */
    val shownPart: String?
        get() = url?.substringBefore('#')

    val shownPage: Int?
        get() = url?.let { ReadingPosition.pageOf(it.substringAfter('#', "")) }

    /** The height the last attempt at restoring measured, to see whether it is still growing. */
    private var lastScrollableHeight = -1

    private val scrollRestoreHandler = Handler(Looper.getMainLooper())

    /**
     * Puts the next page loaded back to [fraction] of its height.
     *
     * Not applied here: the page is still being laid out when the load reports itself finished.
     */
    fun restoreScrollFraction(fraction: Float) {
        scrollRestoreHandler.removeCallbacksAndMessages(null)
        scrollFractionToRestore = fraction.takeIf { it > 0f }
        lastScrollableHeight = -1
        restoredFraction = null
    }

    /**
     * What the last restore scrolled to, held for [SCROLL_RESTORE_HOLD_MS] or until the reader
     * touches the page: a new page view fits its scale only after the page is laid out, and the
     * scroll does not survive that.
     */
    private var restoredFraction: Float? = null
    private var restoredUntil = 0L

    private fun onScaleChangedAfterRestore() {
        val fraction = restoredFraction ?: return
        if (SystemClock.uptimeMillis() > restoredUntil) {
            restoredFraction = null
            return
        }

        scrollRestoreHandler.removeCallbacksAndMessages(null)
        scrollFractionToRestore = fraction
        lastScrollableHeight = -1
        restorePendingScroll(0)
    }

    /**
     * Waits for a height that has stopped growing and scrolls to it - a long document goes on being
     * laid out, and the first height it reports lands near the top of where the reader was. Gives
     * up after [SCROLL_RESTORE_ATTEMPTS], leaving the page where it is.
     */
    private fun restorePendingScroll(attempt: Int) {
        val fraction = scrollFractionToRestore ?: return

        val scrollable = verticalScrollableHeight

        if (
            (scrollable <= 0 || scrollable != lastScrollableHeight) &&
                attempt < SCROLL_RESTORE_ATTEMPTS
        ) {
            lastScrollableHeight = scrollable

            scrollRestoreHandler.postDelayed(
                { restorePendingScroll(attempt + 1) },
                SCROLL_RESTORE_INTERVAL_MS,
            )

            return
        }

        scrollFractionToRestore = null

        if (scrollable > 0) {
            scrollTo(scrollX, (fraction * scrollable).toInt())

            if (restoredFraction == null) {
                restoredUntil = SystemClock.uptimeMillis() + SCROLL_RESTORE_HOLD_MS
            }
            restoredFraction = fraction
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
    fun suspendDarkening() {
        darkeningSuspensions++

        applyDarkening()
    }

    fun resumeDarkening() {
        if (darkeningSuspensions > 0) {
            darkeningSuspensions--
        }

        applyDarkening()
    }

    @Suppress("DEPRECATION") // setForceDarkAllowed and setForceDark are the pre-webkit-1.6 api
    private fun applyDarkening() {
        val darken = isDarkeningAllowed && darkeningSuspensions == 0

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
        val scheme = if (isDarkeningAllowed && darkeningSuspensions == 0) "null" else "'light'"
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

            // Cancel retries for the previous page before loading its replacement.
            buggyWebViewHandler.removeCallbacksAndMessages(null)

            loadedUrl = url
            isAwaitingNewPage = false

            // what was restored belongs to the page being replaced
            restoredFraction = null

            readAloudListener?.onPageReplaced()
            searchListener?.onPageReplaced()
        }

        super.loadUrl(url)
    }

    override fun destroy() {
        if (destroyed) return
        // the reload is scheduled 2.5s out, and this also runs when a second document
        // replaces the view - so it must not land on a WebView that is gone
        buggyWebViewHandler.removeCallbacksAndMessages(null)

        pinch.cancel()

        scrollRestoreHandler.removeCallbacksAndMessages(null)
        scrollFractionToRestore = null
        readAloudListener?.onPageReplaced()
        readAloudListener = null
        editingListener = null
        searchListener = null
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
     * Loads every part of the page that lazy loading left for later, then calls [then] on the main
     * thread: a print shows a part that has not loaded as empty space. Gives up after
     * [CHUNK_LOAD_TIMEOUT_MS] and calls [then] all the same. A call while one loads is ignored.
     */
    fun loadAllChunks(then: () -> Unit) {
        if (onChunksLoaded != null) {
            return
        }
        onChunksLoaded = then

        postDelayed(chunkLoadTimeout, CHUNK_LOAD_TIMEOUT_MS)
        requestChunks()
    }

    /** The page answers with `chunksLoaded`, whether or not all of them did. */
    private fun requestChunks() {
        evaluateJavascript(
            "!!(window.odr && odr.chunks && odr.chunks.loadAll().catch(function () {}))"
        ) {
            if (it != "true") {
                finishChunkLoad()
            }
        }
    }

    private fun finishChunkLoad() {
        removeCallbacks(chunkLoadTimeout)

        val then = onChunksLoaded ?: return
        onChunksLoaded = null
        if (!destroyed) {
            then()
        }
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
                isEditing -> "window.odr && odr.editing && odr.editing.enable()"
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
        evaluateJavascript("window.odr && odr.editing && odr.editing.redo()", null)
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

    /** Calls [function] of `odr.editing`, such as `insertRows`, on the selected rows or columns. */
    fun editStructure(function: String, where: String?) {
        val argument = where?.let { JSONObject.quote(it) } ?: ""
        evaluateJavascript("odr.editing.$function($argument)", null)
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
                "chunksLoaded" -> finishChunkLoad()
                "editChange" ->
                    editingListener?.onEditChanged(
                        detail.optBoolean("dirty"),
                        detail.optBoolean("canUndo"),
                        detail.optBoolean("canRedo"),
                    )
                "editRefused" -> editingListener?.onEditRefused(detail.optString("reason"))
                "selectionChange" -> editingListener?.onSelectionChanged(detail)
                "annotationChange" -> editingListener?.onMarksChanged(detail.optInt("count"))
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

        /** How many marks the pdf holds that no save has written. */
        fun onMarksChanged(count: Int)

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

        private const val BRIDGE_NAME = "odrHost"

        /** [postMessage], as the page finds it from `window`. */
        const val HOST_MESSAGE_HANDLER = "$BRIDGE_NAME.postMessage"

        private const val JAVASCRIPT_SCHEME = "javascript:"

        /** Two seconds of them, which a megabyte of text lays out well inside of. */
        private const val SCROLL_RESTORE_ATTEMPTS = 20

        private const val SCROLL_RESTORE_INTERVAL_MS = 100L

        private const val SCROLL_RESTORE_HOLD_MS = 3000L

        private const val BARE_SLIDES_CSS = "html,body{background:#000!important}"

        private const val DOUBLE_TAP_ZOOM = 2.5f

        /** How long a print waits for every part. */
        private const val CHUNK_LOAD_TIMEOUT_MS = 30000L
    }
}
