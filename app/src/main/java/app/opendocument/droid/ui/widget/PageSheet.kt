package app.opendocument.droid.ui.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/**
 * A page in the overview: its picture, turned as the page is, or a blank sheet until it is there.
 */
class PageSheet(context: Context, attributeSet: AttributeSet?) : View(context, attributeSet) {

    private var picture: Bitmap? = null
    private var ratio = 1f
    private var turn = 0

    private val matrix = Matrix()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    fun show(picture: Bitmap?, ratio: Float, turn: Int) {
        this.picture = picture
        this.turn = turn
        if (this.ratio != ratio) {
            this.ratio = ratio
            requestLayout()
        }
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val highest = (width * MAX_HEIGHT).toInt()

        setMeasuredDimension(width, (width / ratio).toInt().coerceIn(1, highest))
    }

    override fun onDraw(canvas: Canvas) {
        // a page can be narrower than its tile where it is very high
        val pageWidth = minOf(width.toFloat(), height * ratio)
        val left = (width - pageWidth) / 2

        paint.color = Color.WHITE
        canvas.drawRect(left, 0f, left + pageWidth, height.toFloat(), paint)

        val picture = picture ?: return
        val lies = turn % 180 != 0
        val across = if (lies) picture.height else picture.width
        matrix.reset()
        matrix.postTranslate(-picture.width / 2f, -picture.height / 2f)
        matrix.postRotate(turn.toFloat())
        val scale = pageWidth / across
        matrix.postScale(scale, scale)
        matrix.postTranslate(width / 2f, height / 2f)
        canvas.save()
        canvas.clipRect(left, 0f, left + pageWidth, height.toFloat())
        canvas.drawBitmap(picture, matrix, paint)
        canvas.restore()
    }

    private companion object {
        const val MAX_HEIGHT = 2f
    }
}
