package app.opendocument.droid.ui.widget

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.annotation.StringRes
import androidx.appcompat.content.res.AppCompatResources
import androidx.appcompat.widget.PopupMenu
import androidx.appcompat.widget.TooltipCompat
import app.opendocument.droid.R
import app.opendocument.droid.ui.widget.EditingToolSpecs.FONTS
import app.opendocument.droid.ui.widget.EditingToolSpecs.FONT_SIZES
import app.opendocument.droid.ui.widget.EditingToolSpecs.NamedColor

/** What opens over the document from a tool of the [strip]. One at a time. */
internal class EditingPopups(private val strip: ViewGroup) {

    private val context: Context = strip.context
    private val colorPicker = EditingColorPicker(context)
    private var popup: PopupWindow? = null
    private var menu: PopupMenu? = null

    fun dismiss() {
        menu?.dismiss()
        menu = null
        colorPicker.dismiss()
        popup?.dismiss()
        popup = null
    }

    /** Every size at once, under the strip, so that none of them covers the document. */
    fun showSizes(current: String?, picked: (Int) -> Unit) {
        val grid =
            LayoutInflater.from(context).inflate(R.layout.view_editing_tool_sizes, strip, false)
                as GridLayout

        for (size in FONT_SIZES) {
            val chip =
                LayoutInflater.from(context).inflate(R.layout.item_editing_tool_size, grid, false)
                    as TextView
            val number = size.toString()
            chip.layoutParams =
                GridLayout.LayoutParams(chip.layoutParams).apply {
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                }
            chip.text = number
            // the unit is left off the screen, but not out of what is read out
            chip.contentDescription = context.getString(R.string.tool_font_size_points, number)
            chip.isSelected = number == current
            chip.setOnClickListener {
                popup?.dismiss()

                picked(size)
            }
            grid.addView(chip)
        }

        showPopup(grid, anchor = strip, fill = true)
    }

    /** [title] is the tool's name, not its description, which may carry ", Pro". */
    fun showFormattingPalette(
        @StringRes title: Int,
        @StringRes clearLabel: Int?,
        documentColors: ((List<Int>) -> Unit) -> Unit,
        picked: (Int) -> Unit,
    ) {
        colorPicker.show(
            title = context.getString(title),
            clearLabel = clearLabel,
            documentColors = documentColors,
            picked = picked,
        )
    }

    /** A pdf tool's colours, as a row under it. */
    fun showPalette(anchor: View, colors: List<NamedColor>, picked: (Int) -> Unit) {
        val content =
            LayoutInflater.from(context).inflate(R.layout.view_editing_tool_popup, strip, false)
        val row: LinearLayout = content.findViewById(R.id.editing_tool_popup_row)
        val size = (44 * context.resources.displayMetrics.density).toInt()
        val margin = (2 * context.resources.displayMetrics.density).toInt()

        for (named in colors) {
            val swatch = View(context)
            swatch.layoutParams =
                LinearLayout.LayoutParams(size, size).apply { setMargins(margin, 0, margin, 0) }
            swatch.background =
                AppCompatResources.getDrawable(context, R.drawable.bg_color_swatch)!!.mutate()
                    .also {
                        (it as GradientDrawable).setColor(named.color)
                    }
            swatch.contentDescription = context.getString(named.name)
            TooltipCompat.setTooltipText(swatch, context.getString(named.name))
            swatch.isClickable = true
            swatch.isFocusable = true
            swatch.setOnClickListener {
                popup?.dismiss()

                picked(named.color)
            }

            row.addView(swatch)
        }

        showPopup(content, anchor, fill = false)
    }

    /** The families most phones and computers have, and the [current] one. */
    fun showFonts(anchor: View, current: String?, picked: (String) -> Unit) {
        val fonts = (listOfNotNull(current) + FONTS).distinct().sorted()
        val menu = PopupMenu(context, anchor)
        for ((index, font) in fonts.withIndex()) {
            menu.menu.add(0, index, index, font).apply {
                isCheckable = true
                isChecked = font == current
            }
        }
        menu.setOnMenuItemClickListener { item ->
            picked(fonts[item.itemId])

            true
        }
        show(menu)
    }

    fun show(menu: PopupMenu) {
        this.menu = menu
        menu.setOnDismissListener { if (this.menu === menu) this.menu = null }
        menu.show()
    }

    /** [fill] takes the width of the strip and hangs under it, rather than under [anchor]. */
    private fun showPopup(content: View, anchor: View, fill: Boolean) {
        val popup =
            PopupWindow(
                content,
                if (fill) LinearLayout.LayoutParams.MATCH_PARENT
                else LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                true,
            )
        popup.elevation = 8 * context.resources.displayMetrics.density
        popup.setBackgroundDrawable(
            GradientDrawable().apply {
                setColor(themeColor(com.google.android.material.R.attr.colorSurfaceContainer))
                cornerRadius = 12 * context.resources.displayMetrics.density
            }
        )

        this.popup = popup
        popup.showAsDropDown(anchor)
    }

    @ColorInt
    private fun themeColor(attribute: Int): Int {
        val value = android.util.TypedValue()
        context.theme.resolveAttribute(attribute, value, true)

        return value.data
    }
}
