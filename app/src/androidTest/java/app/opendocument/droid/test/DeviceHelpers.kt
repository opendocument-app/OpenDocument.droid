package app.opendocument.droid.test

import android.app.Instrumentation
import android.content.Context
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import app.opendocument.droid.library.CheckpointStore
import app.opendocument.droid.library.Checkpoints
import app.opendocument.droid.library.OpenDocuments
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.MainActivity
import app.opendocument.droid.ui.widget.PageView
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert

internal val instrumentation: Instrumentation
    get() = InstrumentationRegistry.getInstrumentation()

/** The app's, not that of the tests. */
internal val context: Context
    get() = instrumentation.targetContext

/** Runs [action] on the main thread, and fails here: a failure there would end the whole run. */
internal fun onMain(action: () -> Unit) {
    if (Looper.myLooper() == Looper.getMainLooper()) {
        action()
        return
    }

    var failure: Throwable? = null
    instrumentation.runOnMainSync { failure = runCatching(action).exceptionOrNull() }
    failure?.let { throw it }
}

internal fun waitFor(timeoutMs: Long, condition: () -> Boolean): Boolean {
    val startMs = SystemClock.elapsedRealtime()
    do {
        if (condition()) {
            return true
        }
        SystemClock.sleep(100)
    } while (SystemClock.elapsedRealtime() - startMs < timeoutMs)
    return false
}

/** [waitFor], never answered from the middle of what the main thread is doing. */
internal fun waitForOnMain(timeoutMs: Long, condition: () -> Boolean): Boolean =
    waitFor(timeoutMs) {
        var isMet = false
        onMain { isMet = condition() }
        isMet
    }

/** Whether an Espresso check passes now, for polling one. */
internal fun holds(check: () -> Unit): Boolean =
    try {
        check()
        true
    } catch (e: RuntimeException) {
        // no matching view yet, or no root with the focus yet
        false
    } catch (e: AssertionError) {
        false
    }

/**
 * The asset [name], where the app can hand it to itself. The app has to have run once: its cache
 * directory is not there before.
 */
internal fun extract(name: String, copy: String = name): File {
    val target = File(context.cacheDir, copy)
    instrumentation.context.assets.open(name).use { input ->
        target.outputStream().use { input.copyTo(it) }
    }

    return target
}

internal fun uriOf(file: File): Uri =
    FileProvider.getUriForFile(context, context.packageName + ".provider", file)

/** Whatever is on screen, which is not always what the test launched. */
internal fun resumedMainActivity(): MainActivity? {
    val current = AtomicReference<MainActivity?>()
    onMain {
        current.set(
            ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>()
                .lastOrNull()
        )
    }

    return current.get()
}

internal fun checkpoints() = CheckpointStore.of(context)

/** Waits until all edits handed in are written. */
internal fun settleCheckpoints() {
    val settled = CountDownLatch(1)
    onMain { Checkpoints.settle { settled.countDown() } }
    Assert.assertTrue(settled.await(SETTLE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
}

/** Without it, edits left behind bring up a question about them at the next start. */
internal fun forgetOpenDocuments() {
    // an activity hands in its last edits as it stops
    waitFor(SETTLE_TIMEOUT_MS) {
        var isGone = false
        onMain {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            isGone =
                (Stage.entries - Stage.DESTROYED).none { stage ->
                    monitor.getActivitiesInStage(stage).any { it is MainActivity }
                }
        }
        isGone
    }
    settleCheckpoints()
    checkpoints().clear()
    onMain { OpenDocuments.clear(context) }
}

/** On the main thread, where the fragments come and go. */
internal fun MainActivity.findDocumentFragment(
    tag: String = "document_fragment"
): DocumentFragment? {
    val fragment = AtomicReference<DocumentFragment?>()
    onMain { fragment.set(supportFragmentManager.findFragmentByTag(tag) as DocumentFragment?) }

    return fragment.get()
}

/** Opens [file] and waits until it is on screen. */
internal fun MainActivity.show(file: File, timeoutMs: Long = 60_000): DocumentFragment {
    val uri = uriOf(file)
    onMain { loadUri(uri) }

    var fragment: DocumentFragment? = null
    Assert.assertTrue(
        "${file.name} never loaded",
        waitForOnMain(timeoutMs) {
            fragment = findDocumentFragment()
            fragment?.lastDocument?.request?.uri == uri
        },
    )

    return checkNotNull(fragment)
}

/**
 * Null when the webview did not answer in time, which is not itself a failure: the caller's poll
 * owns the deadline and asks again.
 */
internal fun evaluateJavascript(pageView: PageView, script: String): String? {
    val result = AtomicReference<String>()
    val latch = CountDownLatch(1)
    onMain {
        pageView.evaluateJavascript(script) { value ->
            result.set(value)
            latch.countDown()
        }
    }

    return if (latch.await(JS_ANSWER_TIMEOUT_MS, TimeUnit.MILLISECONDS)) result.get() else null
}

/** Whether [expression] is true in the page; false too where the page did not answer. */
internal fun pageAnswers(pageView: PageView, expression: String): Boolean =
    evaluateJavascript(pageView, "!!(window.odr && $expression)")?.replace("\"", "") == "true"

private const val SETTLE_TIMEOUT_MS = 30_000L

/** One round trip to the webview, not the state a test waits for. */
internal const val JS_ANSWER_TIMEOUT_MS = 10_000L
