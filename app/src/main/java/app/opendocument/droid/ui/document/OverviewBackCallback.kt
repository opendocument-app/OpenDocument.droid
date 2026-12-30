package app.opendocument.droid.ui.document

import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.Menu
import android.view.Window

/**
 * Lets Back close a full-screen overview before the edit mode under it: an action mode ends in the
 * window's [callback], before the activity hears of the key.
 */
class OverviewBackCallback(
    private val callback: Window.Callback,
    private val halves: DocumentHalves,
    private val isInActionMode: () -> Boolean,
) : Window.Callback by callback {

    private var closesOverview = false

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val isBack = event.keyCode == KeyEvent.KEYCODE_BACK
        if (isBack && isInActionMode()) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                closesOverview = halves.focused?.fillsWithOverview == true
            }
            if (closesOverview) {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                    halves.focused?.closeFullOverview()
                }
                return true
            }
        }

        return callback.dispatchKeyEvent(event)
    }

    // defaults of the interface, which the delegation leaves out
    override fun onProvideKeyboardShortcuts(
        data: List<KeyboardShortcutGroup>?,
        menu: Menu?,
        deviceId: Int,
    ) = callback.onProvideKeyboardShortcuts(data, menu, deviceId)

    override fun onPointerCaptureChanged(hasCapture: Boolean) =
        callback.onPointerCaptureChanged(hasCapture)
}
