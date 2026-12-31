package app.opendocument.droid.test

import android.content.Intent
import androidx.test.espresso.IdlingRegistry
import androidx.test.espresso.IdlingResource
import app.opendocument.droid.ui.OpenFileIdling
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.MainActivity
import org.junit.After
import org.junit.Assert
import org.junit.Before

/**
 * What the store pictures and the promo film share: a dressed device, and an activity per screen,
 * so that nothing left standing gets into the next one. That is more launches in a row than
 * ActivityTestRule is built for.
 */
abstract class StoreCaptureTests {

    protected var activity: MainActivity? = null
        private set

    private var idlingResource: IdlingResource? = null

    protected var dressed = false

    @Before
    fun setUp() {
        val idlingResource = OpenFileIdling.idlingResource
        this.idlingResource = idlingResource
        IdlingRegistry.getInstance().register(idlingResource)
    }

    @After
    fun tearDown() {
        finish()

        if (dressed) {
            ScreenshotTests.undressTheDevice()
        }

        idlingResource?.let { IdlingRegistry.getInstance().unregister(it) }
    }

    protected fun launch(): MainActivity {
        finish()
        // the pictures show one document, not the ones of the pictures before
        forgetOpenDocuments()

        val intent =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val launched = instrumentation.startActivitySync(intent) as MainActivity
        activity = launched

        // espresso picks its root by window focus and fails where it finds none
        Assert.assertTrue(
            "the activity never took window focus",
            waitFor(FOCUS_TIMEOUT_MS) { launched.hasWindowFocus() },
        )

        return launched
    }

    protected fun finish() {
        val running = activity ?: return
        activity = null

        onMain { running.finish() }
        instrumentation.waitForIdleSync()

        waitFor(FOCUS_TIMEOUT_MS) { running.isDestroyed }
    }

    protected fun documentFragment(activity: MainActivity): DocumentFragment {
        var fragment: DocumentFragment? = null
        Assert.assertTrue(
            "no document fragment came up",
            waitFor(LOAD_TIMEOUT_MS) {
                activity.findDocumentFragment().also { fragment = it } != null
            },
        )

        return checkNotNull(fragment)
    }

    protected companion object {
        const val FOCUS_TIMEOUT_MS = 10000L

        // a cold emulator opening a document it has to translate first
        const val LOAD_TIMEOUT_MS = 60000L
    }
}
