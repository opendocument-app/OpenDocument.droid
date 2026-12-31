package app.opendocument.droid.ui.widget

/**
 * Gets [page] ready for a print, which shows what has not loaded as empty space: every part of it
 * with its fonts and images.
 */
class PagePrint(
    private val page: PageView,
    private val script: PageScript,
    private val darkening: PageDarkening,
) {

    /** What to call once the page has answered; null while none is waiting. */
    private var onReady: (() -> Unit)? = null
    private val timeout = Runnable { finish() }

    /**
     * Calls [then] on the main thread, after [TIMEOUT_MS] at the latest. Printing a darkened
     * document wastes ink, so the page is light until the callback handed to [then] is called, once
     * all of it is read.
     */
    fun prepare(then: (finished: () -> Unit) -> Unit) {
        if (!page.isAlive || onReady != null) return

        darkening.suspend()
        onReady = { then { if (page.isAlive) darkening.resume() } }

        // the page has a timeout too, but a page that hangs or is replaced never answers
        page.postDelayed(timeout, TIMEOUT_MS)
        ask()
    }

    /** The page that was asked is gone, and the new one has loaded. */
    fun onPageFinished() {
        if (onReady != null) {
            ask()
        }
    }

    /** The page answers with `printReady`, whether or not all of it loaded. */
    private fun ask() {
        if (page.showsWorkbook) {
            page.evaluateJavascript(script.call("printCurrentSheetOnly"), null)
        }
        page.evaluateJavascript(
            "!!(window.odr && odr.preparePrint && odr.preparePrint({timeout: $TIMEOUT_MS}))"
        ) {
            if (it != "true") {
                finish()
            }
        }
    }

    fun finish() {
        page.removeCallbacks(timeout)

        val ready = onReady ?: return
        onReady = null
        if (page.isAlive) {
            ready()
        }
    }

    fun cancel() {
        page.removeCallbacks(timeout)
        onReady = null
    }

    private companion object {
        const val TIMEOUT_MS = 30000L
    }
}
