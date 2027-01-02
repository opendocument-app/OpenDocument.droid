package app.opendocument.droid.ui.document

import android.view.View
import app.opendocument.droid.document.LoadedDocument
import app.opendocument.droid.document.ReadingPosition
import app.opendocument.droid.nonfree.AnalyticsManager
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.DocumentViewModel
import app.opendocument.droid.ui.widget.PartTabs

/**
 * Shows the parts of the open document, such as the sheets of a workbook, and keeps their tabs in
 * [tabsRow] in step with the [page]. [onChanged] hears of another selection or list.
 */
class DocumentParts(
    private val fragment: DocumentFragment,
    private val state: DocumentViewModel,
    private val editing: DocumentEditing,
    private val analyticsManager: AnalyticsManager,
    tabsRow: View,
    page: View,
    private val onChanged: () -> Unit,
) : OverviewController.Sheets {

    private val listener =
        object : PartTabs.Listener {
            override val canChangeSheets: Boolean
                get() = canChange

            override fun onSelected(index: Int, name: String) = showPart(index, name)

            override fun onAddSheet() = editing.ifUnlocked {
                insert(maxOf(state.lastSelectedTab, 0))
            }

            override fun onMoveSheet(from: Int, to: Int) = editing.ifUnlocked {
                analyticsManager.report(if (to < from) "edit_sheet_left" else "edit_sheet_right")
                fragment.pageView?.pages?.moveSheet(from, to)
            }

            override fun onDeleteSheet(index: Int) = editing.ifUnlocked {
                analyticsManager.report("edit_sheet_delete")
                fragment.pageView?.pages?.removeSheet(index)
            }
        }

    private val tabs = PartTabs(tabsRow, page, listener)
    private val cutNotice = SheetCutNotice(fragment.requireActivity())

    override val names: List<String>
        get() = tabs.names

    override val shown: Int
        get() = tabs.selected

    override val canChange: Boolean
        get() =
            fragment.isEditing() &&
                state.lastDocument?.wholeWorkbook == true &&
                fragment.pageView?.offers?.gestures?.contains("insertSheet") == true

    override fun show(index: Int) = tabs.select(index)

    override fun insert(index: Int) {
        analyticsManager.report("edit_sheet_add")
        fragment.pageView?.pages?.insertSheet(index)
    }

    /** What the tabs take away at the bottom of the document. */
    val heightBelow: Int
        get() = tabs.heightBelow

    /** Shows [document] where it was left, or from its start. */
    fun open(document: LoadedDocument, position: ReadingPosition?) {
        val titles = document.partTitles
        val tab = position?.tab?.coerceIn(0, maxOf(titles.lastIndex, 0)) ?: 0

        if (document.wholeWorkbook) {
            // the page has every sheet, and opens at the one the reader left
            state.lastSelectedTab = tab
            tabs.show(titles)
            tabs.follow(tabs.names, tab)
            load(ReadingPosition.urlAt(document.partUris[0].toString(), tab))
            cutNotice.report(document, tab)
        } else if (titles.size > 1) {
            tabs.show(titles)
            tabs.select(tab)
        } else if (titles.size == 1) {
            // the page named in the hash too, so that a slide show does not start by turning pages
            load(ReadingPosition.urlAt(document.partUris[0].toString(), position?.page))

            // with tabs it is the tab listener that says this
            cutNotice.report(document, 0)
        }
    }

    /** The view is a new one, and the tabs with it. [hasPage] where that came back by itself. */
    fun openAgain(document: LoadedDocument, hasPage: Boolean) {
        if (document.partTitles.size > 1 || document.wholeWorkbook) {
            tabs.show(document.partTitles)
            tabs.select(maxOf(state.lastSelectedTab, 0))
        }

        // several parts are loaded by their tabs
        if (!hasPage && document.partUris.size == 1) {
            val sheet = state.lastSelectedTab.takeIf { document.wholeWorkbook && it >= 0 }
            load(ReadingPosition.urlAt(document.partUris[0].toString(), sheet))
        }
    }

    fun clear() {
        tabs.clear()
        state.lastSelectedTab = -1
    }

    /** Above the page, or below it in a [wide] window. */
    fun place(wide: Boolean) = tabs.place(below = wide)

    fun layOut() = tabs.layOut()

    fun onLaidOut(action: () -> Unit) = tabs.onLaidOut(action)

    /** A tab can be tapped while the page loads. From then on the tabs follow the page. */
    fun onPageReady(document: LoadedDocument) {
        if (document.wholeWorkbook) {
            fragment.pageView?.pages?.show(maxOf(state.lastSelectedTab, 0))
        }
    }

    /** The page shows another sheet by itself: a hit of the search, an undo, a new sheet. */
    fun onPageShown(page: Int) {
        // until the page has loaded the tabs lead, see onPageReady
        if (state.lastDocument?.wholeWorkbook != true || fragment.pageView?.offers == null) {
            return
        }

        if (fragment.isEditing()) followSheets() else follow(tabs.names, page)
    }

    fun onEdited() {
        if (fragment.isEditing() && state.lastDocument?.wholeWorkbook == true) {
            followSheets()
        }
    }

    /** The tabs as the page has the sheets now: an edit can add, take, move or restore one. */
    private fun followSheets() {
        val document = state.lastDocument
        fragment.pageView?.pages?.readSheets { names, page ->
            if (fragment.isAdded && document === state.lastDocument) {
                follow(names, page)
            }
        }
    }

    private fun follow(names: List<String>, selected: Int) {
        state.lastSelectedTab = selected
        tabs.follow(names, selected)
        onChanged()
    }

    private fun showPart(index: Int, name: String) {
        val document = checkNotNull(state.lastDocument) { "no document is open" }

        if (document.wholeWorkbook) {
            if (state.lastSelectedTab != index) {
                state.lastSelectedTab = index
                fragment.pageView?.pages?.show(index)
                // an edit can have moved the sheet, its name is the same
                cutNotice.report(document, document.partTitles.indexOf(name))
            }

            return
        }

        // an edited document must not switch away from the page being edited
        if (document.request.editable && state.lastSelectedTab >= 0) {
            tabs.selectLater { state.lastSelectedTab }

            return
        }

        // in every mode, so the indicator is back on the page the user was looking at after the
        // view is recreated
        state.lastSelectedTab = index
        load(document.partUris[index].toString())
        cutNotice.report(document, index)
    }

    private fun load(url: String) {
        editing.onNewPage()
        fragment.pageView?.loadUrl(url)
    }
}
