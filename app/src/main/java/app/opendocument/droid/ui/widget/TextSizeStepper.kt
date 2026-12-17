package app.opendocument.droid.ui.widget

import android.view.View
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import app.opendocument.droid.R
import app.opendocument.droid.background.TextSizeSetting

/**
 * Wires a `view_text_size_stepper` to [scale]: minus and plus step through [TextSizeSetting.STEPS],
 * and a tap on the size goes back to 100%. [changed] hears each new size.
 */
object TextSizeStepper {

    fun bind(stepper: View, scale: Float, changed: (Float) -> Unit) {
        val smaller = stepper.findViewById<View>(R.id.text_size_smaller)
        val value = stepper.findViewById<TextView>(R.id.text_size_value)
        val larger = stepper.findViewById<View>(R.id.text_size_larger)
        val context = stepper.context
        var current = TextSizeSetting.nearest(scale)

        fun show() {
            value.text =
                context.getString(R.string.text_size_percent, TextSizeSetting.percent(current))
            smaller.isEnabled = current > TextSizeSetting.STEPS.first()
            larger.isEnabled = current < TextSizeSetting.STEPS.last()
            smaller.alpha = if (smaller.isEnabled) 1f else DISABLED_ALPHA
            larger.alpha = if (larger.isEnabled) 1f else DISABLED_ALPHA
        }

        fun set(next: Float) {
            if (next == current) return
            current = next
            show()
            changed(next)
        }

        smaller.setOnClickListener { set(TextSizeSetting.step(current, -1)) }
        larger.setOnClickListener { set(TextSizeSetting.step(current, 1)) }
        value.setOnClickListener { set(1f) }

        // the number's spoken action is the reset
        ViewCompat.replaceAccessibilityAction(
            value,
            AccessibilityActionCompat.ACTION_CLICK,
            context.getString(R.string.text_size_reset),
            null,
        )

        show()
    }

    private const val DISABLED_ALPHA = 0.38f
}
