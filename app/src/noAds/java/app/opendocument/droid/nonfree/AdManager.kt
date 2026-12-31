package app.opendocument.droid.nonfree

import android.app.Activity
import android.widget.LinearLayout

/** The banner, in a build that links no ad sdk. */
@Suppress("UNUSED_PARAMETER")
class AdManager(
    activity: Activity,
    adContainer: LinearLayout,
    analyticsManager: AnalyticsManager,
    crashManager: CrashManager,
    isAvailable: Boolean,
    onConsentSettled: () -> Unit,
    onPurchaseRequested: () -> Unit,
) {

    val isConsentPending = false

    val askedThisLaunch = false

    fun showGoogleAds() {}

    fun updateConsentInfo() {}

    fun refreshAds() {}

    fun onDocumentOpened() {}

    fun onDocumentClosed() {}

    fun showPrivacyOptions() {}

    fun pauseAds() {}

    fun resumeAds() {}

    fun removeAds() {}

    fun destroyAds() {}
}
