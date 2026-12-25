package app.opendocument.droid.ui.widget

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable

/** A number in a rounded square, drawn as an icon and tinted like one. */
class NumberDrawable(context: Context, private val number: Int) : Drawable() {

    private val density = context.resources.displayMetrics.density
    private val size = (24 * density).toInt()

    private val frame =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2 * density
        }
    private val digits =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = (if (number > 9) 10 else 12) * density
            typeface = Typeface.DEFAULT_BOLD
        }

    override fun getIntrinsicWidth(): Int = size

    override fun getIntrinsicHeight(): Int = size

    override fun draw(canvas: Canvas) {
        val inset = size / 8f
        val square = RectF(bounds).apply { inset(inset, inset) }
        val round = 3 * density
        canvas.drawRoundRect(square, round, round, frame)

        val text = if (number > 99) "99" else number.toString()
        val middle = square.centerY() - (digits.ascent() + digits.descent()) / 2
        canvas.drawText(text, square.centerX(), middle, digits)
    }

    override fun setAlpha(alpha: Int) {
        frame.alpha = alpha
        digits.alpha = alpha
        invalidateSelf()
    }

    override fun setTintList(tint: ColorStateList?) {
        val color = tint?.defaultColor ?: return
        frame.color = color
        digits.color = color
        invalidateSelf()
    }

    override fun setColorFilter(filter: ColorFilter?) {
        frame.colorFilter = filter
        digits.colorFilter = filter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java") override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
