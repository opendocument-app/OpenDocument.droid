package app.opendocument.droid.document

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.os.HandlerCompat
import app.opendocument.core.Html
import app.opendocument.core.HtmlColorScheme
import app.opendocument.core.HtmlConfig
import app.opendocument.core.HtmlService
import app.opendocument.core.HtmlViewKind
import java.util.concurrent.Executors
import org.json.JSONArray

/**
 * Small pictures of the pages of a pdf or the slides of a presentation, taken one after the other
 * from the core's own render of [document]. Only what the overview asks for is made and kept, in
 * memory alone.
 *
 * Belongs to the main thread. Decoding and rendering have a thread of their own.
 */
class PagePictures(
    private val context: Context,
    private val document: LoadedDocument,
    dark: Boolean,
    private val onError: (Throwable) -> Unit,
) {

    /** Told the id of a page that has a new picture. */
    var onPicture: ((Int) -> Unit)? = null

    /** Where a page is rendered. It has to be in the window, behind something opaque. */
    val webView: WebView = newWebView()

    private val pictures = mutableMapOf<Int, Bitmap>()

    /** Taken before the last edit: shown until the new one is there. */
    private val stale = mutableSetOf<Int>()
    private val failed = mutableSetOf<Int>()

    /** The view of each page's id: its index among the core's views of one page. */
    private var views = emptyMap<Int, Int>()
    private var wanted = emptyList<Int>()
    private var loading: Int? = null
    private var operations: String? = null

    private val main = Handler(Looper.getMainLooper())
    private val timeout = Any()
    private val worker = Executors.newSingleThreadExecutor()

    /** Counts the pages loaded, so that a late answer about one is not taken for the next. */
    private var load = 0

    /** The [load] that said all of it is there. */
    private var complete = 0

    /** Counts the renders, so that a late answer of an older one is dropped. */
    @Volatile private var revision = 0
    private var isOpen = false
    private var isClosed = false

    /** Only touched on [worker]. */
    private var service: HtmlService? = null
    private var paths = emptyList<String>()

    /** Whether the pictures follow the app into night mode. */
    var dark = dark
        set(value) {
            if (field != value) {
                field = value
                open()
            }
        }

    init {
        open()
    }

    fun pictureOf(id: Int): Bitmap? = pictures[id]

    /** The [views] by page, and the unsaved [operations] of a presentation the pictures show. */
    fun update(views: Map<Int, Int>, operations: String?) {
        this.views = views
        if (operations != this.operations) {
            this.operations = operations
            open()
        }
        makeNext()
    }

    /** The pages to have, the most urgent first. The picture of any other is let go. */
    fun want(ids: List<Int>) {
        if (ids == wanted) {
            return
        }

        wanted = ids
        pictures.keys.retainAll(ids.toSet())
        makeNext()
    }

    fun close() {
        isClosed = true
        revision++
        load++
        main.removeCallbacksAndMessages(null)
        pictures.clear()
        webView.destroy()
        worker.execute { service?.close() }
        worker.shutdown()
    }

    private fun open() {
        isOpen = false
        load++
        main.removeCallbacksAndMessages(timeout)
        loading = null
        stale += pictures.keys
        failed.clear()

        val opening = ++revision
        val operations = operations
        val dark = dark
        worker.execute {
            if (opening != revision) {
                // edited again before its turn came
                return@execute
            }
            val opened =
                try {
                    service?.close()
                    service = null
                    service = render(operations, dark)
                    paths =
                        service!!
                            .listViews()
                            .filter { it.kind() != HtmlViewKind.DOCUMENT }
                            .map { it.path() }
                    true
                } catch (t: Throwable) {
                    onError(t)
                    false
                }
            main.post {
                if (opening == revision && opened && !isClosed) {
                    isOpen = true
                    makeNext()
                }
            }
        }
    }

    /** One service for every page, so that the file is parsed once. */
    private fun render(operations: String?, dark: Boolean): HtmlService {
        val cached = checkNotNull(FileCache.getCacheFile(context, document.file.cacheUri))
        val file =
            CoreLoader.openDecrypted(
                cached.path,
                document.request.password,
                document.file.filename,
            )

        val config = HtmlConfig()
        // each page whole in itself: it is loaded without a server
        config.embedImages = true
        config.embedShippedResources = true
        config.relativeResourcePaths = false
        config.viewportContent = VIEWPORT
        config.colorScheme = if (dark) HtmlColorScheme.DARK else HtmlColorScheme.LIGHT

        val edited =
            if (operations == null || !file.isDocumentFile) null
            else file.asDocumentFile().document().also { CoreLoader.applyEdits(it, operations) }

        return if (edited != null) Html.translate(edited, config) else Html.translate(file, config)
    }

    private fun makeNext() {
        if (!isOpen || loading != null || isClosed) {
            return
        }
        val id =
            wanted.firstOrNull { (it !in pictures || it in stale) && it !in failed && it in views }
                ?: return
        val view = views.getValue(id)
        val making = revision

        loading = id
        worker.execute {
            val html =
                try {
                    paths.getOrNull(view)?.let { service?.write(it) }?.toString(Charsets.UTF_8)
                } catch (t: Throwable) {
                    onError(t)
                    null
                }
            main.post {
                if (making != revision || loading != id) {
                    // edited since, or given up on: this is not the page that is waited for
                    return@post
                }
                if (html == null) {
                    finish(null)
                } else {
                    // the address, which nothing answers, tells this page from the one before
                    val address = ADDRESS + ++load
                    webView.loadDataWithBaseURL(
                        address,
                        html,
                        "text/html",
                        "utf-8",
                        null,
                    )
                    capture(load)
                }
            }
        }
        // a page that never answers does not hold up the others
        HandlerCompat.postDelayed(
            main,
            { if (making == revision && loading == id) finish(null) },
            timeout,
            PAGE_TIMEOUT_MS,
        )
    }

    private fun finish(picture: Bitmap?) {
        val id = loading ?: return

        loading = null
        // what is still asked about this page is not an answer about the next
        load++
        main.removeCallbacksAndMessages(timeout)
        stale -= id
        if (picture == null) {
            failed += id
        } else if (id in wanted) {
            pictures[id] = picture
            onPicture?.invoke(id)
        }
        makeNext()
    }

    /** Waits for the fonts and pictures of the page, then for a frame that has them. */
    private fun capture(load: Int) {
        if (!isLoading(load) || complete == load) {
            return
        }

        // whatever comes back: what is asked while the page is replaced is never answered
        HandlerCompat.postDelayed(main, { capture(load) }, timeout, POLL_MS)

        webView.evaluateJavascript(PAGE_BOX.replace("%", ADDRESS + load)) { answer ->
            if (!isLoading(load) || complete == load) {
                return@evaluateJavascript
            }
            val box =
                try {
                    JSONArray(answer)
                } catch (_: Exception) {
                    // null: not all of it is there yet
                    return@evaluateJavascript
                }
            complete = load

            val take = { if (isLoading(load)) finish(draw(box)) }
            webView.postVisualStateCallback(
                load.toLong(),
                object : WebView.VisualStateCallback() {
                    override fun onComplete(requestId: Long) = take()
                },
            )
            // a page that changes nothing on screen can leave that without an answer
            HandlerCompat.postDelayed(main, { take() }, timeout, FRAME_TIMEOUT_MS)
        }
    }

    private fun isLoading(load: Int) = !isClosed && load == this.load && loading != null

    /** The [box] is left, top, width and height of the page, as fractions of the window's width. */
    private fun draw(box: JSONArray): Bitmap? {
        val viewWidth = webView.width
        val left = (box.optDouble(0) * viewWidth).toFloat()
        val top = (box.optDouble(1) * viewWidth).toFloat()
        val width = (box.optDouble(2) * viewWidth).toFloat()
        val height = minOf((box.optDouble(3) * viewWidth).toFloat(), webView.height - top)
        if (!(width >= 1 && height >= 1)) {
            return null
        }

        val scale = PICTURE_WIDTH / width
        val bitmap =
            Bitmap.createBitmap(
                PICTURE_WIDTH,
                maxOf(1, (height * scale).toInt()),
                Bitmap.Config.RGB_565,
            )
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        canvas.scale(scale, scale)
        canvas.translate(-left - webView.scrollX, -top - webView.scrollY)
        webView.draw(canvas)

        return bitmap
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun newWebView(): WebView {
        val webView = WebView(context)
        // drawn by the compositor otherwise, which leaves a bitmap of ours empty
        webView.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        webView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        webView.isFocusable = false
        webView.isVerticalScrollBarEnabled = false
        webView.isHorizontalScrollBarEnabled = false

        val settings = webView.settings
        // only for asking the page whether it is complete
        settings.javaScriptEnabled = true
        settings.blockNetworkLoads = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.cacheMode = WebSettings.LOAD_NO_CACHE
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = false
        settings.minimumFontSize = 1
        settings.minimumLogicalFontSize = 1
        settings.textZoom = 100

        webView.webViewClient =
            object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean = true

                // the numbers stay where the pictures would be
                override fun onRenderProcessGone(
                    view: WebView,
                    detail: RenderProcessGoneDetail,
                ): Boolean {
                    if (!isClosed) {
                        isOpen = false
                        revision++
                    }

                    return true
                }
            }

        return webView
    }

    companion object {
        /** In pixels, enough for a tile on any phone. */
        private const val PICTURE_WIDTH = 320

        /** What [webView] is laid out at, in dp. A page wider than high leaves the rest empty. */
        const val WEB_VIEW_WIDTH_DP = 160
        const val WEB_VIEW_HEIGHT_DP = 320

        private const val ADDRESS = "https://page.invalid/"
        private const val POLL_MS = 30L
        private const val FRAME_TIMEOUT_MS = 500L
        private const val PAGE_TIMEOUT_MS = 10000L

        /** Fixed, as what a WebView zooms out by itself is not the same in all of them. */
        private const val VIEWPORT =
            "width=device-width,initial-scale=1,minimum-scale=1,maximum-scale=1,user-scalable=no"

        private const val PAGE_BOX =
            "(function () {" +
                "if (location.href !== '%' || document.readyState !== 'complete') return null;" +
                "if (document.fonts && document.fonts.status !== 'loaded') return null;" +
                "if (Array.prototype.some.call(document.images," +
                " function (i) { return !i.complete; })) return null;" +
                "var page = document.querySelector('.odr-page, [data-odr-page]') || document.body;" +
                "var w = document.documentElement.clientWidth, r = page.getBoundingClientRect();" +
                "if (!w || !r.width) return null;" +
                // the page is fitted to the window, again where that moved it
                "window.odrAppFit = window.odrAppFit || 0;" +
                "if (Math.abs(r.left) + Math.abs(r.top) + Math.abs(r.width - w) > 1" +
                " && ++window.odrAppFit < 10) {" +
                " var body = document.body; body.style.transform = 'none';" +
                " document.documentElement.style.overflow = 'hidden';" +
                " r = page.getBoundingClientRect();" +
                " var b = body.getBoundingClientRect(), s = w / r.width;" +
                " body.style.transformOrigin = '0 0';" +
                " body.style.transform = 'scale(' + s + ') translate(' +" +
                "  (b.left - b.left / s - r.left) + 'px,' + (b.top - b.top / s - r.top) + 'px)';" +
                " window.odrAppDrawn = undefined; return null; }" +
                "if (!window.odrAppDrawn) { if (window.odrAppDrawn === undefined) {" +
                " window.odrAppDrawn = false; requestAnimationFrame(function () {" +
                "  requestAnimationFrame(function () { window.odrAppDrawn = true; }); }); }" +
                " return null; }" +
                "return [r.left / w, r.top / w, r.width / w, r.height / w]; })()"
    }
}
