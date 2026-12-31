// ActivityTestRule instead of ActivityScenario, for the reason MainActivityTests gives.
@file:Suppress("DEPRECATION")

package app.opendocument.droid.test

import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.MainActivity
import app.opendocument.droid.ui.widget.PageView
import java.io.File
import org.junit.Assert
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A double-tap zooms in around the finger and, once zoomed in, back out to the fitted page. */
@LargeTest
@RunWith(AndroidJUnit4::class)
class DoubleTapZoomTests {

    @get:Rule
    val mainActivityActivityTestRule = ActivityTestRule(MainActivity::class.java, false, false)

    private lateinit var pageView: PageView
    private var fitted = 0f

    @Before
    fun openDocument() {
        pageView = openPageView("test.odt")
        fitted = settledScale()
    }

    @Test
    fun zoomsInAroundTheFingerAndBackOut() {
        // off the middle, but not within 100dp of an edge, where chromium zooms around the edge
        val x = pageView.width * 0.4f
        val y = pageView.height * 0.6f
        val pageX = (pageView.scrollX + x) / fitted
        val pageY = (pageView.scrollY + y) / fitted

        doubleTap(x, y)
        val zoomed = settledScale()

        Assert.assertEquals("did not zoom in by 2.5", 2.5f, zoomed / fitted, 0.05f)
        // a pinch drifts a little on old webviews, by 5% of the width on 91
        val drift = pageView.width * 0.1f
        Assert.assertEquals("moved sideways", x, pageX * zoomed - pageView.scrollX, drift)
        Assert.assertEquals("moved up or down", y, pageY * zoomed - pageView.scrollY, drift)

        doubleTap(x, y)

        Assert.assertEquals("did not zoom back out", fitted, settledScale(), fitted * 0.01f)
    }

    /** A finger put down while the page still zooms must not leave the next double-tap dead. */
    @Test
    fun zoomsAgainAfterATouchCutItShort() {
        val x = pageView.width / 2f
        val y = pageView.height / 2f

        doubleTap(x, y)
        SystemClock.sleep(60)
        touch(MotionEvent.ACTION_DOWN, x, y)
        touch(MotionEvent.ACTION_CANCEL, x, y)
        // anywhere from fitted to all the way in: how far it got is the device's speed
        val stopped = settledScale()

        // past the time in which another tap would belong to the last one
        SystemClock.sleep(400)
        doubleTap(x, y)

        Assert.assertNotEquals("stuck", stopped, settledScale(), fitted * 0.01f)
    }

    /** A tap followed by a scroll, or by a hold to select text, is no double-tap. */
    @Test
    fun staysWhenTheSecondTouchIsNoTap() {
        val x = pageView.width / 2f
        val y = pageView.height * 0.7f

        tapThenPutDown(x, y)
        repeat(20) {
            SystemClock.sleep(10)
            touch(MotionEvent.ACTION_MOVE, x, y - 20f * it)
        }
        touch(MotionEvent.ACTION_UP, x, y - 380f)
        Assert.assertEquals("zoomed after a swipe", fitted, settledScale(), fitted * 0.01f)

        tapThenPutDown(x, y)
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout() + 300L)
        touch(MotionEvent.ACTION_UP, x, y)
        // WebView 58 zooms by 1.2 of its own here
        Assert.assertTrue("zoomed after a hold", settledScale() < fitted * 1.5f)
    }

    private fun tapThenPutDown(x: Float, y: Float) = onMainThread { dispatchTapThenDown(x, y) }

    private fun doubleTap(x: Float, y: Float) = onMainThread {
        dispatchTapThenDown(x, y)
        dispatch(MotionEvent.ACTION_UP, x, y)
    }

    /** In one go, with the pauses only in the times of the events: a slow device takes longer. */
    private fun dispatchTapThenDown(x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        dispatch(MotionEvent.ACTION_DOWN, x, y, now - 100)
        dispatch(MotionEvent.ACTION_UP, x, y, now - 80)
        // closer together than 40ms is no double-tap
        dispatch(MotionEvent.ACTION_DOWN, x, y, now)
    }

    private var downTime = 0L

    private fun touch(action: Int, x: Float, y: Float) = onMainThread { dispatch(action, x, y) }

    private fun dispatch(
        action: Int,
        x: Float,
        y: Float,
        time: Long = SystemClock.uptimeMillis(),
    ) {
        if (action == MotionEvent.ACTION_DOWN) downTime = time
        val event = MotionEvent.obtain(downTime, time, action, x, y, 0)
        pageView.dispatchTouchEvent(event)
        event.recycle()
    }

    /** The scale once it has stayed the same for a second. */
    private fun settledScale(): Float {
        var last = 0f
        var since = 0L
        waitFor(20000) {
            var scale = 0f
            onMainThread { scale = pageView.scale }
            if (scale != last) {
                last = scale
                since = SystemClock.elapsedRealtime()
            }
            SystemClock.elapsedRealtime() - since > 1000
        }
        return last
    }

    private fun openPageView(name: String): PageView {
        val activity = mainActivityActivityTestRule.launchActivity(null)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        // a name of its own, as the app reopens a document where it was left
        val file = File(context.cacheDir, "zoom-${SystemClock.uptimeMillis()}-$name")
        instrumentation.context.assets.open(name).use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".provider", file)
        onMainThread { activity.loadUri(uri) }

        var fragment: DocumentFragment? = null
        Assert.assertTrue(
            "$name never loaded",
            waitFor(60000) {
                fragment =
                    activity.supportFragmentManager.findFragmentByTag("document_fragment")
                        as DocumentFragment?
                fragment?.lastDocument?.request?.uri == uri
            },
        )
        val view = checkNotNull(fragment?.pageView) { "no page view" }
        Assert.assertTrue(
            "$name was never drawn",
            waitFor(60000) {
                var drawn = false
                onMainThread { drawn = view.progress == 100 && view.contentHeight > 0 }
                drawn
            },
        )
        return view
    }

    private fun waitFor(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val startMs = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - startMs < timeoutMs) {
            if (condition()) {
                return true
            }
            SystemClock.sleep(50)
        }
        return false
    }

    private fun onMainThread(block: () -> Unit) =
        InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
}
