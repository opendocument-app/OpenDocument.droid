package app.opendocument.droid.ui.widget

import android.view.MotionEvent
import android.view.MotionEvent.PointerCoords
import android.view.MotionEvent.PointerProperties
import androidx.test.annotation.UiThreadTest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith

@SmallTest
@RunWith(AndroidJUnit4::class)
class SignaturePadTest {

    private val pad =
        SignaturePad(InstrumentationRegistry.getInstrumentation().targetContext, null).apply {
            layout(0, 0, 1000, 1000)
        }

    /** The finger lifts first, and the palm goes on moving. */
    @Test
    @UiThreadTest
    fun aPalmOnThePadDrawsNothing() {
        touch(MotionEvent.ACTION_DOWN, FINGER to 10f)
        touch(pointerAction(MotionEvent.ACTION_POINTER_DOWN, 1), FINGER to 10f, PALM to 900f)
        touch(MotionEvent.ACTION_MOVE, FINGER to 20f, PALM to 900f)
        touch(pointerAction(MotionEvent.ACTION_POINTER_UP, 0), FINGER to 30f, PALM to 900f)
        touch(MotionEvent.ACTION_MOVE, PALM to 910f)
        touch(MotionEvent.ACTION_UP, PALM to 910f)

        // in pixels, as the pad was never drawn
        Assert.assertEquals("[[10,10,20,20,30,30]]", pad.strokes().toString())
    }

    private fun pointerAction(action: Int, index: Int) =
        action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)

    /** [pointers] are ids, each with the place it is at, down and across. */
    private fun touch(action: Int, vararg pointers: Pair<Int, Float>) {
        val properties = pointers.map { (pointer, _) -> PointerProperties().apply { id = pointer } }
        val places = pointers.map { (_, place) ->
            PointerCoords().apply {
                x = place
                y = place
            }
        }
        val event =
            MotionEvent.obtain(
                0,
                0,
                action,
                pointers.size,
                properties.toTypedArray(),
                places.toTypedArray(),
                0,
                0,
                1f,
                1f,
                0,
                0,
                0,
                0,
            )
        pad.onTouchEvent(event)
        event.recycle()
    }

    private companion object {
        const val FINGER = 0
        const val PALM = 1
    }
}
