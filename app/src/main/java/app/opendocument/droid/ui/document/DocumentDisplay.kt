package app.opendocument.droid.ui.document

import app.opendocument.droid.document.IdentifiedFile
import app.opendocument.droid.document.ReadingPosition
import app.opendocument.droid.settings.DocumentDarkening
import app.opendocument.droid.settings.PageByPageSetting
import app.opendocument.droid.settings.PaginationSetting
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.DocumentViewModel

/** Changes how the open document looks: its colours, text size and layout. */
class DocumentDisplay(
    private val fragment: DocumentFragment,
    private val state: DocumentViewModel,
) {

    /** Tells the page whether it may follow the app into night mode - see [DocumentDarkening]. */
    fun applyDarkening(file: IdentifiedFile) {
        fragment.pageView?.setDarkeningAllowed(
            DocumentDarkening.isAllowed(fragment.requireContext(), file.mimeType)
        )
    }

    /** Follows [DocumentDarkening] at once: a webview setting, so nothing is rendered again. */
    fun followDarkening() {
        val document = state.lastDocument ?: return

        applyDarkening(document.file)
        fragment.onDarkeningChanged(document)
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
    fun followPageByPage() {
        // a page of a text is another one in the other layout, the text at the top is not
        if (PaginationSetting.affects(state.lastDocument?.file?.mimeType)) renderAgain()
        else renderAgainAtPage()
    }

    /**
     * Renders the document again at the page on screen: from one layout to the other, no scroll
     * position means the same place.
     */
    private fun renderAgainAtPage() {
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

            val position =
                ReadingPosition.atPage(maxOf(state.lastSelectedTab, 0), result?.toIntOrNull())
            fragment.opening.reload(document, position)
        }
    }
}
