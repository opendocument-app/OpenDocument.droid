package app.opendocument.droid.ui.widget

import android.content.Context
import android.graphics.Bitmap
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.opendocument.droid.R

/**
 * The pages of a pdf, the slides of a presentation or the sheets of a workbook, small. A tap goes
 * to one. Where the page takes changes, the tools below act on the current one, and a drag moves
 * the one it holds. A phone is filled by it, a wide window has it beside the page.
 */
class PageOverview(context: Context, attributeSet: AttributeSet?) :
    FrameLayout(context, attributeSet) {

    /** [ratio] is the width by the height as shown, [turn] the degrees its picture lacks. */
    data class Page(
        val id: Int,
        val name: String? = null,
        val ratio: Float = 1f,
        val turn: Int = 0,
        val hasPicture: Boolean = false,
    )

    enum class Tool {
        TURN,
        ADD,
        EARLIER,
        LATER,
        DELETE,
    }

    interface Listener {
        /** [wasCurrent] where it was the one the reader is at already. */
        fun onPageChosen(index: Int, wasCurrent: Boolean)

        fun onPageTool(tool: Tool, index: Int)

        fun onPageMoved(from: Int, to: Int)

        /** The pages near the visible part, the visible ones first. */
        fun onPicturesWanted(ids: List<Int>)

        fun pictureOf(id: Int): Bitmap?

        fun onOverviewClosed()
    }

    class ToolButton(
        val tool: Tool,
        @param:DrawableRes val icon: Int,
        @param:StringRes val label: Int,
    )

    var listener: Listener? = null

    private val title: TextView
    private val list: RecyclerView
    private val tools: ViewGroup
    private val studio: ViewGroup
    private val adapter = Adapter()

    private var pages = emptyList<Page>()
    private var current = 0
    private var changes = false
    private var locked = false

    /** Where a drag started, or null. */
    private var draggedFrom: Int? = null

    init {
        LayoutInflater.from(context).inflate(R.layout.view_page_overview, this, true)
        title = findViewById(R.id.page_overview_title)
        list = findViewById(R.id.page_overview_list)
        tools = findViewById(R.id.page_overview_tools)
        studio = findViewById(R.id.page_overview_studio)

        // nothing below it is touched
        isClickable = true

        list.adapter = adapter
        list.itemAnimator = null
        list.addOnScrollListener(
            object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) =
                    askForPictures()
            }
        )
        list.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) post { layOut() }
        }
        ItemTouchHelper(Drag()).attachToRecyclerView(list)

        findViewById<View>(R.id.page_overview_close).setOnClickListener {
            listener?.onOverviewClosed()
        }
    }

    /** [webView] draws the pictures, out of sight behind the list. */
    fun setStudio(webView: WebView?, widthDp: Int, heightDp: Int) {
        studio.removeAllViews()
        if (webView != null) {
            val density = resources.displayMetrics.density
            studio.addView(
                webView,
                LayoutParams((widthDp * density).toInt(), (heightDp * density).toInt()),
            )
        }
    }

    val isEmpty: Boolean
        get() = pages.isEmpty()

    fun open(@StringRes name: Int) {
        title.setText(name)
        pages = emptyList()
        current = 0
        visibility = VISIBLE
    }

    /**
     * The [buttons] for the current page, none where the document takes no changes. [marked] gives
     * them pro's dot, and [locked] dims them as well: they only offer pro.
     */
    fun setTools(buttons: List<ToolButton>, marked: Boolean, locked: Boolean) {
        this.locked = locked
        changes = buttons.isNotEmpty()
        tools.removeAllViews()
        tools.isVisible = changes
        for (button in buttons) {
            val view = LayoutInflater.from(context).inflate(R.layout.item_page_tool, tools, false)
            view.findViewById<ImageView>(R.id.page_tool_icon).setImageResource(button.icon)
            view.findViewById<View>(R.id.page_tool_pro_dot).isVisible = marked
            val label = context.getString(button.label)
            view.contentDescription =
                if (marked) context.getString(R.string.tool_pro_label, label) else label
            TooltipCompat.setTooltipText(view, view.contentDescription)
            view.setOnClickListener { listener?.onPageTool(button.tool, current) }
            view.tag = button.tool
            tools.addView(view)
        }
        showWhatIsLeft()
    }

    /**
     * The [pages] as they are now. Without [current] the page chosen last stays it, or the one that
     * is new, whatever the document has scrolled to.
     */
    fun setPages(pages: List<Page>, current: Int?) {
        // a drag under way ends with an edit, which brings the pages again
        if (draggedFrom != null) {
            return
        }

        val first = this.pages.isEmpty()
        val before = this.current
        change(pages, (current ?: indexToKeep(pages)).coerceIn(0, maxOf(pages.size - 1, 0)))
        val moved = before != this.current
        layOut()
        if (first || moved) {
            show(this.current, centered = first)
        }
        showWhatIsLeft()
        list.post { askForPictures() }
    }

    /** Moves the page at [from] at once: the document says so only after a while. */
    fun move(from: Int, to: Int) {
        if (from !in pages.indices || to !in pages.indices) {
            return
        }

        change(pages.toMutableList().apply { add(to, removeAt(from)) }, to)
        show(to, centered = false)
        showWhatIsLeft()
    }

    /** Binds only the tiles that look different: typing brings the pages again and again. */
    private fun change(pages: List<Page>, current: Int) {
        val oldPages = this.pages
        val oldCurrent = this.current
        this.pages = pages
        this.current = current

        DiffUtil.calculateDiff(
                object : DiffUtil.Callback() {
                    override fun getOldListSize() = oldPages.size

                    override fun getNewListSize() = pages.size

                    override fun areItemsTheSame(old: Int, new: Int) =
                        oldPages[old].id == pages[new].id

                    // a tile shows its number as well
                    override fun areContentsTheSame(old: Int, new: Int) =
                        old == new &&
                            oldPages[old] == pages[new] &&
                            (old == oldCurrent) == (new == current)
                }
            )
            .dispatchUpdatesTo(adapter)
    }

    private fun indexToKeep(pages: List<Page>): Int {
        val known = this.pages.map { it.id }.toSet()
        val added = pages.singleOrNull { it.id !in known }?.takeIf { known.isNotEmpty() }
        val kept = added?.id ?: this.pages.getOrNull(current)?.id

        return pages.indexOfFirst { it.id == kept }.takeIf { it >= 0 } ?: current
    }

    fun setCurrent(index: Int) {
        if (index == current || index !in pages.indices) {
            return
        }

        val before = current
        current = index
        adapter.notifyItemChanged(before)
        adapter.notifyItemChanged(index)
        show(index, centered = false)
        showWhatIsLeft()
    }

    /** The picture of the page with [id] is there. */
    fun onPicture(id: Int) {
        val index = pages.indexOfFirst { it.id == id }
        if (index < 0) {
            return
        }

        val holder = list.findViewHolderForAdapterPosition(index) as? Holder
        // one just out of sight can come back as it is, without being bound
        if (holder != null) adapter.showPicture(holder) else adapter.notifyItemChanged(index)
    }

    private fun show(index: Int, centered: Boolean) {
        val manager = list.layoutManager as? LinearLayoutManager ?: return
        if (centered) {
            manager.scrollToPositionWithOffset(index, list.height / 3)
        } else {
            list.scrollToPosition(index)
        }
    }

    private fun showWhatIsLeft() {
        for (index in 0 until tools.childCount) {
            val view = tools.getChildAt(index)
            view.isEnabled =
                when (view.tag) {
                    Tool.EARLIER -> current > 0
                    Tool.LATER -> current < pages.size - 1
                    Tool.DELETE -> pages.size > 1 && !isLastOfFile(current)
                    else -> pages.isNotEmpty()
                }
            view.alpha = if (!view.isEnabled) DISABLED_ALPHA else if (locked) PRO_ALPHA else 1f
        }
    }

    /** A pdf keeps one page of its own, whatever blank ones it got. */
    private fun isLastOfFile(index: Int) =
        pages.getOrNull(index)?.hasPicture == true && pages.count { it.hasPicture } == 1

    /** Names stand in a list, pictures in as many columns as fit. */
    private fun layOut() {
        val columns =
            if (pages.firstOrNull()?.name != null) 1
            else
                (list.width / (TILE_DP * resources.displayMetrics.density))
                    .toInt()
                    .coerceIn(1, MAX_COLUMNS)
        val manager = list.layoutManager as? GridLayoutManager
        if (manager == null) {
            list.layoutManager = GridLayoutManager(context, columns)
        } else if (manager.spanCount != columns) {
            manager.spanCount = columns
        }
    }

    private fun askForPictures() {
        val manager = list.layoutManager as? GridLayoutManager ?: return
        val first = manager.findFirstVisibleItemPosition()
        val last = manager.findLastVisibleItemPosition()
        if (first < 0 || pages.isEmpty()) {
            return
        }

        val near = last - first + 1
        val order = (first..last) + (last + 1..last + near) + (first - 1 downTo first - near)
        listener?.onPicturesWanted(
            order.mapNotNull { pages.getOrNull(it) }.filter { it.hasPicture }.map { it.id }
        )
    }

    private class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val sheet: PageSheet? = view.findViewById(R.id.page_tile_sheet)
        val name: TextView = view.findViewById(R.id.page_tile_name)
    }

    private inner class Adapter : RecyclerView.Adapter<Holder>() {

        override fun getItemCount(): Int = pages.size

        override fun getItemViewType(position: Int): Int =
            if (pages[position].name != null) R.layout.item_page_name else R.layout.item_page_tile

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val holder = Holder(LayoutInflater.from(context).inflate(viewType, parent, false))
            holder.itemView.setOnClickListener {
                val position = holder.bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    val wasCurrent = position == current
                    setCurrent(position)
                    listener?.onPageChosen(position, wasCurrent)
                }
            }

            return holder
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val page = pages[position]
            holder.name.text = page.name ?: (position + 1).toString()
            holder.itemView.isActivated = position == current
            holder.itemView.isSelected = position == current
            showPicture(holder)
        }

        fun showPicture(holder: Holder) {
            val page = pages.getOrNull(holder.bindingAdapterPosition) ?: return
            holder.sheet?.show(listener?.pictureOf(page.id), page.ratio, page.turn)
        }
    }

    /** A long press lifts a page, and it is moved once let go: one edit for the whole way. */
    private inner class Drag :
        ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or
                ItemTouchHelper.DOWN or
                ItemTouchHelper.START or
                ItemTouchHelper.END,
            0,
        ) {

        override fun isLongPressDragEnabled(): Boolean = changes && !locked

        override fun onMove(
            recyclerView: RecyclerView,
            viewHolder: RecyclerView.ViewHolder,
            target: RecyclerView.ViewHolder,
        ): Boolean {
            val from = viewHolder.bindingAdapterPosition
            val to = target.bindingAdapterPosition
            if (from !in pages.indices || to !in pages.indices) {
                return false
            }

            draggedFrom = draggedFrom ?: from
            val currentId = pages.getOrNull(current)?.id
            pages = pages.toMutableList().apply { add(to, removeAt(from)) }
            current = pages.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
            adapter.notifyItemMoved(from, to)

            return true
        }

        override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

        override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
            super.clearView(recyclerView, viewHolder)

            val from = draggedFrom ?: return
            draggedFrom = null
            // the numbers of all it passed
            list.post { adapter.notifyItemRangeChanged(0, adapter.itemCount) }
            listener?.onPageMoved(from, viewHolder.bindingAdapterPosition)
        }
    }

    private companion object {
        const val TILE_DP = 112
        const val MAX_COLUMNS = 6
        const val DISABLED_ALPHA = 0.38f
        const val PRO_ALPHA = 0.45f
    }
}
