package app.opendocument.droid.test

import android.view.View
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import org.hamcrest.Matcher

/**
 * Runs a button's tap without a touch. A slow emulator stretches a touch into a long press, which
 * raises a tooltip, opens a colour tool's palette, or arms nothing.
 */
internal fun tapWithoutTouch(): ViewAction =
    object : ViewAction {
        override fun getConstraints(): Matcher<View> = isEnabled()

        override fun getDescription() = "run the tap of the tool"

        override fun perform(uiController: UiController, view: View) {
            // a text in a tile leaves the tap to the tile
            val target =
                generateSequence(view) { it.parent as? View }
                    .firstOrNull { it.hasOnClickListeners() }
            (target ?: view).performClick()
            uiController.loopMainThreadUntilIdle()
        }
    }
