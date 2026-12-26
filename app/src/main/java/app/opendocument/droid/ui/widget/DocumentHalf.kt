package app.opendocument.droid.ui.widget

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.FrameLayout

/**
 * Holds one document. Side by side, a touch anywhere in it makes it the one the toolbar acts on.
 */
class DocumentHalf(context: Context, attributeSet: AttributeSet?) :
    FrameLayout(context, attributeSet) {

    var onTouched: (() -> Unit)? = null

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            onTouched?.invoke()
        }

        return super.onInterceptTouchEvent(event)
    }
}
