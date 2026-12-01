package app.opendocument.droid.nonfree

import android.app.Activity
import android.content.Context
import app.opendocument.droid.background.BillingPreferences

class BillingManager {

    private var enabled = false

    private var adManager: AdManager? = null
    private var billingPreferences: BillingPreferences? = null
    private var playBilling: PlayBilling? = null

    private var onEntitlementChanged: ((Boolean, Boolean) -> Unit)? = null

    /** Whether removeAds ran in this session. The ads stay away until the next launch. */
    private var adsRemoved = false

    private val clock: () -> Long = System::currentTimeMillis
    private val trial = ProTrial(clock)

    /** Whether this build runs the trial at all. Off under instrumented tests. */
    private var trialOffered = true

    /** Read at launch and kept for the session, like an ended pass. */
    private var trialPhase = ProTrial.Phase.NONE

    /**
     * Fires when play reports what the preferences did not know: a purchase, a restore, or an ended
     * pass. [unlocked] says whether the pro features have just been unlocked, and [purchased]
     * whether that came from the purchase sheet rather than a restore.
     */
    fun setEntitlementListener(listener: (unlocked: Boolean, purchased: Boolean) -> Unit) {
        onEntitlementChanged = listener
    }

    fun initialize(context: Context, adManager: AdManager, crashManager: CrashManager) {
        this.adManager = adManager

        val preferences = BillingPreferences(context)
        billingPreferences = preferences

        // pro and foss both ship without ads, so both count as bought
        if (!Features.withAds) {
            preferences.setPurchased(true)
        }

        if (enabled && trialOffered) {
            trialPhase = startTrial(preferences)
        }

        // also without play: the last answer stands until play gives a new one
        Features.unlocked = isPro() || trialPhase == ProTrial.Phase.RUNNING

        if (!enabled) {
            adManager.showGoogleAds()
            return
        }

        when {
            isAdFree() -> removeAds(adManager)
            // no banner and no consent form until the user picks ads on the end screen
            holdsAds() -> Unit
            else -> adManager.showGoogleAds()
        }

        // asked at every launch, not only until something turns up: the flags live only on this
        // device, and a pass ends. the ads show until play answers
        playBilling =
            PlayBilling(context, crashManager) { entitlement, purchased ->
                crashManager.log("billing answered")

                apply(entitlement, purchased)
            }
        playBilling?.queryOwned()
    }

    /** Starts the trial at the first eligible launch, and reads where it stands. */
    private fun startTrial(preferences: BillingPreferences): ProTrial.Phase {
        if (isPro()) {
            preferences.setTrialSettled()
        }

        if (
            preferences.trialStartedAt() == null &&
                !preferences.isTrialSettled() &&
                ProTrial.isEligible(Features.withAds, isPro())
        ) {
            preferences.setTrialStartedAt(clock())
        }

        return trial.phase(preferences.trialStartedAt(), preferences.isTrialSettled())
    }

    private fun apply(entitlement: Entitlement, purchased: Boolean) {
        val preferences = billingPreferences ?: return
        val adManager = adManager ?: return

        val wasAdFree = isAdFree()
        val wasPro = isPro()

        // an old purchase is never taken back, as before; a pass is play's to report
        if (entitlement.adFree) {
            preferences.setPurchased(true)
        }
        if (entitlement.lifetimePro) {
            preferences.setLifetimePro(true)
        }
        preferences.setPass(entitlement.pass)

        // pro answers the end screen too, and a pass that lapses later brings today's ads back
        if (isPro()) {
            preferences.setTrialSettled()
        }

        if (!wasAdFree && isAdFree()) {
            removeAds(adManager)
        }

        // an ended pass takes effect at the next launch: the ads do not come back once removed,
        // and the open document keeps the editing scope it was rendered with
        val unlocked = !wasPro && isPro()
        if (unlocked) {
            Features.unlocked = true
        }

        if (wasAdFree != isAdFree() || wasPro != isPro()) {
            onEntitlementChanged?.invoke(unlocked, purchased)
        }
    }

    private fun removeAds(adManager: AdManager) {
        adsRemoved = true

        adManager.removeAds()

        // the trial asks google for nothing, the consent update included
        if (holdsAds()) {
            return
        }

        // no banner to gate, but withdrawal has to survive the purchase, and only an
        // update tells us whether the sdk wants a way back out
        adManager.updateConsentInfo()
    }

    /** No ads: an old purchase, the pass, or a build that has none, or billing is not available. */
    fun isAdFree(): Boolean {
        if (!enabled) {
            return true
        }

        val preferences = billingPreferences ?: return false

        return preferences.hasPurchased() || isPro()
    }

    /** Whether ads are on screen, or about to be: not after [isAdFree] was true in this session. */
    fun showsAds(): Boolean = !isAdFree() && !adsRemoved && !holdsAds()

    /** The trial, or its end screen unanswered: no banner and no call to google. */
    private fun holdsAds(): Boolean = trialPhase != ProTrial.Phase.NONE

    /** The trial's days left while it runs, rounded up; null otherwise or with pro. */
    fun trialDaysLeft(): Int? {
        if (trialPhase != ProTrial.Phase.RUNNING || isPro()) {
            return null
        }

        val startedAt = billingPreferences?.trialStartedAt() ?: return null

        return trial.daysLeft(startedAt)
    }

    /** Whether the start screen is due: the trial runs and the screen was never closed. */
    fun isTrialIntroDue(): Boolean =
        trialDaysLeft() != null && billingPreferences?.isTrialIntroShown() == false

    fun setTrialIntroShown() {
        billingPreferences?.setTrialIntroShown()
    }

    /** Whether the end screen is due: the trial is over and the user has not chosen yet. */
    fun isTrialEndDue(): Boolean = trialPhase == ProTrial.Phase.ENDED && !isPro()

    /**
     * The end screen's free answer: ads from now on. The consent form opens only where no answer is
     * on file, and the banner follows.
     */
    fun chooseAds() {
        settleTrial()

        val adManager = adManager ?: return
        if (!isAdFree()) {
            adManager.showGoogleAds()
        }
    }

    /** The end screen is answered, and the app is what the entitlement says from now on. */
    fun settleTrial() {
        billingPreferences?.setTrialSettled()

        trialPhase = ProTrial.Phase.NONE
    }

    /** The pro features bought in lite: the pass, or an old purchase for life. */
    fun isPro(): Boolean {
        val preferences = billingPreferences ?: return false

        return preferences.hasLifetimePro() || preferences.hasPass()
    }

    /** Whether lite can sell the pass here: play is available and the account does not hold it. */
    fun offersPass(): Boolean = enabled && Features.withAds && !isPro()

    /** See [PlayBilling.queryPassPrice]. Null without play. */
    fun queryPassPrice(callback: (String?) -> Unit) {
        playBilling?.queryPassPrice(callback) ?: callback(null)
    }

    /** See [PlayBilling.buyPass]. Without play, [onUnavailable] runs at once. */
    fun buyPass(activity: Activity, onUnavailable: () -> Unit) {
        playBilling?.buyPass(activity, onUnavailable) ?: onUnavailable()
    }

    fun destroy() {
        playBilling?.end()
        playBilling = null

        onEntitlementChanged = null
    }

    fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
    }

    fun setTrialOffered(offered: Boolean) {
        trialOffered = offered
    }
}
