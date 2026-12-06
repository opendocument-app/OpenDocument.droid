package app.opendocument.droid.test

import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.IdlingRegistry
import androidx.test.espresso.IdlingResource
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.droid.R
import app.opendocument.droid.background.DocumentLoader
import app.opendocument.droid.background.DocumentThumbnails
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.ui.OpenFileIdling
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.MainActivity
import app.opendocument.droid.ui.widget.DocumentActions
import app.opendocument.droid.ui.widget.PageView
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.hamcrest.Matcher
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.startsWith
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The clips the store's promo video is cut from, one per beat, recorded with `screenrecord`.
 *
 * The same dressed device and sample folder as [ScreenshotTests], in English. Each clip is a few
 * seconds of the app being used; `scripts/promo_video.py` frames them as the store pictures are
 * framed and cuts the video. The beats and their captions are in `fastlane/frames/frames.json`.
 *
 * Skipped unless a run asks for it, as `.github/workflows/promo_video.yml` does:
 * ```
 * ./gradlew connectedProDebugAndroidTest \
 *     -Pandroid.testInstrumentationRunnerArguments.class=app.opendocument.droid.test.PromoVideoTests \
 *     -Pandroid.testInstrumentationRunnerArguments.promo=true
 * ```
 */
@LargeTest
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.VANILLA_ICE_CREAM)
class PromoVideoTests {

    private var activity: MainActivity? = null

    private var idlingResource: IdlingResource? = null

    private var dressed = false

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

    @Test
    fun recordsThePromoClips() {
        Assume.assumeTrue(
            "not a promo run - see the class comment",
            InstrumentationRegistry.getArguments().getString("promo") == "true",
        )
        // the clips show pro's tools at work; lite's cut differs only in its last frame
        Assert.assertTrue("record the promo with the pro build", Features.advancedEditing)

        dressed = true
        ScreenshotTests.dressTheDevice()

        val details =
            JSONObject(StoreDocuments.asset("screenshots/screenshot-names.json").decodeToString())
        val words = details.getJSONObject("languages").getJSONObject(LANGUAGE)
        val titles = words.getJSONObject("files")
        val folder = StoreDocuments.layOut(LANGUAGE, titles)
        StoreDocuments.fill(folder)
        for (uri in folder.values.take(FIRST_SCREEN)) {
            takePreview(uri)
        }

        home(titles.getString("text"))
        highlightAndBold()
        moreTools()
        readAloud(folder.getValue("text"))
        sheet(folder.getValue("sheet"), titles.getString("sheet"))
        newPresentation()
    }

    // --- the beats ----------------------------------------------------------

    /** The grid of previews, and a tap that opens the report. */
    private fun home(report: String) {
        val activity = launch()
        Assert.assertTrue(
            "the landing screen never listed the documents",
            ScreenshotTests.waitFor(LOAD_TIMEOUT_MS) {
                (activity.findViewById<ViewGroup>(R.id.landing_list)?.childCount ?: 0) > 4
            },
        )
        // the previews are drawn after the tiles are
        SystemClock.sleep(PREVIEWS_MS)

        record("01-home") {
            pause(800)
            onView(allOf(withId(R.id.landing_tile_name), withText(startsWith(report))))
                .perform(click())
            awaitDrawn(activity)
            pause(900)
        }
    }

    /** Edit mode on the open report: a line selected, highlighted, then set in bold. */
    private fun highlightAndBold() {
        val activity = requireNotNull(activity)
        val page = startEditing(activity)

        // close enough that the edit reads on a phone: the page at full width is 6 px type
        instrumentation.runOnMainSync { page.zoomBy(ZOOM) }
        pause(SETTLE_MS)
        centreTheLine(page)
        pause(500)

        record("02-edit") {
            pause(600)
            javascript(page, SELECT_A_LINE)
            pause(900)
            onView(withContentDescription(R.string.tool_highlight)).perform(press())
            pause(1100)
            onView(withContentDescription(R.string.tool_bold)).perform(press())
            pause(1300)
        }
    }

    /** Aa: strikethrough, size and alignment, and Center chosen. */
    private fun moreTools() {
        val page = requireNotNull(documentFragment(requireNotNull(activity)).pageView)

        record("03-tools") {
            pause(500)
            onView(withContentDescription(R.string.tool_group_text)).perform(press())
            pause(1500)
            onView(withContentDescription(R.string.tool_align_center)).perform(press())
            // the centred line moves to the middle of the page, out of the zoomed view: follow it
            pause(400)
            centreTheLine(page, PAN_STEPS)
            pause(1000)
        }
    }

    /** Read aloud, the spoken word moving down the page. */
    private fun readAloud(report: Uri) {
        val activity = launchWith(report)

        record("04-listen") {
            pause(400)
            instrumentation.runOnMainSync {
                activity.onDocumentAction(DocumentActions.ACTION_TTS)
            }
            pause(4200)
        }
    }

    /** Budget: a number typed over Design's January, and the totals following it. */
    private fun sheet(budget: Uri, title: String) {
        // the video's copy in place of the store's: the same values, its totals formulas
        File(context.cacheDir, "screenshots/$title.ods")
            .writeBytes(StoreDocuments.asset("screenshots/sample-sheet-totals-$LANGUAGE.ods"))

        val activity = launchWith(budget)
        val page = startEditing(activity)

        // the typed cell and the month's total under it, in view
        javascript(
            page,
            "odr.sheet.cellAt($TYPED_COLUMN, $TOTAL_ROW).scrollIntoView({block: 'end'})",
        )
        pause(500)
        val before = number(page, TYPED_COLUMN, TOTAL_ROW) to number(page, TOTAL_COLUMN, TYPED_ROW)
        val added = TYPED.toDouble() - number(page, TYPED_COLUMN, TYPED_ROW)

        record("05-sheet") {
            pause(700)
            javascript(page, "odr.editing.editAt($TYPED_COLUMN, $TYPED_ROW)")
            Assert.assertTrue(
                "the cell never opened its editor",
                ScreenshotTests.waitFor(EDIT_TIMEOUT_MS) {
                    answers(page, "document.querySelector('.odr-sheet-editor') !== null")
                },
            )
            // a digit at a time, as somebody typing
            for (typed in TYPED.indices.map { TYPED.substring(0, it + 1) }) {
                javascript(
                    page,
                    "(function(){var e=document.querySelector('.odr-sheet-editor');" +
                        "e.value='$typed';e.dispatchEvent(new Event('input',{bubbles:true}));})()",
                )
                pause(250)
            }
            pause(300)
            javascript(
                page,
                "document.querySelector('.odr-sheet-editor').dispatchEvent(" +
                    "new KeyboardEvent('keydown',{key:'Enter',bubbles:true}))",
            )
            // the clip ends a moment after the totals took it, not on a guess
            val after = before.first + added to before.second + added
            Assert.assertTrue(
                "the totals never took the typed $TYPED",
                ScreenshotTests.waitFor(EDIT_TIMEOUT_MS) {
                    number(page, TYPED_COLUMN, TOTAL_ROW) to
                        number(page, TOTAL_COLUMN, TYPED_ROW) == after
                },
            )
            pause(1200)
        }
    }

    /** New document, then Presentation, which opens ready to edit. */
    private fun newPresentation() {
        val activity = launch()

        record("06-new") {
            pause(400)
            onView(allOf(withId(R.id.landing_tile_name), withText(R.string.landing_new_document)))
                .perform(click())
            pause(700)
            onView(withText(R.string.new_presentation)).inRoot(isDialog()).perform(click())
            // an empty deck has no text to wait for, so the load is what is waited on
            val fragment = documentFragment(activity)
            Assert.assertTrue(
                "the new presentation never loaded",
                ScreenshotTests.waitFor(LOAD_TIMEOUT_MS) { fragment.hasLastResult() },
            )
            pause(800)
        }
    }

    // --- recording ----------------------------------------------------------

    /**
     * Records [beat] into `promo/phone-<name>.mp4` of the run's output, which gradle copies off the
     * device before it uninstalls anything - see [ScreenshotTests] on `additionalTestOutputDir`.
     *
     * `screenrecord` runs as the shell, which cannot write where the test can, so the clip goes to
     * `/data/local/tmp` and comes back through the shell's own `cat`.
     */
    private fun record(name: String, beat: () -> Unit) {
        // system ui redraws its icons between beats, demo mode or not
        ScreenshotTests.dressTheStatusBar()
        val remote = "/data/local/tmp/promo-$name.mp4"
        val (width, height) = recordingSize()
        val recording =
            instrumentation.uiAutomation.executeShellCommand(
                "screenrecord --size ${width}x$height --bit-rate $BIT_RATE $remote"
            )
        // screenrecord takes a moment to put its first frame down
        pause(START_MS)

        try {
            beat()
            // screenrecord writes a frame only when the next one comes, and a still screen sends
            // none: redrawn, the window pushes the beat's last picture into the clip
            repeat(3) {
                activity?.let { shown ->
                    instrumentation.runOnMainSync { shown.window.decorView.invalidate() }
                }
                pause(FRAME_MS)
            }
        } finally {
            ScreenshotTests.shell("pkill -INT screenrecord")
            // the pipe ends when screenrecord has finished the file
            ParcelFileDescriptor.AutoCloseInputStream(recording).use { it.readBytes() }
        }

        val folder = File(writable(), "promo")
        folder.mkdirs()
        val clip = File(folder, "phone-$name.mp4")
        val copy = instrumentation.uiAutomation.executeShellCommand("cat $remote")
        ParcelFileDescriptor.AutoCloseInputStream(copy).use { input ->
            FileOutputStream(clip).use { input.copyTo(it) }
        }
        ScreenshotTests.shell("rm $remote")

        Assert.assertTrue("nothing was recorded for $name", clip.length() > MIN_CLIP_BYTES)
    }

    /** 720 wide, the screen's own shape: the framed screen is narrower than that in the video. */
    private fun recordingSize(): Pair<Int, Int> {
        val bounds = context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        val height = Math.round(RECORD_WIDTH.toFloat() * bounds.height() / bounds.width() / 2) * 2

        return RECORD_WIDTH to height
    }

    private fun writable(): File =
        File(
            requireNotNull(
                InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
            ) {
                "gradle passed no additionalTestOutputDir - run this through connectedProDebugAndroidTest"
            }
        )

    // --- driving the app ----------------------------------------------------

    private fun launch(): MainActivity {
        finish()

        val intent =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val launched = instrumentation.startActivitySync(intent) as MainActivity
        activity = launched

        Assert.assertTrue(
            "the activity never took window focus",
            ScreenshotTests.waitFor(FOCUS_TIMEOUT_MS) { launched.hasWindowFocus() },
        )

        return launched
    }

    private fun launchWith(uri: Uri): MainActivity {
        val activity = launch()
        instrumentation.runOnMainSync { activity.loadUri(uri) }
        awaitDrawn(activity)
        SystemClock.sleep(SETTLE_MS)

        return activity
    }

    /**
     * Opens [uri] and keeps a picture of its first screen for the home grid, as the app does for a
     * document a user opened. The app takes none of a test's uri, which it holds no grant for.
     */
    private fun takePreview(uri: Uri) {
        val activity = launch()
        instrumentation.runOnMainSync { activity.loadUri(uri) }
        val fragment = documentFragment(activity)
        Assert.assertTrue(
            "$uri never loaded",
            ScreenshotTests.waitFor(LOAD_TIMEOUT_MS) { fragment.hasLastResult() },
        )
        SystemClock.sleep(SETTLE_MS)
        val page = requireNotNull(fragment.pageView) { "$uri produced no page" }

        // the app's own crop, 3:4 from the top of the page, as DocumentFragment takes it
        val corner = IntArray(2).also { page.getLocationOnScreen(it) }
        val height = minOf(page.height, page.width * 4 / 3)
        // the page can still be white, or under a fading scrim, when its load has finished: a
        // picture counts once two in a row agree and show something
        var picture: Bitmap? = null
        val settled =
            ScreenshotTests.waitFor(LOAD_TIMEOUT_MS) {
                val before = picture
                picture =
                    instrumentation.uiAutomation
                        .takeScreenshot()
                        ?.copy(Bitmap.Config.ARGB_8888, false)
                        ?.let { crop(it, corner[0], corner[1], page.width, height) }
                val now = picture
                now != null && before != null && now.sameAs(before) && !blank(now)
            }
        Assert.assertTrue("$uri never showed a settled page", settled)
        DocumentThumbnails.storeTaken(
            context,
            DocumentLoader.readableUri(uri),
            checkNotNull(picture),
        )
    }

    /**
     * [width] by [height] at [left], [top] in the window's pixels, out of [screen]: a screenshot is
     * as big as the display, which need not be the window's size, as on the CI phone.
     */
    private fun crop(screen: Bitmap, left: Int, top: Int, width: Int, height: Int): Bitmap {
        val window = context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        val scale = screen.width.toFloat() / window.width()
        val x = (left * scale).toInt().coerceIn(0, screen.width - 1)
        val y = (top * scale).toInt().coerceIn(0, screen.height - 1)

        return Bitmap.createBitmap(
            screen,
            x,
            y,
            (width * scale).toInt().coerceAtMost(screen.width - x),
            (height * scale).toInt().coerceAtMost(screen.height - y),
        )
    }

    /** Whether [picture] is one colour throughout, sampled on a grid. */
    private fun blank(picture: Bitmap): Boolean {
        val first = picture.getPixel(0, 0)
        return (1 until 16).all { x ->
            (1 until 16).all { y ->
                picture.getPixel(x * picture.width / 16, y * picture.height / 16) == first
            }
        }
    }

    private fun finish() {
        val running = activity ?: return
        activity = null

        instrumentation.runOnMainSync { running.finish() }
        instrumentation.waitForIdleSync()
        ScreenshotTests.waitFor(FOCUS_TIMEOUT_MS) { running.isDestroyed }
    }

    private fun startEditing(activity: MainActivity): PageView {
        instrumentation.runOnMainSync { activity.onDocumentAction(DocumentActions.ACTION_EDIT) }

        val page = requireNotNull(documentFragment(activity).pageView)
        Assert.assertTrue(
            "the page never became editable",
            ScreenshotTests.waitFor(EDIT_TIMEOUT_MS) {
                answers(page, "document.readyState === 'complete' && odr.editing.isEnabled()")
            },
        )
        SystemClock.sleep(SETTLE_MS)

        return page
    }

    private fun awaitDrawn(activity: MainActivity) {
        val fragment = documentFragment(activity)
        Assert.assertTrue(
            "the document never finished loading",
            ScreenshotTests.waitFor(LOAD_TIMEOUT_MS) { fragment.hasLastResult() },
        )
        val page = requireNotNull(fragment.pageView) { "the document produced no page" }
        Assert.assertTrue(
            "the page never drew anything",
            ScreenshotTests.waitFor(LOAD_TIMEOUT_MS) {
                answers(
                    page,
                    "document.readyState === 'complete' && document.body.innerText.trim().length > 0",
                )
            },
        )
    }

    private fun documentFragment(activity: MainActivity): DocumentFragment {
        var fragment: DocumentFragment? = null
        Assert.assertTrue(
            "no document fragment came up",
            ScreenshotTests.waitFor(LOAD_TIMEOUT_MS) {
                fragment =
                    activity.supportFragmentManager.findFragmentByTag("document_fragment")
                        as DocumentFragment?
                fragment != null
            },
        )

        return checkNotNull(fragment)
    }

    /** A button's tap without a touch: a slow emulator turns a touch into a long press. */
    private fun press(): ViewAction =
        object : ViewAction {
            override fun getConstraints(): Matcher<View> = isEnabled()

            override fun getDescription() = "press the button"

            override fun perform(uiController: UiController, view: View) {
                view.performClick()
                uiController.loopMainThreadUntilIdle()
            }
        }

    /**
     * Pans the zoomed page to [A_LINE], in [steps] frames: a pinch-zoomed page pans in the view,
     * not in its script.
     */
    private fun centreTheLine(page: PageView, steps: Int = 1) {
        val middle =
            JSONArray(requireNotNull(javascript(page, LINE_MIDDLE)) { "no line to centre" })
        var from = 0 to 0
        var to = 0 to 0
        instrumentation.runOnMainSync {
            @Suppress("DEPRECATION") val scale = page.scale
            from = page.scrollX to page.scrollY
            to =
                (middle.getDouble(0) * scale - page.width / 2).toInt().coerceAtLeast(0) to
                    (middle.getDouble(1) * scale - page.height / 2).toInt().coerceAtLeast(0)
        }
        for (step in 1..steps) {
            // eased, as a hand would move it
            val t = step.toFloat() / steps
            val eased = t * t * (3 - 2 * t)
            instrumentation.runOnMainSync {
                page.scrollTo(
                    (from.first + (to.first - from.first) * eased).toInt(),
                    (from.second + (to.second - from.second) * eased).toInt(),
                )
            }
            SystemClock.sleep(PAN_FRAME_MS)
        }
    }

    private fun number(page: PageView, column: Int, row: Int): Double {
        val text =
            javascript(page, "odr.sheet.cellAt($column, $row).textContent.trim()")
                ?.replace("\"", "")
                .orEmpty()

        return requireNotNull(text.replace(",", "").toDoubleOrNull()) {
            "cell $column,$row reads '$text', not a number"
        }
    }

    private fun answers(page: PageView, expression: String): Boolean =
        javascript(page, "!!(window.odr && $expression)")?.replace("\"", "") == "true"

    private fun javascript(page: PageView, script: String): String? {
        val result = AtomicReference<String>()
        val latch = CountDownLatch(1)

        instrumentation.runOnMainSync {
            page.evaluateJavascript(script) { value ->
                result.set(value)
                latch.countDown()
            }
        }

        return if (latch.await(JS_ANSWER_TIMEOUT_MS, TimeUnit.MILLISECONDS)) result.get() else null
    }

    /** A beat's pause, with the main thread caught up so what follows sees the screen it shows. */
    private fun pause(ms: Long) {
        SystemClock.sleep(ms)
        instrumentation.waitForIdleSync()
    }

    private val instrumentation: Instrumentation
        get() = InstrumentationRegistry.getInstrumentation()

    private val context: Context
        get() = instrumentation.targetContext

    companion object {
        /** English first; the captions are in frames.json for when the rest follow. */
        private const val LANGUAGE = "en"

        /**
         * The report's first line long enough to read as one and short enough to fit the screen
         * zoomed in. The title is a heading rather than a line somebody would mark.
         */
        private const val A_LINE =
            "[...document.querySelectorAll('x-p, p')]" +
                ".find(l => l.textContent.trim().length > 40 && l.textContent.trim().length < 60)"

        /** [A_LINE]'s words, not its page-wide block: their middle on the page, in css pixels. */
        private const val LINE_MIDDLE =
            "(function(){var range=document.createRange();range.selectNodeContents($A_LINE);" +
                "var r=range.getBoundingClientRect();" +
                "return [r.left+r.width/2+window.scrollX, r.top+r.height/2+window.scrollY];})()"

        /** [A_LINE], selected whole. */
        private const val SELECT_A_LINE =
            "(function(){var range=document.createRange();range.selectNodeContents($A_LINE);" +
                "var selection=window.getSelection();selection.removeAllRanges();" +
                "selection.addRange(range);})()"

        private const val ZOOM = 2f
        private const val PAN_STEPS = 24
        private const val PAN_FRAME_MS = 16L

        // Design's January, B41, and the totals of its column and its row: agreed with the iOS
        // app, so both films show the same sheet
        private const val TYPED_ROW = 40
        private const val TYPED_COLUMN = 1
        private const val TOTAL_ROW = 41
        private const val TOTAL_COLUMN = 7
        private const val TYPED = "1740"

        /** The documents the phone's home grid shows before it is scrolled. */
        private const val FIRST_SCREEN = 14

        private const val RECORD_WIDTH = 720
        private const val BIT_RATE = 8_000_000
        private const val START_MS = 700L
        private const val FRAME_MS = 100L
        private const val MIN_CLIP_BYTES = 10_000L

        private const val PREVIEWS_MS = 3000L
        private const val SETTLE_MS = 1500L
        private const val LOAD_TIMEOUT_MS = 60000L
        private const val EDIT_TIMEOUT_MS = 30000L
        private const val FOCUS_TIMEOUT_MS = 10000L
        private const val JS_ANSWER_TIMEOUT_MS = 10000L
    }
}
