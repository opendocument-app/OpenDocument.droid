package app.opendocument.droid.ui.widget

import android.animation.ValueAnimator
import android.graphics.PointF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The gestures the app adds to those of the WebView: a double tap that zooms, and taps and swipes
 * that turn the page. [passOn] hands an event to the WebView.
 */
class PageGestures(
    private val page: PageView,
    private val passOn: (MotionEvent) -> Boolean,
) {

    /** Where the second tap of a double-tap went down, until the finger moves on or lifts. */
    private var secondTap: PointF? = null

    /** Plays a double-tap's zoom. */
    private val pinch = PinchAnimator(page.context) { event -> passOn(event) }

    /** The scroll that follows a zoom, while it waits for the page to be resized. */
    private var zoomScroll: Runnable? = null

    private val touchSlop = ViewConfiguration.get(page.context).scaledTouchSlop

    private val doubleTapDetector =
        GestureDetector(
            page.context,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    secondTap = PointF(e.x, e.y)
                    return true
                }

                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    turnPageAt(e.x)
                    return true
                }

                override fun onFling(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    velocityX: Float,
                    velocityY: Float,
                ): Boolean {
                    turnPageByFling(velocityX, velocityY)
                    return true
                }
            },
        )

    fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            secondTap = null
            cancelZoom()
        }

        doubleTapDetector.onTouchEvent(event)

        val tap = secondTap
        if (tap == null || page.editor.isEditing) {
            return passOn(event)
        }

        if (
            hypot(event.x - tap.x, event.y - tap.y) > touchSlop ||
                event.pointerCount > 1 ||
                event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout()
        ) {
            // a scroll, a pinch or a hold to select text after all
            secondTap = null
        } else if (event.actionMasked == MotionEvent.ACTION_UP) {
            secondTap = null
            // Chromium zooms on a double-tap too, where it finds the page too wide. Cancelled, it
            // never sees the second tap.
            event.action = MotionEvent.ACTION_CANCEL
            passOn(event)
            toggleZoom(tap.x, tap.y)
            return true
        }

        return passOn(event)
    }

    /**
     * Zooms in on ([x], [y]), keeping it under the finger, or out to the fitted page when zoomed
     * in. Not while editing, where a double-tap belongs to the text or the pen.
     */
    // onScaleChanged, the suggested replacement, does not tell the limits of the zoom
    @Suppress("DEPRECATION")
    private fun toggleZoom(x: Float, y: Float) {
        if (page.canZoomOut()) {
            // the page is as wide as the screen once it fits
            zoomAround(x, y, page.width.toFloat() / page.scrollableWidth)
        } else if (page.canZoomIn()) {
            zoomAround(x, y, DOUBLE_TAP_ZOOM)
        }
    }

    /**
     * A pinch at once rather than over time drifts on WebView 91, so with the system's animations
     * off the page is zoomed around its middle and then scrolled.
     */
    private fun zoomAround(x: Float, y: Float, factor: Float) {
        if (ValueAnimator.areAnimatorsEnabled()) {
            pinch.start(x, y, factor)

            return
        }

        val range = page.scrollableWidth
        val pageX = page.scrollX + x
        val pageY = page.scrollY + y
        // zoomBy throws outside of these
        page.zoomBy(factor.coerceIn(0.01f, 100f))

        afterZoom(range, ZOOM_FRAMES) {
            // the page may have stopped short of the factor
            val zoomed = page.scrollableWidth.toFloat() / range
            val right = max(0, page.scrollableWidth - page.width)
            val bottom = max(0, page.scrollableHeight - page.height)
            page.scrollTo(
                (pageX * zoomed - x).roundToInt().coerceIn(0, right),
                (pageY * zoomed - y).roundToInt().coerceIn(0, bottom),
            )
        }
    }

    /** Calls [scroll] once the page is no longer [range] wide: until then it scrolls no further. */
    private fun afterZoom(range: Int, frames: Int, scroll: () -> Unit) {
        val next = Runnable {
            zoomScroll = null
            if (page.scrollableWidth != range) {
                scroll()
            } else if (frames > 0) {
                afterZoom(range, frames - 1, scroll)
            }
        }
        zoomScroll = next
        page.postOnAnimation(next)
    }

    /** A touch or a new page moves on from where the zoom is. */
    fun cancelZoom() {
        pinch.cancel()
        zoomScroll?.let { page.removeCallbacks(it) }
        zoomScroll = null
    }

    /** A zoomed-in page pans instead. */
    @Suppress("DEPRECATION")
    private val canTurnPages: Boolean
        get() = page.turnsPages && !page.canZoomOut()

    private fun turnPageAt(x: Float) {
        // an edited page takes its own taps
        if (!canTurnPages || page.editor.isEditing) {
            return
        }

        when {
            x < page.width / 3f -> page.turnPage(-1)
            x > page.width * 2 / 3f -> page.turnPage(1)
        }
    }

    private fun turnPageByFling(velocityX: Float, velocityY: Float) {
        if (!canTurnPages || abs(velocityX) < abs(velocityY) * 2) {
            return
        }

        // a swipe to the left brings the next page in from the right
        val by = if (velocityX < 0) 1 else -1
        if (page.editor.isEditing) page.turnPageUnlessMarking(by) else page.turnPage(by)
    }

    private companion object {
        const val DOUBLE_TAP_ZOOM = 2.5f

        /** How long a zoom may take to resize the page. */
        const val ZOOM_FRAMES = 30
    }
}
