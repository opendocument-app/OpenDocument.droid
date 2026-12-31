package app.opendocument.droid.ui.support

import android.widget.LinearLayout
import app.opendocument.droid.R
import app.opendocument.droid.nonfree.AdManager
import app.opendocument.droid.nonfree.BillingManager
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.nonfree.PlayServices
import app.opendocument.droid.ui.SnackbarHelper
import app.opendocument.droid.ui.activity.MainActivity

/**
 * The ads in [adContainer] and what is for sale. [onChanged] hears what billing or consent decided,
 * and [onUnlocked] of a pass that was bought, or restored.
 */
class Store(
    private val activity: MainActivity,
    private val adContainer: LinearLayout,
    private val prompts: LaunchPrompts,
    private val onChanged: () -> Unit,
    private val onUnlocked: (isPurchased: Boolean) -> Unit,
) {

    private val analyticsManager = activity.analyticsManager
    private val crashManager = activity.crashManager

    private lateinit var adManager: AdManager
    private lateinit var billingManager: BillingManager

    lateinit var offers: SupportOffers
        private set

    /** Again after the play services dialog, whose result comes back as [playServicesRequest]. */
    fun open(playServicesRequest: Int) {
        // the first manager still owns a slot, and the first billing manager a connection
        if (::adManager.isInitialized) {
            adManager.destroyAds()
        }
        if (::billingManager.isInitialized) {
            prompts.close()
            billingManager.destroy()
        }

        // the ad and consent sdks are the only thing left that needs play services on the device,
        // and a flavor without them never asks - the dialog would offer a fix for nothing
        val adsAvailable =
            Features.withAds && PlayServices.isAvailableOrOffersFix(activity, playServicesRequest)

        // first: what the ads ask to show reaches the trial's screens
        billingManager = BillingManager()
        billingManager.setEnabled(adsAvailable)
        offers = SupportOffers(activity, analyticsManager, crashManager, billingManager)
        val trialScreens =
            TrialScreens(
                activity,
                analyticsManager,
                billingManager,
                offers,
                onAdsChosen = { prompts.onAdsChosen() },
                onAnswered = onChanged,
            )

        adManager = AdManager()
        prompts.follow(adManager, trialScreens)
        openAds(adsAvailable && !Features.adsOff)
        openBilling(trialScreens)

        if (billingManager.startedTrial()) {
            analyticsManager.report("trial_started")
        }
    }

    private fun openAds(isEnabled: Boolean) {
        adManager.setEnabled(isEnabled)
        adManager.setAdContainer(adContainer)
        // the landing screen is drawn long before the consent update comes back, and the privacy
        // options row only exists once it has
        adManager.setConsentListener {
            onChanged()

            prompts.onConsentSettled()
        }
        adManager.setPurchaseListener { offers.offerPass(null) }
        adManager.initialize(activity, analyticsManager, crashManager)
    }

    private fun openBilling(trialScreens: TrialScreens) {
        // the support row goes once play reports a purchase
        billingManager.setEntitlementListener { unlocked, purchased ->
            onChanged()

            if (unlocked) {
                onUnlocked(purchased)
            }
        }
        // the intro waits for play, and goes again if play says pro is held
        billingManager.setTrialListener {
            if (billingManager.isPro()) {
                trialScreens.dismiss()
            }

            onChanged()

            prompts.showScreenIfDue()
        }
        billingManager.initialize(activity, adManager, crashManager)
    }

    /** Offers the pass that takes the ads away. */
    fun offerNoAds() {
        // an ended pass brings the ads back only at the next launch, and so does this offer
        if (!billingManager.showsAds()) {
            return
        }

        analyticsManager.report("present_offer")
        SnackbarHelper.show(
            activity,
            R.string.crouton_pass,
            SnackbarHelper.Action {
                analyticsManager.report("present_offer_clicked")

                offers.offerPass(null)
            },
            isIndefinite = true,
        )
    }

    /** Reads the trial's phase again, never under an open document; the counters follow. */
    fun recheckTrial() {
        billingManager.recheckTrial()
        onChanged()
    }

    /** Only from a tap - the sdk preloads the form for exactly this. */
    fun showPrivacyOptions() = adManager.showPrivacyOptions()

    fun onDocumentOpened() = adManager.onDocumentOpened()

    fun onDocumentClosed() = adManager.onDocumentClosed()

    /** The banner's size follows the orientation; the consent flow behind it does not. */
    fun onConfigurationChanged() = adManager.refreshAds()

    fun pause() = adManager.pauseAds()

    fun resume() = adManager.resumeAds()

    fun close() {
        adManager.destroyAds()
        billingManager.destroy()
    }
}
