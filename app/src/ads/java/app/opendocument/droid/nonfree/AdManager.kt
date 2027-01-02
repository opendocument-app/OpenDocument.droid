package app.opendocument.droid.nonfree

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.LinearLayout
import androidx.core.content.edit
import androidx.core.view.isVisible
import app.opendocument.droid.settings.AppPreferences
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import com.google.android.ump.ConsentInformation

/**
 * The ad slot of the lite flavor: google's banner behind the consent [AdConsent] asks for, and the
 * [HouseAd] that stands in for it. [onConsentSettled] hears when the consent may have changed, and
 * [onPurchaseRequested] of a tap on the house ad.
 */
class AdManager(
    private val activity: Activity,
    private val adContainer: LinearLayout,
    private val analyticsManager: AnalyticsManager,
    private val crashManager: CrashManager,
    private val isAvailable: Boolean,
    onConsentSettled: () -> Unit,
    private val onPurchaseRequested: () -> Unit,
) {

    /** Until the ads are bought away, which leaves the consent to be changed. */
    private var enabled = isAvailable

    /**
     * Whether the ads sdk was started. Not before the first consent update: the trial asks none.
     */
    private var sdkStarted = false

    private val consent =
        AdConsent(
            activity,
            crashManager,
            onSettled = {
                countDocumentIfReady()
                onConsentSettled()
                showAdaptiveBanner()
            },
            onOptionsClosed = onConsentSettled,
        )

    val isConsentPending: Boolean
        get() = consent.isPending

    val askedThisLaunch: Boolean
        get() = consent.askedThisLaunch

    private var adView: AdView? = null

    /** In the container beside [adView]; only ever one of the two is shown. */
    private var houseAd: HouseAd? = null

    /** The width the banner was last asked at: a change back to it needs no new request. */
    private var requestedWidth = 0

    /** Whether a banner has ever filled. A refresh that does not keeps the ad already on screen. */
    private var hasAd = false

    private var paused = false

    private val retries = Handler(Looper.getMainLooper())

    /** Ends the house ad's turn, see [onDocumentOpened]. */
    private val houseTurns = Handler(Looper.getMainLooper())

    private val houseTurn = HouseAdTurn(SystemClock::elapsedRealtime)

    /**
     * The first request after the turn, for a new banner: [AdListener.onAdLoaded] shows it, and a
     * failure keeps the house ad up and retries as usual.
     */
    private val houseTurnEnd = Runnable {
        houseTurn.end()

        if (!enabled || activity.isGone) {
            return@Runnable
        }

        retries.removeCallbacksAndMessages(null)
        retryDelay = FIRST_RETRY_DELAY_MS

        // the banner that was up before the turn is not shown again: a new one is asked for
        requestedWidth = 0
        showAdaptiveBanner()
    }

    /**
     * How long the next retry waits: doubling from [FIRST_RETRY_DELAY_MS] up to the unit's rate.
     */
    private var retryDelay = FIRST_RETRY_DELAY_MS

    /**
     * Reschedules itself before it asks, so a request that never comes back cannot end the chain -
     * which would leave the slot exactly as silent as the bug this replaces.
     */
    private val retry = Runnable {
        val adView = this.adView

        if (enabled && !paused && !houseTurn.isRunning && adView != null && !activity.isGone) {
            retryDelay = (retryDelay * 2).coerceAtMost(RETRY_DELAY_MS)

            scheduleRetry()

            adView.loadAd(AdRequest.Builder().build())
        }
    }

    /** Fresh documents opened with the banner up. On disk, for a turn that spans launches. */
    private var documentsOnAds: Int
        get() = AppPreferences.of(activity).getInt(PREF_DOCUMENTS_ON_ADS, 0)
        set(value) {
            AppPreferences.of(activity).edit { putInt(PREF_DOCUMENTS_ON_ADS, value) }
        }

    private fun startSdk() {
        if (sdkStarted) {
            return
        }
        sdkStarted = true

        try {
            MobileAds.initialize(activity)
        } catch (e: Throwable) {
            // java.lang.VerifyError: com/google/android/gms/ads/internal/ClientApi
            crashManager.log(e)

            enabled = false
        }

        val configuration =
            RequestConfiguration.Builder().setTestDeviceIds(listOf(TEST_DEVICE_ID)).build()
        MobileAds.setRequestConfiguration(configuration)
    }

    /**
     * Counts a fresh document opened where consent lets a banner be asked for. Every
     * [HouseAdTurn.EVERY]th one starts with the house ad, and google is first asked once one
     * banner's time has passed - as OpenDocument.ios does.
     */
    fun onDocumentOpened() {
        houseTurn.documentShown()
        countDocumentIfReady()
    }

    fun onDocumentClosed() {
        houseTurn.documentClosed()
        // Unlike iOS, the banner outlives the reader. Do not carry the fifth document's turn
        // into the next document or onto the landing screen.
        if (houseTurn.isRunning) {
            houseTurns.removeCallbacks(houseTurnEnd)
            houseTurnEnd.run()
        }
    }

    private fun countDocumentIfReady() {
        if (!enabled || activity.isGone || !houseTurn.takeDocument(consent.hasDecision, paused)) {
            return
        }

        val opened = documentsOnAds + 1
        documentsOnAds = opened

        if (!houseTurn.documentOpened(opened)) {
            return
        }

        retries.removeCallbacksAndMessages(null)

        showHouseAd()

        houseTurns.removeCallbacks(houseTurnEnd)
        houseTurns.postDelayed(houseTurnEnd, HouseAdTurn.LENGTH_MILLIS)
    }

    /** Swaps the slot between the two views already in it. */
    private fun show(view: View) {
        if (!enabled) {
            return
        }

        adView?.isVisible = view === adView
        houseAd?.view?.isVisible = view === houseAd?.view

        adContainer.isVisible = true
    }

    private fun showHouseAd() {
        val houseAd = houseAd ?: return
        if (!enabled || houseAd.view.isVisible) {
            return
        }

        houseAd.onShown()
        show(houseAd.view)
    }

    /**
     * Runs the consent flow, once per launch, and loads a banner whatever it decides.
     *
     * [ConsentInformation.canRequestAds] is deliberately not a gate, unlike in google's sample: a
     * refusal still emits a tc string google picks limited ads from, and not asking is the only way
     * to lose those. Nor are the two errors, neither of which is a refusal. [AdConsent.hasDecision]
     * is the gate.
     */
    fun showGoogleAds() {
        if (!enabled) {
            return
        }

        requestConsent(showsForm = true)
    }

    /**
     * The update on its own, no form and no banner, so a tap on ad privacy settings has its answer.
     * Ad removal leads here, since [showGoogleAds] never runs once ads are gone.
     */
    fun updateConsentInfo() {
        requestConsent(showsForm = false)
    }

    private fun requestConsent(showsForm: Boolean) {
        if (!isAvailable || activity.isGone) {
            return
        }

        startSdk()
        consent.request(showsForm)
    }

    fun showPrivacyOptions() = consent.showPrivacyOptions()

    /** Rebuilds the banner for a new size. A rotation cannot change what consent decided. */
    fun refreshAds() {
        if (!enabled || !consent.isSettled) {
            return
        }

        activity.runOnUiThread { showAdaptiveBanner() }
    }

    // https://developers.google.com/admob/android/banner/adaptive
    // the anchored adaptive size is deprecated in favour of the inline one, which sizes the
    // banner differently - a change to make on its own rather than in passing
    @Suppress("DEPRECATION")
    private fun showAdaptiveBanner() {
        if (!enabled || activity.isGone) {
            return
        }

        // WindowManager.getDefaultDisplay() is deprecated and its replacement needs API
        // 30; the resources' metrics carry the same width and density.
        val metrics = activity.resources.displayMetrics
        val adWidth = (metrics.widthPixels / metrics.density).toInt()
        if (adWidth <= 0) {
            return
        }

        val adSize = AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(activity, adWidth)

        // both live in the container for as long as the activity does, and take turns being shown.
        // the banner staying in the hierarchy is the point: the ad unit refreshes itself, but only
        // for a banner that is on screen, so one that is torn out never gets asked for again
        val houseAd = houseAd ?: addHouseAd().also { houseAd = it }
        houseAd.layOut(adWidth, adSize.getHeightInPixels(activity))

        if (!consent.hasDecision || houseTurn.isRunning) {
            showHouseAd()

            return
        }

        // an anchored banner keeps the size it was asked at, so a real width change needs a new
        // one - but a keyboard opening, or a rotation back, does not
        val previous = this.adView
        if (previous != null && adWidth == requestedWidth) {
            return
        }
        requestedWidth = adWidth

        // AdView.setAdSize throws once the view has a size, so a width change replaces the banner
        // rather than resizing it, and the ad that was up goes with it
        if (previous != null) {
            destroyAdView()
            adContainer.removeView(previous)
            hasAd = false
        }

        val adView = addAdView().also { this.adView = it }

        adView.setAdSize(adSize)

        retries.removeCallbacksAndMessages(null)
        retryDelay = FIRST_RETRY_DELAY_MS

        adView.loadAd(AdRequest.Builder().build())
    }

    private fun addHouseAd(): HouseAd {
        val houseAd =
            HouseAd(activity, adContainer, analyticsManager, crashManager, onPurchaseRequested)
        houseAd.view.isVisible = false
        adContainer.addView(houseAd.view)

        return houseAd
    }

    private fun addAdView(): AdView {
        val adView = AdView(activity)

        adView.adUnitId = AD_UNIT_ID
        adView.isVisible = false
        adView.adListener =
            object : AdListener() {
                override fun onAdLoaded() {
                    retries.removeCallbacksAndMessages(null)
                    retryDelay = FIRST_RETRY_DELAY_MS
                    hasAd = true

                    // one asked for before the turn waits for its end, which asks anew
                    if (houseTurn.isRunning) {
                        return
                    }

                    show(adView)
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    // limited ads fill far less often - the common case for a refusal
                    crashManager.log("ad failed to load: " + error.code + "/" + error.message)

                    // a refresh that did not fill leaves the ad it already has up, and the sdk
                    // keeps refreshing it; only an empty slot needs the house ad and our own
                    // asking. the turn's end asks anyway
                    if (hasAd || houseTurn.isRunning) {
                        return
                    }

                    showHouseAd()
                    scheduleRetry()
                }
            }

        adContainer.addView(
            adView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT,
            ),
        )

        return adView
    }

    /**
     * Asks again for a slot that did not fill. The ad unit refreshes itself every 60 seconds, but
     * only while its banner is on screen - and a banner the house ad is standing in for is not, so
     * without this one refusal ends the session's advertising.
     *
     * A failure served nothing, so no impression's refresh rate is being protected and the first
     * ask can come long before a minute is up - which is what a reader who opens one document and
     * leaves needs. Each further one doubles up to the rate the unit is set to, so a session that
     * is never going to fill settles on what the sdk itself would have done.
     */
    private fun scheduleRetry() {
        retries.removeCallbacksAndMessages(null)
        retries.postDelayed(retry, retryDelay)
    }

    /** Stops the banner with the activity: the sdk's own refresh does not know it went away. */
    fun pauseAds() {
        paused = true

        retries.removeCallbacksAndMessages(null)

        // the turn waits for the activity, and ends no sooner than a minute on screen
        houseTurns.removeCallbacksAndMessages(null)
        houseTurn.pause()

        adView?.pause()
    }

    fun resumeAds() {
        paused = false

        houseTurn.resume()?.let { houseTurns.postDelayed(houseTurnEnd, it) }

        adView?.resume()
        countDocumentIfReady()

        // a slot that came back still empty gets asked for again; a filled one is the sdk's
        if (enabled && !hasAd && !houseTurn.isRunning && adView != null && !activity.isGone) {
            scheduleRetry()
        }
    }

    /** Not gated on [enabled]: billing calls it once the user has paid. */
    fun removeAds() {
        enabled = false

        destroyAds()

        activity.runOnUiThread { adContainer.isVisible = false }
    }

    fun destroyAds() {
        retries.removeCallbacksAndMessages(null)
        houseTurns.removeCallbacksAndMessages(null)
        houseTurn.end()

        destroyAdView()

        adView = null
        houseAd = null
        hasAd = false
        requestedWidth = 0

        adContainer.removeAllViews()
    }

    private fun destroyAdView() {
        try {
            // has thrown out of the ad sdk's own focus handling for some users
            adView?.destroy()
        } catch (e: Exception) {
            crashManager.log(e)
        }
    }

    private companion object {
        const val AD_UNIT_ID = "ca-app-pub-8161473686436957/5931994762"

        const val TEST_DEVICE_ID = "46C05048B04145D0724C1ADA7FC17619"

        const val PREF_DOCUMENTS_ON_ADS = "house_ad_documents"

        // 10s, 20s, 40s, then the 60s the unit refreshes at. Not shorter: the sdk throttles a
        // burst of failed requests itself.
        const val FIRST_RETRY_DELAY_MS = 10_000L
        const val RETRY_DELAY_MS = 60_000L
    }
}
