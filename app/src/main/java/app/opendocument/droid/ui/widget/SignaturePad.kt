package app.opendocument.droid.ui.widget

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.withMatrix
import app.opendocument.droid.R
import org.json.JSONArray

/**
 * A sheet of paper to sign on, with a line and a cross, in the ink a signature is placed in.
 * Strokes are kept in dp, so the pad can change size, full screen and back, without the drawing
 * moving; a pad too small for it shrinks the drawing to fit. Only the proportions reach the page.
 */
class SignaturePad(context: Context, attributeSet: AttributeSet?) : View(context, attributeSet) {

    /** Hears each new configuration, such as the phone turned. */
    var onConfigurationChange: ((Configuration) -> Unit)? = null

    /** Hears whether there is anything drawn, after each change. */
    var onChange: ((empty: Boolean) -> Unit)? = null

    /** Shows the strokes fitted to the pad, and takes no drawing. */
    var preview = false
        set(value) {
            field = value
            invalidate()
        }

    /** The finger that draws: a palm on the pad does not. Null between two strokes. */
    private var pointer: Int? = null

    private val strokes = mutableListOf<MutableList<Float>>()
    private val density = resources.displayMetrics.density

    private val ink =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = INK
            style = Paint.Style.STROKE
            strokeWidth = INK_DP * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    private val guide =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = GUIDE
            style = Paint.Style.STROKE
            strokeWidth = density
        }
    private val path = Path()
    private val toView = Matrix()
    private val toStrokes = Matrix()
    private val point = FloatArray(2)

    init {
        contentDescription = context.getString(R.string.signature_draw)
    }

    val isEmpty: Boolean
        get() = strokes.isEmpty()

    fun clear() {
        strokes.clear()
        changed()
    }

    /** The strokes for `odr.annotation.setStamp`, y-down, in dp. */
    fun strokes(): JSONArray =
        JSONArray().apply {
            for (stroke in strokes) {
                put(JSONArray().apply { stroke.forEach { put(Math.round(it * 10) / 10.0) } })
            }
        }

    fun setStrokes(value: JSONArray?) {
        strokes.clear()
        if (value != null) {
            for (i in 0 until value.length()) {
                val stroke = value.optJSONArray(i) ?: continue
                strokes.add(MutableList(stroke.length()) { stroke.optDouble(it).toFloat() })
            }
        }
        changed()
    }

    private fun changed() {
        invalidate()
        onChange?.invoke(strokes.isEmpty())
    }

    private fun bounds(): RectF? {
        if (strokes.isEmpty()) return null
        val box = RectF(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (stroke in strokes) {
            for (i in 0 until stroke.size - 1 step 2) {
                box.union(stroke[i], stroke[i + 1])
            }
        }
        return box
    }

    /** dp to pixels; shrunk where the drawing no longer fits, or fitted in a [preview]. */
    private fun updateMatrix() {
        toView.reset()
        val box = bounds()
        if (preview && box != null) {
            val margin = 8 * density
            val w = maxOf(box.width(), 1f)
            val h = maxOf(box.height(), 1f)
            val scale = minOf((width - 2 * margin) / w, (height - 2 * margin) / h)
            toView.setTranslate(-box.centerX(), -box.centerY())
            toView.postScale(scale, scale)
            toView.postTranslate(width / 2f, height / 2f)
        } else {
            var scale = density
            if (box != null && box.right > 0 && box.bottom > 0) {
                scale = minOf(scale, width / box.right, height / box.bottom)
            }
            toView.setScale(scale, scale)
        }
        toView.invert(toStrokes)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        canvas.drawColor(PAPER)
        if (!preview) {
            // the line to sign on, and the cross at its start
            val y = height * LINE
            val margin = 24 * density
            canvas.drawLine(margin, y, width - margin, y, guide)
            val cross = 6 * density
            val x = margin + cross
            val top = y - 3 * cross
            canvas.drawLine(x - cross, top - cross, x + cross, top + cross, guide)
            canvas.drawLine(x - cross, top + cross, x + cross, top - cross, guide)
        }

        updateMatrix()
        // the same width on screen however the drawing is scaled; set outside withMatrix, where
        // `density` would be the canvas's
        ink.strokeWidth = INK_DP * density / toView.mapRadius(1f)
        canvas.withMatrix(toView) {
            for (stroke in strokes) {
                path.rewind()
                path.moveTo(stroke[0], stroke[1])
                if (stroke.size == 2) {
                    path.lineTo(stroke[0] + 0.1f, stroke[1])
                }
                for (i in 2 until stroke.size - 1 step 2) {
                    path.lineTo(stroke[i], stroke[i + 1])
                }
                canvas.drawPath(path, ink)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        onConfigurationChange?.invoke(newConfig)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (preview || !isEnabled) {
            return false
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                pointer = event.getPointerId(0)
                strokes.add(mutableListOf())
                add(event.x, event.y)
            }
            MotionEvent.ACTION_MOVE -> {
                val index = pointer?.let(event::findPointerIndex) ?: return true
                for (h in 0 until event.historySize) {
                    add(event.getHistoricalX(index, h), event.getHistoricalY(index, h))
                }
                add(event.getX(index), event.getY(index))
            }
            MotionEvent.ACTION_POINTER_UP,
            MotionEvent.ACTION_UP -> {
                val index = event.actionIndex
                if (event.getPointerId(index) != pointer) {
                    return true
                }
                pointer = null
                add(event.getX(index), event.getY(index))
                changed()
            }
            MotionEvent.ACTION_CANCEL -> {
                pointer = null
                changed()
            }
            else -> return true
        }
        invalidate()

        return true
    }

    private fun add(x: Float, y: Float) {
        val stroke = strokes.lastOrNull() ?: return
        point[0] = x.coerceIn(0f, width.toFloat())
        point[1] = y.coerceIn(0f, height.toFloat())
        toStrokes.mapPoints(point)
        stroke.add(point[0])
        stroke.add(point[1])
    }

    companion object {
        /** The ink of a signature on every platform, so a printout looks signed. */
        const val INK: Int = 0xff0d3773.toInt()

        /** Its width, in pdf points. */
        const val INK_WIDTH: Float = 1.5f

        /** How wide the ink is drawn on the pad. */
        private const val INK_DP = 2.5f

        private const val PAPER = Color.WHITE
        private const val GUIDE = 0xff9aa0a6.toInt()

        /** Where the line runs, from the top. */
        private const val LINE = 0.72f
    }
}
