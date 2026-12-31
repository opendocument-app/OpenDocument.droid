package app.opendocument.droid.ui.document

import app.opendocument.droid.document.IdentifiedFile
import app.opendocument.droid.document.ReadingPosition
import app.opendocument.droid.nonfree.AnalyticsManager
import app.opendocument.droid.settings.DocumentDarkening
import app.opendocument.droid.settings.PageByPageSetting
import app.opendocument.droid.settings.PaginationSetting
import app.opendocument.droid.settings.TextSizeSetting
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.DocumentViewModel

/** Changes how the open document looks: its colours, text size and layout. */
class DocumentDisplay(
    private val fragment: DocumentFragment,
    private val state: DocumentViewModel,
    private val analyticsManager: AnalyticsManager,
) {

    /** Tells the page whether it may follow the app into night mode - see [DocumentDarkening]. */
    fun applyDarkening(file: IdentifiedFile) {
        fragment.pageView?.setDarkeningAllowed(
            DocumentDarkening.isAllowed(fragment.requireContext(), file.mimeType)
        )
    }

    /**
     * Flips that answer for every document of this kind, and shows it straight away: darkening is a
     * webview setting, so nothing is rendered again.
     */
    fun toggleDarkening() {
        val document = state.lastDocument ?: return

        val context = fragment.requireContext()
        val mimeType = document.file.mimeType
        DocumentDarkening.setAllowed(
            context,
            DocumentDarkening.kindOf(mimeType),
            !DocumentDarkening.isAllowed(context, mimeType),
        )

        applyDarkening(document.file)
        fragment.onDarkeningChanged(document)
    }

    /** Sets the reading size of every text document, and lays this one out anew at it. */
    fun setTextScale(scale: Float) {
        analyticsManager.report("text_size_" + TextSizeSetting.percent(scale))

        TextSizeSetting.setScale(fragment.requireContext(), scale)
        fragment.pageView?.setTextScale(scale)
    }

    /**
     * The document again, for what is decided while translating: the margins [PaginationSetting]
     * now says, or the editing scope that the pass brings.
     */
    fun renderAgain() {
        val document = state.lastDocument ?: return
        val position =
            fragment.currentPosition() ?: ReadingPosition(maxOf(state.lastSelectedTab, 0), null)
        fragment.opening.reload(document, position)
    }

    /** A pdf or a text one page at a time, or in one column again - see [PageByPageSetting]. */
    fun togglePageByPage() {
        val context = fragment.requireContext()
        val mimeType = state.lastDocument?.file?.mimeType ?: return
        val enabled = !PageByPageSetting.isEnabled(context, mimeType)

        // a page of a text is another one in the other layout, the text at the top is not
        if (PaginationSetting.affects(mimeType)) {
            PageByPageSetting.setEnabled(context, mimeType, enabled)
            renderAgain()
        } else {
            renderAgainAtPage { PageByPageSetting.setEnabled(context, mimeType, enabled) }
        }
    }

    /**
     * [change]s how the document is laid out, and renders it again at the page on screen: from one
     * layout to the other, no scroll position means the same place.
     */
    private fun renderAgainAtPage(change: () -> Unit) {
        val pageView = fragment.pageView
        val document = state.lastDocument
        if (!fragment.isAdded || pageView == null || document == null) {
            return
        }

        pageView.evaluateJavascript("window.odr && odr.getPage ? odr.getPage() : null") { result ->
            if (
                !fragment.isAdded ||
                    state.lastDocument !== document ||
                    state.isReplaced(document.request)
            ) {
                return@evaluateJavascript
            }

            change()
            val position =
                ReadingPosition.atPage(maxOf(state.lastSelectedTab, 0), result?.toIntOrNull())
            fragment.opening.reload(document, position)
        }
    }
}
