package app.opendocument.droid.ui.widget

import android.view.View
import android.widget.LinearLayout
import android.widget.PopupMenu
import androidx.core.view.isVisible
import app.opendocument.droid.R
import com.google.android.material.tabs.TabLayout

/**
 * The tabs of a document that comes in parts, such as the sheets of a workbook, with a button for a
 * new sheet. They share a column with the [page].
 */
class PartTabs(private val row: View, private val page: View, private val listener: Listener) {

    interface Listener {
        /** Whether sheets can be added, moved and deleted right now. */
        val canChangeSheets: Boolean

        fun onSelected(index: Int, name: String)

        fun onAddSheet()

        fun onMoveSheet(from: Int, to: Int)

        fun onDeleteSheet(index: Int)
    }

    private val tabs: TabLayout = row.findViewById(R.id.document_tabs)
    private val addButton: View = row.findViewById(R.id.document_tabs_add)
    private val column = row.parent as LinearLayout

    /** The page turned by itself and the tab follows, so the tab does not turn the page again. */
    private var isFollowing = false

    private val selectedListener =
        object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                if (!isFollowing) {
                    listener.onSelected(tab.position, tab.text.toString())
                }
            }

            override fun onTabUnselected(tab: TabLayout.Tab) {}

            override fun onTabReselected(tab: TabLayout.Tab) {
                if (!isFollowing && listener.canChangeSheets) {
                    showSheetMenu(tab)
                }
            }
        }

    init {
        addButton.setOnClickListener { listener.onAddSheet() }
    }

    val names: List<String>
        get() = (0 until tabs.tabCount).map { tabs.getTabAt(it)?.text.toString() }

    val selected: Int
        get() = tabs.selectedTabPosition

    private val isBelow: Boolean
        get() = column.indexOfChild(row) > column.indexOfChild(page)

    /** What the tabs take away at the bottom of the document. */
    val heightBelow: Int
        get() = if (isBelow && row.isVisible) row.height else 0

    /** None is selected until [select] or [follow]. */
    fun show(titles: List<String?>) {
        titles.forEachIndexed { i, title -> add(title ?: "Page ${i + 1}") }

        layOut()
        tabs.addOnTabSelectedListener(selectedListener)
    }

    fun clear() {
        tabs.clearOnTabSelectedListeners()
        tabs.removeAllTabs()
        row.visibility = View.GONE
    }

    fun select(index: Int) {
        tabs.getTabAt(index)?.select()
    }

    /** From inside [Listener.onSelected], where selecting another one has no effect yet. */
    fun selectLater(index: () -> Int) {
        tabs.postDelayed({ select(index()) }, 1)
    }

    /** Shows what the page has by now, without telling the listener. */
    fun follow(names: List<String>, selected: Int) {
        isFollowing = true
        if (names != this.names) {
            tabs.removeAllTabs()
            names.forEach { add(it) }
            layOut()
        }
        select(selected)
        isFollowing = false
    }

    /** One sheet has no tab to choose, except while sheets can be added beside it. */
    fun layOut() {
        val canChange = listener.canChangeSheets

        addButton.visibility = if (canChange) View.VISIBLE else View.GONE
        row.visibility =
            if (tabs.tabCount > 1 || (canChange && tabs.tabCount == 1)) View.VISIBLE else View.GONE
    }

    /** Above the page on a phone, below it in a wide window, as office apps have them. */
    fun place(below: Boolean) {
        if (below == isBelow) {
            return
        }

        column.removeView(row)
        column.addView(row, column.indexOfChild(page) + if (below) 1 else 0)
        tabs.setSelectedTabIndicatorGravity(
            if (below) TabLayout.INDICATOR_GRAVITY_TOP else TabLayout.INDICATOR_GRAVITY_BOTTOM
        )
    }

    /** A row that is gone is not laid out, its column is. */
    fun onLaidOut(action: () -> Unit) {
        column.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> action() }
    }

    private fun add(name: String) = tabs.addTab(tabs.newTab().setText(name), false)

    /** Moving and deleting sits at the tab of the sheet it is about. */
    private fun showSheetMenu(tab: TabLayout.Tab) {
        val index = tab.position
        val last = tabs.tabCount - 1
        val menu = PopupMenu(tabs.context, tab.view)

        fun offer(title: Int, isPossible: Boolean, action: () -> Unit) {
            val item = menu.menu.add(title)
            item.isEnabled = isPossible
            item.setOnMenuItemClickListener {
                action()
                true
            }
        }
        offer(R.string.sheet_move_left, index > 0) { listener.onMoveSheet(index, index - 1) }
        offer(R.string.sheet_move_right, index < last) { listener.onMoveSheet(index, index + 1) }
        offer(R.string.sheet_delete, last > 0) { listener.onDeleteSheet(index) }
        menu.show()
    }
}
