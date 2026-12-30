package app.opendocument.droid.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.view.View
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * The document over the whole screen: read without the status bar, or presented without any bar.
 * [root] is what the insets pad. [onChanged] hears each change.
 */
class ScreenMode(
    private val activity: Activity,
    private val root: View,
    private val onChanged: () -> Unit,
) {

    var isFullscreen = false
        private set

    /** A presentation is shown one slide at a time, in landscape. */
    var isPresenting = false
        private set

    val isReading: Boolean
        get() = !isFullscreen && !isPresenting

    fun enterFullscreen() {
        hide(WindowInsetsCompat.Type.statusBars())

        isFullscreen = true
        onChanged()
    }

    /** Answers whether it was on. */
    fun leaveFullscreen(): Boolean {
        if (!isFullscreen) {
            return false
        }

        show(WindowInsetsCompat.Type.statusBars())

        isFullscreen = false
        onChanged()

        return true
    }

    fun present() {
        isPresenting = true
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        hide(WindowInsetsCompat.Type.systemBars())
        // beside a camera cutout, where the page does not reach
        root.setBackgroundColor(Color.BLACK)

        onChanged()
    }

    /** Answers whether it was on. */
    fun leavePresenting(): Boolean {
        if (!isPresenting) {
            return false
        }

        isPresenting = false
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        show(WindowInsetsCompat.Type.systemBars())
        root.setBackgroundColor(Color.TRANSPARENT)

        onChanged()

        return true
    }

    private val insetsController
        get() = WindowCompat.getInsetsController(activity.window, activity.window.decorView)

    /** A swipe from an edge brings them back for a moment. */
    private fun hide(bars: Int) {
        insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insetsController.hide(bars)
    }

    private fun show(bars: Int) = insetsController.show(bars)
}
