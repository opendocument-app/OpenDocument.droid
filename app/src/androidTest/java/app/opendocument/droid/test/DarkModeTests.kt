@file:Suppress("DEPRECATION")

package app.opendocument.droid.test

import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.appcompat.app.AppCompatDelegate
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.opendocument.droid.R
import app.opendocument.droid.settings.DocumentDarkening
import app.opendocument.droid.settings.NightModeSetting
import app.opendocument.droid.ui.activity.MainActivity
import app.opendocument.droid.ui.widget.DocumentAction
import app.opendocument.droid.ui.widget.PageView
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert
import org.junit.Assume
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The document follows the app into night mode where it reads better for it, and the switches over
 * it are what say otherwise.
 *
 * A webview darkens a page algorithmically and only while the app theme reports itself dark, so
 * every test here puts the app in night mode first - in day mode nothing below would fail.
 * [theSwitchDarkensADayModeApp] is the exception, and undoes it.
 */
@LargeTest
@RunWith(AndroidJUnit4::class)
class DarkModeTests {

    @get:Rule
    val mainActivityActivityTestRule = ActivityTestRule(MainActivity::class.java, false, false)

    @Before
    fun enterNightMode() {
        setNightMode(AppCompatDelegate.MODE_NIGHT_YES)
    }

    @After
    fun leaveNightMode() {
        setNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)

        // both switches keep their answer on disk, where the next test would find it
        NightModeSetting.setNight(context, systemIsNight())

        for (kind in DocumentDarkening.Kind.entries) {
            DocumentDarkening.clear(context, kind)
        }

        // switching night mode recreates the activity, leaving one behind the rule knows nothing
        // of - and it would still be up when the next test launches its own
        val resumed = resumedMainActivity()
        if (resumed != null && resumed !== mainActivityActivityTestRule.activity) {
            onMain { resumed.finish() }
        }
    }

    @Test
    fun aDocumentIsDarkened() {
        assertDarkened(openPageView("test.odt"))
    }

    /**
     * A pdf does not: a scanned page inverts into something nobody wrote. See [DocumentDarkening].
     */
    @Test
    fun aPdfIsNotDarkened() {
        val pageView = openPageView("dummy.pdf")

        Assert.assertFalse("the pdf was allowed to darken", pageView.isDarkeningAllowed)
        assertNotDarkened(pageView)
    }

    /** Beside the document, where the switch is at hand while the overview is open. */
    @Test
    fun theOverviewFollowsTheDocumentSwitch() {
        openPageView("style-various-1.pptx")
        val activity = mainActivityActivityTestRule.activity
        Assume.assumeTrue(activity.isWide)
        onMain { activity.onDocumentAction(DocumentAction.OVERVIEW) }
        Assert.assertTrue("the slides should be dark", waitFor(30000) { showsSlides(dark = true) })

        onMain { activity.onDocumentAction(DocumentAction.DOCUMENT_DARKENING) }

        Assert.assertTrue("and turn light", waitFor(30000) { showsSlides(dark = false) })
    }

    private fun showsSlides(dark: Boolean): Boolean {
        var shows = false
        onMain {
            val list =
                mainActivityActivityTestRule.activity.findViewById<RecyclerView>(
                    R.id.page_overview_list
                )
            // the first four, as others of this file have a background of their own
            shows =
                (0 until 4).all { index ->
                    val sheet =
                        list
                            .findViewHolderForAdapterPosition(index)
                            ?.itemView
                            ?.findViewById<View>(R.id.page_tile_sheet)
                    sheet != null && sheet.width > 0 && isDark(sheet) == dark
                }
        }

        return shows
    }

    private fun isDark(view: View): Boolean {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        return Color.luminance(bitmap.getPixel(view.width / 2, view.height * 9 / 10)) < 0.5f
    }

    /** What the button says is kept for every document of that kind, not for the file it was on. */
    @Test
    fun theDocumentSwitchIsRememberedForTheKind() {
        // after openPageView, which is what launches it
        val pageView = openPageView("dummy.pdf")
        val activity = mainActivityActivityTestRule.activity

        Assert.assertFalse("the pdf started out darkened", pageView.isDarkeningAllowed)

        onMain { activity.onDocumentAction(DocumentAction.DOCUMENT_DARKENING) }

        // no reload: darkening is a webview setting, not something the page was translated with
        assertDarkened(pageView)

        assertDarkened(reopenPageView(activity, "dummy.pdf"))
    }

    /** What is drawn, not only the flag: a webview ignoring the setting passes the flag check. */
    @Test
    fun theDrawnPageIsDark() {
        Assume.assumeTrue(
            "this webview cannot darken a page - nothing the app sets could reach it. " +
                "${darkeningDiagnosis()}",
            canDarken(),
        )

        openPageView("test.odt")

        // the darkening lands while compositing, which the load callback does not wait for, and
        // an emulator painting through swiftshader has taken longer than the 30s the loads get.
        // the last reading is kept for the message: an argument is evaluated before the call it
        // is an argument to, so measuring it there would report the screen before the wait
        var luminance = WHITE
        val darkened = waitFor(60000) { meanLuminance().also { luminance = it } < DARK_LUMINANCE }

        Assert.assertTrue(
            "the page stayed light - mean luminance $luminance; ${darkeningDiagnosis()}" +
                keptScreenshot(darkened, "theDrawnPageIsDark"),
            darkened,
        )
    }

    /**
     * Kept light, a document draws light in a dark app. The core's dark rules answer
     * prefers-color-scheme, which the webview takes from the app's theme, so turning algorithmic
     * darkening off alone left the page dark.
     */
    @Test
    fun aDocumentKeptLightIsDrawnLight() {
        openPageView("test.odt")

        onMain {
            mainActivityActivityTestRule.activity.onDocumentAction(
                DocumentAction.DOCUMENT_DARKENING
            )
        }

        // 60s and the last reading kept, for the reason theDrawnPageIsDark gives
        var luminance = 0
        val light = waitFor(60000) { meanLuminance().also { luminance = it } >= DARK_LUMINANCE }

        Assert.assertTrue(
            "the page stayed dark - mean luminance $luminance" +
                keptScreenshot(light, "aDocumentKeptLightIsDrawnLight"),
            light,
        )
    }

    /**
     * The switch over the document, for a phone that stays in day mode all night - the only test
     * here that starts in day mode, since that is what it switches out of.
     */
    @Test
    fun theSwitchDarkensADayModeApp() {
        Assume.assumeTrue(
            "this webview cannot darken a page - nothing the app sets could reach it. " +
                "${darkeningDiagnosis()}",
            canDarken(),
        )
        Assume.assumeFalse(
            "the device itself is in night mode - there is no day mode to switch out of",
            systemIsNight(),
        )

        // the switch is the only thing that should be putting this app in night mode
        setNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)

        openPageView("test.odt")

        onMain {
            mainActivityActivityTestRule.activity.onDocumentAction(DocumentAction.NIGHT_MODE)
        }

        // 60s and the last reading kept, for the reason theDrawnPageIsDark gives - and an
        // activity recreation happens before it
        var luminance = WHITE
        val darkened = waitFor(60000) { meanLuminance().also { luminance = it } < DARK_LUMINANCE }

        Assert.assertTrue(
            "the page stayed light - mean luminance $luminance; ${darkeningDiagnosis()}" +
                keptScreenshot(darkened, "theSwitchDarkensADayModeApp"),
            darkened,
        )
        Assert.assertEquals(
            "the switch was not remembered",
            AppCompatDelegate.MODE_NIGHT_YES,
            NightModeSetting.mode(context),
        )
    }

    /** Printing holds the page light, and only the last job still reading it gives it back. */
    @Test
    fun printingGivesTheDarkeningBack() {
        val pageView = openPageView("test.odt")

        fun prepareJob(): () -> Unit {
            val finish = AtomicReference<() -> Unit>()
            onMain {
                pageView.preparePrint { finish.set(it) }
                // A second tap while waiting must not take another hold on the page.
                pageView.preparePrint { Assert.fail("duplicate print") }
            }
            Assert.assertTrue("print not ready", waitFor(35000) { finish.get() != null })
            return finish.get()
        }

        val first = prepareJob()
        val second = prepareJob()
        assertNotDarkened(pageView)

        onMain(first)
        assertNotDarkened(pageView)

        onMain(second)
        assertDarkened(pageView)
    }

    private fun assertDarkened(pageView: PageView) {
        Assert.assertTrue("the page was not allowed to darken", pageView.isDarkeningAllowed)

        val darkening = darkeningSetting(pageView) ?: return

        Assert.assertTrue("the webview was not told to darken the page", darkening)
    }

    private fun assertNotDarkened(pageView: PageView) {
        val darkening = darkeningSetting(pageView) ?: return

        Assert.assertFalse("the webview was still told to darken the page", darkening)
    }

    /**
     * What the webview was actually given, or null where it has neither api to ask - an old webview
     * cannot darken a page whatever the app asks of it.
     */
    private fun darkeningSetting(pageView: PageView): Boolean? {
        val darkening = AtomicReference<Boolean?>(null)

        onMain {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
                darkening.set(WebSettingsCompat.isAlgorithmicDarkeningAllowed(pageView.settings))
            } else if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
                darkening.set(
                    WebSettingsCompat.getForceDark(pageView.settings) !=
                        WebSettingsCompat.FORCE_DARK_OFF
                )
            }
        }

        return darkening.get()
    }

    /**
     * What the webview is and what it was given, for a failure message: these fail on one api level
     * at a time, and "the page stayed light" does not say which darkening api was even in play.
     */
    private fun darkeningDiagnosis(): String {
        val algorithmic = WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)
        val force = WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)

        val webView =
            try {
                WebViewCompat.getCurrentWebViewPackage(context)?.versionName ?: "none"
            } catch (t: Throwable) {
                "unknown (${t.javaClass.simpleName})"
            }

        val pageView = resumedMainActivity()?.findDocumentFragment()?.pageView

        return "webview $webView, algorithmicDarkening=$algorithmic, forceDark=$force, " +
            "night=${NightModeSetting.isNight(context)}, " +
            "allowed=${pageView?.isDarkeningAllowed}, setting=${pageView?.let(::darkeningSetting)}"
    }

    /**
     * Whether this webview can darken a page at all, which is not the same as its saying it can.
     *
     * The api 29 image ships webview 74, which reports `FORCE_DARK` supported, hands the setting
     * straight back and draws the page as light as it was - force dark only arrived in 76. What the
     * app does is still asserted through [darkeningSetting]; only the two tests that read pixels
     * skip. An unreadable version counts as capable: a skip taken by mistake is coverage lost.
     */
    private fun canDarken() =
        WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING) ||
            (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK) &&
                webViewMajorVersion() >= FORCE_DARK_MIN_WEBVIEW)

    private fun webViewMajorVersion(): Int =
        try {
            WebViewCompat.getCurrentWebViewPackage(context)
                ?.versionName
                ?.substringBefore('.')
                ?.toIntOrNull() ?: Int.MAX_VALUE
        } catch (t: Throwable) {
            Int.MAX_VALUE
        }

    /**
     * What the middle of the screen draws, averaged - 0 is black and 255 white.
     *
     * A screenshot rather than `pageView.draw()`: the WebView renders on the compositor, so drawing
     * it into a bitmap of our own hands back an empty layer whatever the page looks like. The
     * middle, so the bars and the buttons over the page do not count towards the answer.
     */
    private fun meanLuminance(): Int {
        val screen = instrumentation.uiAutomation.takeScreenshot() ?: return WHITE

        val left = screen.width / 4
        val right = screen.width * 3 / 4
        val top = screen.height / 3
        val bottom = screen.height * 2 / 3

        var total = 0L
        var counted = 0
        // a sample, not every pixel: this is polled, and the answer is an average anyway
        for (x in left until right step SAMPLE_STEP) {
            for (y in top until bottom step SAMPLE_STEP) {
                val pixel = screen.getPixel(x, y)
                total += ((pixel shr 16 and 0xff) + (pixel shr 8 and 0xff) + (pixel and 0xff)) / 3
                counted++
            }
        }
        screen.recycle()

        return if (counted == 0) WHITE else (total / counted).toInt()
    }

    /**
     * The screen a failed reading was taken off, written where gradle collects it: a mean luminance
     * cannot tell a page that drew light from one that never drew.
     *
     * `additionalTestOutputDir` is gradle's own, copied back before the apks go - see
     * `ScreenshotTests`. A run started by hand is given none.
     */
    private fun keptScreenshot(darkened: Boolean, name: String): String {
        if (darkened) {
            return ""
        }

        val given =
            InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
                ?: return "; no additionalTestOutputDir to write the screen to"

        return try {
            val directory = File(given, "dark-mode").apply { mkdirs() }
            val target = File(directory, "$name.png")

            val screen =
                instrumentation.uiAutomation.takeScreenshot()
                    ?: return "; the screen could not be photographed either"

            FileOutputStream(target).use { screen.compress(Bitmap.CompressFormat.PNG, 100, it) }
            screen.recycle()

            "; the screen is in ${target.name}"
        } catch (e: IOException) {
            "; the screen could not be written: $e"
        }
    }

    private fun openPageView(name: String): PageView {
        // the activity first: a freshly installed app has never run, so its cache directory -
        // where the document has to be for the app's own FileProvider to hand it back - is only
        // there once the app process has started
        val activity = mainActivityActivityTestRule.launchActivity(null)

        return checkNotNull(activity.show(darkCopyOf(name)).pageView) { "no page view" }
    }

    private fun darkCopyOf(name: String) = extract(name, "dark-mode-$name")

    /** The same file again in the activity already up: a page view that was told nothing yet. */
    private fun reopenPageView(activity: MainActivity, name: String): PageView {
        val fragment = checkNotNull(activity.findDocumentFragment()) { "no document fragment" }
        val before = fragment.lastDocument

        val uri = uriOf(darkCopyOf(name))
        onMain { activity.loadUri(uri) }

        // not the uri, which is the one it already had: what says this load landed is a document
        // that is not the one from the load before
        Assert.assertTrue(
            "$name never loaded again",
            waitForOnMainThread(30000) {
                fragment.lastDocument != null && fragment.lastDocument !== before
            },
        )

        return checkNotNull(fragment.pageView) { "no page view" }
    }

    /** [waitFor], never answered from the middle of what the main thread is doing to the page. */
    private fun waitForOnMainThread(timeoutMs: Long, condition: () -> Boolean): Boolean =
        waitFor(timeoutMs) {
            var holds = false
            onMain { holds = condition() }
            holds
        }

    private fun setNightMode(mode: Int) {
        onMain { AppCompatDelegate.setDefaultNightMode(mode) }
    }

    /** The device's own answer, which an activity carrying a local mode no longer gives. */
    private fun systemIsNight(): Boolean =
        Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES

    private companion object {
        /** Force dark landed in this one; 74, which api 29 ships, takes the setting and lies. */
        private const val FORCE_DARK_MIN_WEBVIEW = 76

        /** Below this the page is dark rather than the white a document is authored on. */
        private const val DARK_LUMINANCE = 128

        private const val WHITE = 255

        private const val SAMPLE_STEP = 8
    }
}
