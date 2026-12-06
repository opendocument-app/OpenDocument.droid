package app.opendocument.droid.nonfree

import android.app.Activity
import android.widget.LinearLayout

/** The banner, in a build that links no ad sdk. */
class AdManager {

    fun initialize(
        activity: Activity,
        analyticsManager: AnalyticsManager,
        crashManager: CrashManager,
    ) {}

    fun setEnabled(enabled: Boolean) {}

    fun setAdContainer(adContainer: LinearLayout) {}

    val isConsentPending = false

    val askedThisLaunch = false

    fun setConsentListener(listener: () -> Unit) {}

    fun setPurchaseListener(listener: () -> Unit) {}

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
