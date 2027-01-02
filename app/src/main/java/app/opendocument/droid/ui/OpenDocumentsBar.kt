package app.opendocument.droid.ui

import android.view.View
import android.view.ViewGroup
import app.opendocument.droid.library.OpenDocuments
import app.opendocument.droid.ui.activity.MainActivity
import app.opendocument.droid.ui.widget.DocumentTabs

/**
 * What shows the open documents over the one being read: tabs in a wide window, which move into the
 * bar of the edit mode while that is up, and else a number that opens a list.
 */
class OpenDocumentsBar(
    private val activity: MainActivity,
    private val tabs: DocumentTabs,
) {

    /** The same tabs in the bar of the edit mode, while that is up. */
    private var tabsInBar: DocumentTabs? = null
    private var sheet: OpenDocumentsSheet? = null

    private val listener =
        object : DocumentTabs.Listener {
            override fun onTabClicked(id: String) = activity.switcher.show(id)

            override fun onTabClosed(id: String) = activity.switcher.close(id)

            override fun onListClicked() = showList()

            override fun onSideBySideClicked() = activity.switcher.toggleSideBySide()
        }

    init {
        tabs.listener = listener
    }

    private val hasTabs: Boolean
        get() =
            activity.isWide &&
                activity.halves.focused != null &&
                OpenDocuments.all(activity).size > 1

    fun showList() {
        activity.analyticsManager.report("open_documents")

        sheet?.dismiss()
        sheet = OpenDocumentsSheet(activity).also { it.show() }
    }

    /** The tabs for the bar of the edit mode, where there are any. They are empty until [show]. */
    fun newTabsForBar(): DocumentTabs? {
        tabsInBar =
            if (hasTabs)
                DocumentTabs(activity).also {
                    it.layoutParams =
                        ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                    it.listener = listener
                }
            else null

        return tabsInBar
    }

    fun onBarClosed() {
        tabsInBar = null
    }

    /** Follows the open documents. [isVisible] tells whether there is room over the document. */
    fun show(isVisible: Boolean) {
        val documents = OpenDocuments.all(activity)
        val halves = activity.halves
        val count = if (activity.isWide) 0 else documents.size
        halves.all.forEach { it.setOpenDocuments(count) }

        val inBar = tabsInBar
        tabs.visibility = if (hasTabs && inBar == null && isVisible) View.VISIBLE else View.GONE
        if (hasTabs) {
            val state =
                DocumentTabs.State(
                    documents.map { DocumentTabs.Tab(it.id, it.file.filename, it.hasUnsavedEdits) },
                    halves.focused?.openId,
                    halves.shownIds.toSet(),
                    if (activity.hasRoomForTwo) halves.other != null else null,
                )
            (inBar ?: tabs).show(state)
        }
    }

    fun close() {
        sheet?.dismiss()
    }
}
