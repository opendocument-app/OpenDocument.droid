package app.opendocument.droid.ui.widget

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.annotation.LayoutRes
import androidx.annotation.StringRes
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.children
import app.opendocument.droid.R
import app.opendocument.droid.ui.widget.EditingToolSpecs.FREE_TOOLS

/**
 * The [row] the tools stand in, and how each of them looks. Pro's carry a dot while [isMarked], and
 * are dimmed while [isLocked].
 */
internal class EditingToolRow(private val row: LinearLayout) {

    private val context: Context = row.context

    /** The tools that share out the width the strip has, see [fit]. */
    private val fitted = mutableListOf<View>()

    /** Pro's tools only offer pro, rather than doing their work. */
    var isLocked = false
        private set

    /** Pro's tools carry the dot and the badge leads: locked, or in the trial. */
    var isMarked = false
        private set

    fun setPro(isLocked: Boolean, isTrial: Boolean) {
        this.isLocked = isLocked
        isMarked = isLocked || isTrial
    }

    fun isLocked(tool: String?): Boolean = isLocked && tool != null && tool !in FREE_TOOLS

    fun clear() {
        row.removeAllViews()
        fitted.clear()
    }

    /** The width the tools would like. */
    fun measureWidth(): Int {
        row.measure(UNSPECIFIED, UNSPECIFIED)

        return row.measuredWidth
    }

    /** A tool at the end of the row. [name] is null for one that is no one edition's. */
    fun add(@DrawableRes icon: Int, @StringRes label: Int, name: String?): View {
        val tool = LayoutInflater.from(context).inflate(R.layout.item_editing_tool, row, false)

        tool.findViewById<ImageView>(R.id.editing_tool_icon).setImageResource(icon)
        tool.contentDescription = context.getString(label)
        markIfPro(tool, name)

        // no label beside it, so the name is what a long press turns up - on the tools whose long
        // press does nothing else, see onLongPress
        TooltipCompat.setTooltipText(tool, context.getString(label))

        fitted.add(tool)
        row.addView(tool)

        return tool
    }

    /** Another view than a tool, to be handed to [addView]. */
    fun inflate(@LayoutRes layout: Int): View =
        LayoutInflater.from(context).inflate(layout, row, false)

    fun addView(view: View) = row.addView(view)

    fun addDivider() = addView(inflate(R.layout.item_editing_tool_divider))

    /**
     * The dot of a pro tool in the free app, and the dimming once it only offers pro. [spoken] are
     * the views a screen reader reaches: the tool, or the stepper's parts one by one.
     */
    fun markIfPro(tool: View, name: String?, spoken: List<View> = listOf(tool)) {
        if (isMarked && name != null && name !in FREE_TOOLS) {
            tool.findViewById<View>(R.id.editing_tool_pro_dot).visibility = View.VISIBLE
            // the dot is spoken with the name, "Bold, Pro" as on ios
            for (part in spoken) {
                part.contentDescription =
                    context.getString(R.string.tool_pro_label, part.contentDescription)
            }
        }

        // a tool that only offers pro is dimmed, so the free one is the one that stands out
        if (isLocked(name)) {
            tool.alpha = PRO_ALPHA
        }
    }

    /** Shows [text] under the tool's icon, or nothing where it is null. */
    fun setCaption(tool: View, text: String?) {
        val caption = tool.findViewById<TextView>(R.id.editing_tool_caption)

        caption.text = text.orEmpty()
        caption.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    /** Shows under [tool]'s icon what it applies, so that the bar is what a tap uses. */
    fun paintBar(tool: View, @ColorInt color: Int) {
        val bar = tool.findViewById<View>(R.id.editing_tool_bar)
        bar.visibility = View.VISIBLE

        (bar.background.mutate() as GradientDrawable).setColor(color)
    }

    /** Names [tool] in letters rather than by an icon. */
    fun showGlyph(tool: View, glyph: String) {
        tool.findViewById<View>(R.id.editing_tool_icon).visibility = View.GONE
        tool.findViewById<TextView>(R.id.editing_tool_glyph).apply {
            text = glyph
            visibility = View.VISIBLE
        }
    }

    /** Opens [description] on a long press, and tells the screen reader so. */
    fun onLongPress(tool: View, description: String, open: () -> Unit) {
        tool.setOnLongClickListener {
            open()

            true
        }

        ViewCompat.setAccessibilityDelegate(
            tool,
            object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View,
                    info: AccessibilityNodeInfoCompat,
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)

                    info.addAction(
                        AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                            AccessibilityNodeInfoCompat.ACTION_LONG_CLICK,
                            description,
                        )
                    )
                }
            },
        )
    }

    /**
     * Shares the width the badge leaves out between the tools: no wider than a tool is drawn, and
     * no narrower than [MIN_TOOL_DP]. Below that the strip scrolls.
     */
    fun fit(width: Int) {
        val available = width - row.paddingStart - row.paddingEnd
        if (available <= 0 || fitted.isEmpty()) {
            return
        }

        var others = 0
        for (child in row.children) {
            if (child !in fitted) {
                child.measure(UNSPECIFIED, UNSPECIFIED)
                val margins = child.layoutParams as ViewGroup.MarginLayoutParams
                others += child.measuredWidth + margins.marginStart + margins.marginEnd
            }
        }

        val density = context.resources.displayMetrics.density
        val each =
            ((available - others) / fitted.size).coerceIn(
                (MIN_TOOL_DP * density).toInt(),
                (TOOL_DP * density).toInt(),
            )
        for (tool in fitted) {
            tool.layoutParams.width = each
        }
        row.requestLayout()
    }

    /** The button that was pressed is gone, so the screen reader starts on the new row. */
    @SuppressLint("AccessibilityFocus")
    fun focusFirst() {
        row.getChildAt(0)
            ?.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
    }

    companion object {
        /** How wide a tool is drawn, and how narrow it may get before the strip scrolls. */
        private const val TOOL_DP = 48
        private const val MIN_TOOL_DP = 40

        /** What a tool that only offers pro is drawn at, against the free one beside it. */
        const val PRO_ALPHA = 0.45f

        /** Material's opacity for a disabled icon, 38%. */
        const val DISABLED_ALPHA = 0.38f

        private val UNSPECIFIED = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
    }
}
