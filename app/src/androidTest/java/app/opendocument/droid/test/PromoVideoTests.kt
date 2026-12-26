package app.opendocument.droid.test

import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.MotionEvent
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
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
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
import app.opendocument.droid.background.OpenDocuments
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
import kotlin.math.abs
import org.hamcrest.Matcher
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.startsWith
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
        sheet(folder.getValue("sheet"))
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

        // in two parts, cut where the report opens: its page dims and lays out again meanwhile.
        // The first ends with the tile held down, and lets go once the recording has stopped
        val tile = onView(allOf(withId(R.id.landing_tile_name), withText(startsWith(report))))
        record("01-home.1") {
            pause(800)
            tile.perform(holdDown())
            pause(HELD_MS)
        }
        tile.perform(letGo())
        awaitDrawn(activity)
        SystemClock.sleep(SETTLE_MS)
        record("01-home.2") { pause(OPENED_MS) }
    }

    /** Edit mode on the open report: a line selected, highlighted, then set in bold. */
    private fun highlightAndBold() {
        val activity = requireNotNull(activity)
        val page = startEditing(activity)

        // as the iOS app's focus zoom: the paragraph large enough to read, kept for the tools.
        // before the beat, which shows what is done in it, not the hand getting there
        pinchOpenOn(page, A_LINE)
        pause(SETTLE_MS)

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
        record("03-tools") {
            pause(500)
            onView(withContentDescription(R.string.tool_group_text)).perform(press())
            pause(1500)
            onView(withContentDescription(R.string.tool_align_center)).perform(press())
            pause(1600)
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
    private fun sheet(budget: Uri) {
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
            javascript(
                page,
                "odr.sheet.cellAt($TYPED_COLUMN, $TYPED_ROW)" +
                    ".dispatchEvent(new MouseEvent('dblclick', {bubbles: true}))",
            )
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

        // in two parts, as the home beat: cut where the new deck opens
        val presentation = onView(withText(R.string.new_presentation)).inRoot(isDialog())
        record("06-new.1") {
            pause(400)
            onView(allOf(withId(R.id.landing_tile_name), withText(R.string.landing_new_document)))
                .perform(click())
            pause(700)
            presentation.perform(holdDown())
            pause(HELD_MS)
        }
        presentation.perform(letGo())
        // an empty deck has no text to wait for, so the load is what is waited on
        val fragment = documentFragment(activity)
        Assert.assertTrue(
            "the new presentation never loaded",
            ScreenshotTests.waitFor(LOAD_TIMEOUT_MS) { fragment.hasLastResult() },
        )
        SystemClock.sleep(SETTLE_MS)
        record("06-new.2") { pause(OPENED_MS) }
    }

    // --- recording ----------------------------------------------------------

    /**
     * Records [beat] into `promo/phone-<name>.mp4` of the run's output - `<name>.1`, `.2` for a
     * beat in parts, which gradle copies off the device before it uninstalls anything - see
     * [ScreenshotTests] on `additionalTestOutputDir`.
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
        // the pictures show one document, not the ones of the pictures before
        instrumentation.runOnMainSync { OpenDocuments.clear(context) }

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

    /** Shows the tappable view pressed, as a finger on it would, without letting go. */
    private fun holdDown(): ViewAction =
        onTappable("hold it down") { tappable ->
            tappable.drawableHotspotChanged(tappable.width / 2f, tappable.height / 2f)
            tappable.isPressed = true
        }

    /** Lets go of what [holdDown] held: the tap. */
    private fun letGo(): ViewAction =
        onTappable("let go") { tappable ->
            tappable.isPressed = false
            tappable.performClick()
        }

    private fun onTappable(description: String, act: (View) -> Unit): ViewAction =
        object : ViewAction {
            override fun getConstraints(): Matcher<View> = isDisplayed()

            override fun getDescription() = description

            override fun perform(uiController: UiController, view: View) {
                // a tile's name or a list row's text is not what takes the tap, its row is
                var tappable: View = view
                while (!tappable.isClickable) {
                    tappable = tappable.parent as? View ?: error("nothing tappable holds $view")
                }
                act(tappable)
            }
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

    /**
     * Zooms in on [element] as a person would: two fingers spread on it until its text is
     * [FOCUS_WIDTH] of the page's width, again if the page took less, then one finger drags it to
     * the left edge. The text, not the element: a paragraph's box is the whole column, which the
     * page already fits. Not wider, so the line still shows whole once the tools center it.
     */
    private fun pinchOpenOn(page: PageView, element: String) {
        repeat(PINCH_TRIES) {
            val now = where(page, element)
            val more = FOCUS_WIDTH * page.width / now.width
            if (more < 1.05f) return@repeat
            // the page starts pinching only once the fingers have moved apart by its slop
            val end = ((PINCH_SPAN_PX + PINCH_SLOP_PX) * more).coerceAtMost(page.width * 0.95f)
            gesture(PINCH_MS) { t ->
                val half = (PINCH_SPAN_PX + (end - PINCH_SPAN_PX) * t) / 2
                listOf(now.x - half to now.y, now.x + half to now.y)
            }
            pause(300)
        }
        // across, then down: the page holds a drag that is mostly one way to that axis alone. The
        // line's start just inside the left edge, where selecting it would scroll it anyway
        val across = where(page, element)
        val toX = page.width * FOCUS_LEFT + across.width / 2
        if (abs(toX - across.x) > DRAG_MIN_PX) {
            gesture(DRAG_MS) { t -> listOf(across.x + (toX - across.x) * t to across.y) }
            pause(200)
        }
        val down = where(page, element)
        val toY = page.locationOnScreen().second + page.height * 0.4f
        if (abs(toY - down.y) > DRAG_MIN_PX) {
            gesture(DRAG_MS) { t -> listOf(down.x to down.y + (toY - down.y) * t) }
        }
    }

    /** Where [element]'s text is on the screen, in pixels: its middle and its width. */
    private data class Spot(val x: Float, val y: Float, val width: Float)

    private fun where(page: PageView, element: String): Spot {
        val numbers =
            requireNotNull(
                    javascript(
                        page,
                        "(function(){var t=document.createRange();t.selectNodeContents($element);" +
                            "var r=t.getBoundingClientRect(),v=visualViewport,k=v.scale*devicePixelRatio;" +
                            "return [(r.left+r.width/2-v.offsetLeft)*k,(r.top+r.height/2-v.offsetTop)*k," +
                            "r.width*k].join(',')})()",
                    )
                )
                .trim('"')
                .split(',')
                .map { it.toFloat() }
        val (left, top) = page.locationOnScreen()
        return Spot(left + numbers[0], top + numbers[1], numbers[2])
    }

    private fun View.locationOnScreen(): Pair<Int, Int> {
        val at = IntArray(2)
        instrumentation.runOnMainSync { getLocationOnScreen(at) }
        return at[0] to at[1]
    }

    /** One or two fingers down, moved along [path] (eased, as a hand slows down), and lifted. */
    private fun gesture(ms: Long, path: (Float) -> List<Pair<Float, Float>>) {
        val count = path(0f).size
        val properties =
            Array(count) { id ->
                MotionEvent.PointerProperties().apply {
                    this.id = id
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                }
            }
        val down = SystemClock.uptimeMillis()
        // a finger goes down, and up, alone: the first and last events carry one pointer
        fun send(action: Int, t: Float, time: Long, pointers: Int = count) {
            val coords =
                path(t)
                    .take(pointers)
                    .map { (x, y) ->
                        MotionEvent.PointerCoords().apply {
                            this.x = x
                            this.y = y
                            pressure = 1f
                            size = 1f
                        }
                    }
                    .toTypedArray()
            val event =
                MotionEvent.obtain(
                    down,
                    time,
                    action,
                    pointers,
                    properties,
                    coords,
                    0,
                    0,
                    1f,
                    1f,
                    0,
                    0,
                    android.view.InputDevice.SOURCE_TOUCHSCREEN,
                    0,
                )
            instrumentation.sendPointerSync(event)
            event.recycle()
        }
        val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        send(MotionEvent.ACTION_DOWN, 0f, down, 1)
        if (count == 2) send(MotionEvent.ACTION_POINTER_DOWN or second, 0f, down)
        val steps = (ms / FRAME_STEP_MS).toInt()
        for (step in 1..steps) {
            SystemClock.sleep(FRAME_STEP_MS)
            val t = step.toFloat() / steps
            send(MotionEvent.ACTION_MOVE, 1 - (1 - t) * (1 - t), down + ms * step / steps)
        }
        // still a moment before lifting, so the page does not fling
        SystemClock.sleep(80)
        val up = SystemClock.uptimeMillis()
        if (count == 2) send(MotionEvent.ACTION_POINTER_UP or second, 1f, up)
        send(MotionEvent.ACTION_UP, 1f, up, 1)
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
         * The report's first line long enough to read as one, and not so long that it wraps. The
         * title is a heading rather than a line somebody would mark.
         */
        private const val A_LINE =
            "[...document.querySelectorAll('x-p, p')]" +
                ".find(l => l.textContent.trim().length > 40 && l.textContent.trim().length < 60)"

        /** [A_LINE], selected whole. */
        private const val SELECT_A_LINE =
            "(function(){var range=document.createRange();range.selectNodeContents($A_LINE);" +
                "var selection=window.getSelection();selection.removeAllRanges();" +
                "selection.addRange(range);})()"

        /** The focus zoom: how wide the line's text ends up, and the gestures that get it there. */
        private const val FOCUS_WIDTH = 0.72f
        private const val FOCUS_LEFT = 0.03f
        private const val PINCH_SPAN_PX = 200f
        private const val PINCH_SLOP_PX = 65f
        private const val PINCH_MS = 700L
        private const val PINCH_TRIES = 2
        private const val DRAG_MS = 450L
        private const val DRAG_MIN_PX = 24f
        private const val FRAME_STEP_MS = 16L

        /** How long a tap is held at the end of a beat's first part, and the opened page after. */
        private const val HELD_MS = 300L
        private const val OPENED_MS = 600L

        // Design's January, B41, and the totals of its column and its row, which sampledoc
        // writes as formulas: agreed with the iOS app, so both films show the same sheet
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
