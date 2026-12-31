package app.opendocument.droid.ui.widget

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import app.opendocument.droid.document.CoreLoader
import app.opendocument.droid.document.ReadingPosition
import app.opendocument.droid.files.StreamUtil
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.ui.activity.DocumentFragment
import org.json.JSONObject

/**
 * The WebView the documents are displayed in. [editor] and [pages] are what is done to its page.
 */
@SuppressLint("SetJavaScriptEnabled")
class PageView
@SuppressLint("AddJavascriptInterface")
constructor(context: Context, attributeSet: AttributeSet?) : WebView(context, attributeSet) {

    private lateinit var documentFragment: DocumentFragment
    private lateinit var crashManager: CrashManager

    /** Told what the page's editor reports, on the main thread - see [onMessage]. */
    var editingListener: EditingListener? = null

    /** Told what the page's search reports, on the main thread - see [onMessage]. */
    var searchListener: SearchListener? = null

    /** Told what the page's `odr.readAloud` sends, on the main thread - see [onMessage]. */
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

    /** Whether the page holds a whole workbook and shows one sheet - see [PageList.show]. */
    var showsWorkbook = false

    /**
     * Progress 100 reported before the page commits leaves it blank
     * (https://stackoverflow.com/q/48082474/198996), so onPageFinished schedules a reload for
     * whatever never committed.
     */
    private val buggyWebViewHandler = Handler(Looper.getMainLooper())

    private var wasCommitCalled = false

    private val script = PageScript(context)
    private val bridge = PageBridge(::onMessage)
    private val gestures = PageGestures(this) { event -> super.onTouchEvent(event) }
    private val darkening = PageDarkening(this)
    private val printing = PagePrint(this, script, darkening)

    val editor = PageEditor(this, script)
    val pages = PageList(this, script)

    /** What [loadUrl] was last given: the only page whose failure is this document's. */
    private var loadedUrl: String? = null

    /** Whether the page on screen is being replaced - see [expectNewPage]. */
    private var isAwaitingNewPage = false

    private var isBridgeAttached = false
    private var destroyed = false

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

            darkening.isPresenting = value

            if (value) {
                gestures.cancelZoom()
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
        evaluateJavascript(slide?.toString() ?: script.call("firstSlideShown")) { from ->
            if (destroyed || !presenting) {
                return@evaluateJavascript
            }

            // for the keys of a keyboard or a presenter's remote
            requestFocus()
            // the show fills the window, not the part a zoomed page shows
            zoomBy(0.02f)
            val first = from?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            evaluateJavascript(script.call("startSlideShow", first, slide == null)) {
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

                    printing.onPageFinished()

                    // a sheet loads a page per tab, and each one is a page of its own to wire up
                    if (isOwnContent(url) && editor.isEditing) {
                        editor.apply()
                    }

                    if (isOwnContent(url)) {
                        darkening.applyColorScheme()
                        askForTextScale()
                        askForOffers()
                        searchListener?.onPageLoaded()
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
                    documentFragment.outcomes.onPageFailed()
                    return true
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean = !request.isForMainFrame || openExternal(request.url)
            }

        setDownloadListener { url, _, _, _, _ -> openExternal(Uri.parse(url)) }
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

    /** During an edit, where a swipe may be a mark or a selection instead. */
    fun turnPageUnlessMarking(by: Int) {
        evaluateJavascript(script.call("turnPageUnlessMarking", by), null)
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

    val isDarkeningAllowed: Boolean
        get() = darkening.isAllowed

    /** Allows document darkening when the app theme is dark. The caller knows the policy. */
    fun setDarkeningAllowed(allowed: Boolean) {
        darkening.isAllowed = allowed
    }

    /** See [PagePrint.prepare]. */
    fun preparePrint(then: (finished: () -> Unit) -> Unit) = printing.prepare(then)

    val scrollableWidth: Int
        get() = computeHorizontalScrollRange()

    val scrollableHeight: Int
        get() = computeVerticalScrollRange()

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

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean =
        if (presenting) super.onTouchEvent(event) else gestures.onTouchEvent(event)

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

        ask("window.odr && odr.getPosition ? odr.getPosition() : null") {
            if (it != null && it != "null") {
                place = it
            }
        }
    }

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
            gestures.cancelZoom()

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

        gestures.cancelZoom()

        readAloudListener?.onPageReplaced()
        readAloudListener = null
        slideShowEnded = null
        editingListener = null
        searchListener = null
        removeCallbacks(placeRequest)
        printing.cancel()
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

        documentFragment.outcomes.onPageFailed()
    }

    /** Whether [url] is the page [loadUrl] was last given, whichever page of it the hash names. */
    private fun isLoaded(url: String): Boolean =
        url.substringBefore('#') == loadedUrl?.substringBefore('#')

    /** Whether the page on screen is one of the core's, and stays. */
    val showsOwnContent: Boolean
        get() = !destroyed && !isAwaitingNewPage && url?.let { isOwnContent(it) } == true

    /** Whether [url] belongs to the active core server. */
    private fun isOwnContent(url: String): Boolean = CoreLoader.isHostedUri(Uri.parse(url))

    private fun attachBridge(attach: Boolean) {
        if (attach == isBridgeAttached) {
            return
        }

        if (attach) {
            addJavascriptInterface(bridge, PageBridge.NAME)
        } else {
            removeJavascriptInterface(PageBridge.NAME)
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

    /** Runs [script]; [callback] is left out where the page that was asked is gone by then. */
    fun ask(script: String, callback: (String?) -> Unit) {
        val asked = pageLoads
        evaluateJavascript(script) {
            if (!destroyed && asked == pageLoads) {
                callback(it)
            }
        }
    }

    private fun askForTextScale() {
        ask("window.odr && odr.getTextScale ? odr.getTextScale() : null") {
            textScale = it?.toFloatOrNull()
            textScaleListener?.invoke(textScale)
        }
    }

    private fun askForOffers() {
        ask("window.odr && odr.getCapabilities ? odr.getCapabilities().editing : null") {
            val editing = PageScript.json(it)
            val isFirst = offers == null
            offers =
                EditingTools.Offers(
                    PageScript.strings(editing?.optJSONArray("gestures")).toSet(),
                    PageScript.strings(editing?.optJSONArray("formats")).toSet(),
                )
            offersListener?.invoke(isFirst)
        }
    }

    /** Lays the text out anew at [scale], keeping the place; the file keeps its own sizes. */
    fun setTextScale(scale: Float) {
        if (textScale == null) {
            return
        }
        evaluateJavascript("window.odr && odr.setTextScale && odr.setTextScale($scale)", null)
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

    private fun onMessage(type: String, message: JSONObject) {
        // posted from the bridge's thread, so it can arrive after the page is gone
        if (destroyed) {
            return
        }

        val detail = message.optJSONObject("detail") ?: JSONObject()

        when (type) {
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
            "printReady" -> printing.finish()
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

        /** From here on the page answers. */
        fun onPageLoaded() {}

        /** Another sheet or a reload took the page, and its marks with it. */
        fun onPageReplaced() {}
    }

    private companion object {
        const val JAVASCRIPT_SCHEME = "javascript:"

        const val PLACE_DELAY_MS = 150L
    }
}
