package app.opendocument.droid.ui.widget

import android.content.Context
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import app.opendocument.droid.R
import com.google.android.material.color.MaterialColors

/**
 * The open documents of a wide window as tabs, with side by side at the end. Tabs that find no room
 * go behind their number, which opens the list of all.
 */
class DocumentTabs(context: Context, attributeSet: AttributeSet? = null) :
    LinearLayout(context, attributeSet) {

    interface Listener {
        fun onTabClicked(id: String)

        fun onTabClosed(id: String)

        fun onListClicked()

        fun onSideBySideClicked()
    }

    data class Tab(val id: String, val name: String, val hasUnsavedEdits: Boolean)

    /** What the tabs show. [sideBySide] is null where the window has no room for it. */
    data class State(
        val documents: List<Tab>,
        val focused: String?,
        val shown: Set<String?>,
        val sideBySide: Boolean?,
    )

    var listener: Listener? = null

    private var state: State? = null
    private var laidOutWidth = 0

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(48)
        setPadding(context.dp(4), 0, context.dp(4), 0)
    }

    fun show(state: State) {
        // open documents change often, and a new tab knows nothing of the mouse or finger on it
        if (state == this.state) return
        this.state = state

        if (width == 0) doOnLayout { build() } else build()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)

        if (w != laidOutWidth) {
            post { build() }
        }
    }

    private fun build() {
        val state = state ?: return
        laidOutWidth = width
        removeAllViews()

        val count = state.documents.size
        val atEnd = if (state.sideBySide == null) 0 else context.dp(BUTTON_DP)
        val room = width - paddingStart - paddingEnd - atEnd
        val fitting = maxOf(room / context.dp(MIN_TAB_DP), 1)
        val visible =
            if (count <= fitting) count
            else maxOf((room - context.dp(BUTTON_DP)) / context.dp(MIN_TAB_DP), 1)
        val each =
            minOf(
                (room - if (visible < count) context.dp(BUTTON_DP) else 0) / maxOf(visible, 1),
                context.dp(MAX_TAB_DP),
            )

        for (document in visibleOf(state, visible)) {
            addView(
                newTab(document, state),
                LayoutParams(each - context.dp(TAB_GAP_DP), context.dp(40)).apply {
                    marginStart = context.dp(TAB_GAP_DP / 2)
                    marginEnd = context.dp(TAB_GAP_DP / 2)
                },
            )
        }
        if (visible < count) {
            addView(
                newButton(context.getString(R.string.open_documents) + ", " + count) {
                        listener?.onListClicked()
                    }
                    .apply {
                        setImageDrawable(
                            NumberDrawable(context, count).apply { setTint(iconColor()) }
                        )
                    }
            )
        }

        addView(View(context), LayoutParams(0, 1, 1f))

        val sideBySide = state.sideBySide ?: return
        addView(
            newButton(context.getString(R.string.side_by_side)) { listener?.onSideBySideClicked() }
                .apply {
                    id = R.id.document_side_by_side
                    setImageResource(R.drawable.ic_side_by_side)
                    isSelected = sideBySide
                    if (sideBySide) setBackgroundResource(R.drawable.bg_document_tab)
                }
        )
    }

    /** The first ones, with those on screen always among them. */
    private fun visibleOf(state: State, count: Int): List<Tab> {
        val visible = state.documents.take(count).toMutableList()
        for (document in state.documents.drop(count).filter { it.id in state.shown }) {
            val last = visible.indexOfLast { it.id !in state.shown }
            if (last >= 0) visible[last] = document
        }

        return visible
    }

    private fun newTab(document: Tab, state: State): View {
        val tab = LayoutInflater.from(context).inflate(R.layout.item_document_tab, this, false)
        val name = document.name
        val isShown = document.id in state.shown

        tab.isSelected = document.id == state.focused
        tab.findViewById<ImageView>(R.id.document_tab_icon)
            .setImageResource(DocumentIcon.forDocument(name))
        tab.findViewById<TextView>(R.id.document_tab_name).text = name
        tab.findViewById<View>(R.id.document_tab_unsaved).isVisible = document.hasUnsavedEdits
        tab.contentDescription =
            listOfNotNull(
                    name,
                    context.getString(R.string.alert_unsaved_changes).takeIf {
                        document.hasUnsavedEdits
                    },
                )
                .joinToString(", ")
        TooltipCompat.setTooltipText(tab, name)
        tab.setOnClickListener { listener?.onTabClicked(document.id) }

        val close = tab.findViewById<ImageButton>(R.id.document_tab_close)
        close.isVisible = isShown
        close.contentDescription = context.getString(R.string.close_document) + ", " + name
        close.setOnClickListener { listener?.onTabClosed(document.id) }
        if (!isShown) showOnHover(tab, close)

        return tab
    }

    /** A mouse over [tab] brings up its [close]. */
    private fun showOnHover(tab: View, close: View) {
        tab.setOnHoverListener { _, event ->
            // the pointer also leaves the tab for the cross on it
            val isInside =
                event.x >= 0 && event.x < tab.width && event.y >= 0 && event.y < tab.height
            close.isVisible = event.actionMasked != MotionEvent.ACTION_HOVER_EXIT || isInside
            false
        }
        close.setOnHoverListener { _, event ->
            // back on the tab, that shows it again
            if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) close.isVisible = false
            false
        }
    }

    private fun newButton(label: String, onClick: () -> Unit) =
        ImageButton(context).apply {
            layoutParams = LayoutParams(context.dp(BUTTON_DP), context.dp(40))
            val background = TypedValue()
            context.theme.resolveAttribute(
                androidx.appcompat.R.attr.selectableItemBackgroundBorderless,
                background,
                true,
            )
            setBackgroundResource(background.resourceId)
            contentDescription = label
            TooltipCompat.setTooltipText(this, label)
            setOnClickListener { onClick() }
        }

    private fun iconColor(): Int =
        MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant)

    private companion object {
        const val MIN_TAB_DP = 120
        const val MAX_TAB_DP = 240
        const val TAB_GAP_DP = 4
        const val BUTTON_DP = 48
    }
}
