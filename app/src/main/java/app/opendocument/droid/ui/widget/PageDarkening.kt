package app.opendocument.droid.ui.widget

import android.content.res.Configuration
import android.os.Build
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

/** Whether [page] is shown dark: only where it is allowed, and nothing holds it light. */
class PageDarkening(private val page: WebView) {

    /** What the document's kind allows, whether or not something holds the page light. */
    var isAllowed = false
        set(value) {
            field = value
            apply()
        }

    /** An audience sees the slides as they were made. */
    var isPresenting = false
        set(value) {
            field = value
            apply()
        }

    /**
     * How many print jobs are still reading the page. Counted rather than a flag: the framework
     * keeps reading well after `print()` returns, so a second job can start while the first is
     * still spooling, and the page may only darken again once the last of them is done.
     */
    private var suspensions = 0

    private val darkens: Boolean
        get() = isAllowed && suspensions == 0 && !isPresenting

    /** Holds the page light. Every call has to be matched by a [resume]. */
    fun suspend() {
        suspensions++
        apply()
    }

    fun resume() {
        if (suspensions > 0) {
            suspensions--
        }
        apply()
    }

    @Suppress("DEPRECATION") // setForceDarkAllowed and setForceDark are the pre-webkit-1.6 api
    private fun apply() {
        val darken = darkens
        val settings = page.settings

        applyColorScheme()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            page.isForceDarkAllowed = darken
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, darken)
        } else if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            // invert rather than stand aside for the page's own dark theme, which is the default.
            // Every page carries one now, but a webview old enough for this branch answers
            // prefers-color-scheme by the system alone, so standing aside leaves the page light
            if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK_STRATEGY)) {
                WebSettingsCompat.setForceDarkStrategy(
                    settings,
                    WebSettingsCompat.DARK_STRATEGY_USER_AGENT_DARKENING_ONLY,
                )
            }

            // ON rather than AUTO on the pre-webkit-1.6 api: AUTO is the platform's smart dark,
            // which an app declaring a dark theme is deliberately left out of, so it never fires
            // here. Asking the app whether it is in night mode is what AUTO cannot do for us
            WebSettingsCompat.setForceDark(
                settings,
                if (darken && isInNightMode()) WebSettingsCompat.FORCE_DARK_ON
                else WebSettingsCompat.FORCE_DARK_OFF,
            )
        }
    }

    /**
     * The core's own dark rules sit behind prefers-color-scheme, which the webview answers with the
     * app's theme whatever darkening allows, so a document kept light has to be told.
     */
    fun applyColorScheme() {
        val scheme = if (darkens) "null" else "'light'"
        page.evaluateJavascript(
            "window.odr && odr.setColorScheme && odr.setColorScheme($scheme)",
            null,
        )
    }

    private fun isInNightMode() =
        page.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
}
