package app.opendocument.droid.ui.widget

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.os.SystemClock
import android.util.TypedValue
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import kotlin.math.max
import kotlin.math.pow

/**
 * Zooms a WebView smoothly around a point, by sending it the touches of a pinch there.
 *
 * `zoomBy` zooms around the middle of the view, and a scroll that makes up for it arrives a frame
 * late, so the page would shake.
 */
class PinchAnimator(context: Context, private val send: (MotionEvent) -> Unit) {

    /** A pinch counts only with the fingers this far apart: Android's 27mm, and some to spare. */
    private val closest =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_MM,
            30f,
            context.resources.displayMetrics,
        )

    /** And only once they have moved this much, which zooms nothing yet. */
    private val slop = ViewConfiguration.get(context).scaledTouchSlop * 2 + 1f

    private var animator: ValueAnimator? = null

    /** Zooms by [factor], keeping ([x], [y]) where it is. */
    fun start(x: Float, y: Float, factor: Float) {
        cancel()

        val from = closest * max(1f, 1 / factor)
        val rest = if (factor > 1) from - slop else from + slop

        val downTime = SystemClock.uptimeMillis()
        fun touch(action: Int, span: Float, pointers: Int = 2) =
            send(downTime, action, x, y, span, pointers)

        animator =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = DURATION_MS
                addUpdateListener {
                    touch(MotionEvent.ACTION_MOVE, from * factor.pow(it.animatedValue as Float))
                }
                addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationStart(animation: Animator) {
                            touch(MotionEvent.ACTION_DOWN, rest, pointers = 1)
                            touch(SECOND_DOWN, rest)
                            touch(MotionEvent.ACTION_MOVE, from)
                        }

                        // not lifted: fingers that moved this fast would fling the page
                        override fun onAnimationEnd(animation: Animator) {
                            animator = null
                            touch(MotionEvent.ACTION_CANCEL, from)
                        }
                    }
                )
                start()
            }
    }

    fun cancel() {
        animator?.cancel()
    }

    private fun send(
        downTime: Long,
        action: Int,
        x: Float,
        y: Float,
        span: Float,
        pointers: Int,
    ) {
        val event =
            MotionEvent.obtain(
                downTime,
                SystemClock.uptimeMillis(),
                action,
                pointers,
                Array(pointers) {
                    MotionEvent.PointerProperties().apply {
                        id = it
                        toolType = MotionEvent.TOOL_TYPE_FINGER
                    }
                },
                Array(pointers) {
                    MotionEvent.PointerCoords().apply {
                        this.x = x
                        this.y = if (it == 0) y - span / 2 else y + span / 2
                        pressure = 1f
                        size = 1f
                    }
                },
                0,
                0,
                1f,
                1f,
                0,
                0,
                InputDevice.SOURCE_TOUCHSCREEN,
                0,
            )
        send(event)
        event.recycle()
    }

    private companion object {
        const val DURATION_MS = 250L

        const val SECOND_DOWN =
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
    }
}
