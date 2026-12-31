package app.opendocument.droid.ui.widget

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import app.opendocument.droid.R
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.divider.MaterialDivider
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.materialswitch.MaterialSwitch

/**
 * Document actions at the bottom-right: Edit and Search on their own buttons, and More, which opens
 * the reader menu as one sheet.
 */
class DocumentActions(context: Context, attributeSet: AttributeSet?) :
    FrameLayout(context, attributeSet) {

    /**
     * An [action] on offer. [checked] makes its row a switch. A [dimmed] button looks unavailable
     * but still answers a tap, to say why.
     */
    class Item(
        val action: DocumentAction,
        @param:StringRes val label: Int = action.label,
        val checked: Boolean? = null,
        /** Said instead of [label], where the words need a number. */
        val text: String? = null,
        val dimmed: Boolean = false,
    ) {
        fun label(context: Context): String = text ?: context.getString(label)
    }

    /**
     * The reader menu, in its groups: what to do with the file along the top, then reading, then
     * the look of the page as switches and the [textScale] stepper, then the edition's own row.
     * Without a [textScale] the page has no text size to set.
     */
    class Menu(
        val file: List<Item>,
        val reading: List<Item>,
        val look: List<Item>,
        val support: Item?,
        val textScale: Float? = null,
    )

    interface Listener {
        fun onDocumentAction(action: DocumentAction)

        fun onListOpenDocuments()

        fun onPreviousDocument()
    }

    var listener: Listener? = null

    /** Hears the text size stepped to; the menu stays open, so the page shows each step. */
    var textScaleListener: ((Float) -> Unit)? = null

    private val buttons: LinearLayout
    private val standingButtons: LinearLayout
    private val moreButton: FloatingActionButton

    private val openButton: FloatingActionButton

    private var menu: Menu? = null
    private var sheet: BottomSheetDialog? = null

    init {
        LayoutInflater.from(context).inflate(R.layout.view_document_actions, this, true)

        // the buttons cast a shadow past their own bounds, and sit in the very corner of this view
        // - see the note in the layout
        clipChildren = false
        clipToPadding = false

        buttons = findViewById(R.id.document_actions_buttons)
        standingButtons = findViewById(R.id.document_actions_standing)
        moreButton = findViewById(R.id.document_actions_more)

        moreButton.setOnClickListener { showMenu() }

        openButton = findViewById(R.id.document_actions_open)
        openButton.setOnClickListener {
            listener?.onListOpenDocuments()
        }
        openButton.setOnLongClickListener {
            listener?.onPreviousDocument()
            true
        }

        setActions(emptyList(), null)
    }

    /** The number of open documents: a tap lists them, a long press goes back to the last one. */
    fun setOpenDocuments(count: Int) {
        openButton.visibility = if (count > 1) View.VISIBLE else View.GONE
        openButton.setImageDrawable(NumberDrawable(context, count))
        openButton.contentDescription = context.getString(R.string.open_documents) + ", " + count
    }

    /** [standing] is ordered top-to-bottom. Without a [menu] there is no More. */
    fun setActions(standing: List<Item>, menu: Menu?) {
        dismissMenu()

        standingButtons.removeAllViews()
        for (item in standing) {
            standingButtons.addView(newStandingButton(item))
        }

        this.menu = menu
        moreButton.visibility = if (menu == null) View.GONE else View.VISIBLE
    }

    /** What the menu shows the next time it opens, where the page has a text size. */
    fun setTextScale(scale: Float) {
        menu = menu?.let {
            Menu(
                it.file,
                it.reading,
                it.look,
                it.support,
                scale.takeIf { _ -> it.textScale != null },
            )
        }
    }

    fun dismissMenu() {
        sheet?.dismiss()
        sheet = null
    }

    private fun newStandingButton(item: Item): View {
        val button =
            LayoutInflater.from(context)
                .inflate(R.layout.item_document_action_standing, standingButtons, false)
                as FloatingActionButton

        button.setImageResource(item.action.icon)
        button.contentDescription = item.label(context)

        // no label plate beside it, so the name is what a long press turns up
        TooltipCompat.setTooltipText(button, button.contentDescription)

        if (item.dimmed) {
            button.alpha = DIMMED_ALPHA
            ViewCompat.setStateDescription(button, context.getString(R.string.action_unavailable))
        }

        button.setOnClickListener { listener?.onDocumentAction(item.action) }

        return button
    }

    private fun showMenu() {
        val menu = menu ?: return
        if (sheet != null) {
            return
        }
        val dialog = BottomSheetDialog(context)
        val inflater = LayoutInflater.from(dialog.context)
        val content = LinearLayout(dialog.context).apply { orientation = LinearLayout.VERTICAL }
        val pick = { item: Item ->
            dialog.dismiss()
            listener?.onDocumentAction(item.action)
            Unit
        }

        val file = LinearLayout(dialog.context).apply { setPadding(0, dp(16), 0, dp(8)) }
        for (item in menu.file) {
            val button = inflater.inflate(R.layout.item_reader_menu_quick, file, false)
            button
                .findViewById<ImageView>(R.id.reader_menu_quick_icon)
                .setImageResource(item.action.icon)
            button.findViewById<TextView>(R.id.reader_menu_quick_label).text = item.label(context)
            button.setOnClickListener { pick(item) }
            file.addView(button)
        }
        content.addView(file)

        // a line before each group there is
        val groups = listOf(menu.reading, menu.look, listOfNotNull(menu.support))
        for (group in groups.filter { it.isNotEmpty() }) {
            content.addView(MaterialDivider(dialog.context))
            for (item in group) {
                content.addView(newRow(inflater, content, item, pick))
            }
            // with the look of the page, which night mode always opens
            if (group === menu.look && menu.textScale != null) {
                content.addView(newTextSizeRow(inflater, content, menu.textScale))
            }
        }

        content.setPadding(0, 0, 0, dp(16))
        dialog.setContentView(content)
        dialog.setOnDismissListener { if (sheet === dialog) sheet = null }
        sheet = dialog
        dialog.show()
    }

    private fun newRow(
        inflater: LayoutInflater,
        parent: ViewGroup,
        item: Item,
        pick: (Item) -> Unit,
    ): View {
        val row = inflater.inflate(R.layout.item_reader_menu_row, parent, false)
        row.findViewById<ImageView>(R.id.reader_menu_row_icon).setImageResource(item.action.icon)
        row.findViewById<TextView>(R.id.reader_menu_row_label).text = item.label(context)

        val checked = item.checked
        if (checked != null) {
            row.findViewById<MaterialSwitch>(R.id.reader_menu_row_switch).apply {
                visibility = View.VISIBLE
                isChecked = checked
            }
            // the row is what a screen reader focuses, so it says on or off
            ViewCompat.setAccessibilityDelegate(
                row,
                object : AccessibilityDelegateCompat() {
                    override fun onInitializeAccessibilityNodeInfo(
                        host: View,
                        info: AccessibilityNodeInfoCompat,
                    ) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = Switch::class.java.name
                        info.isCheckable = true
                        info.setChecked(
                            if (checked) AccessibilityNodeInfoCompat.CHECKED_STATE_TRUE
                            else AccessibilityNodeInfoCompat.CHECKED_STATE_FALSE
                        )
                    }
                },
            )
        }

        row.setOnClickListener { pick(item) }

        return row
    }

    private fun newTextSizeRow(inflater: LayoutInflater, parent: ViewGroup, scale: Float): View {
        val row = inflater.inflate(R.layout.item_reader_menu_text_size, parent, false)
        TextSizeStepper.bind(row.findViewById(R.id.reader_menu_text_size_stepper), scale) {
            textScaleListener?.invoke(it)
        }

        return row
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private companion object {
        // material's disabled-content opacity
        const val DIMMED_ALPHA = 0.38f
    }
}
