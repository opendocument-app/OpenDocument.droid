package app.opendocument.droid.nonfree

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import app.opendocument.droid.background.BillingPreferences

class BillingManager {

    private var enabled = false

    private var adManager: AdManager? = null
    private var billingPreferences: BillingPreferences? = null
    private var playBilling: PlayBilling? = null

    private var onEntitlementChanged: ((Boolean, Boolean) -> Unit)? = null

    /** Whether removeAds ran in this session. The ads stay away until the next launch. */
    private var adsRemoved = false

    private val trial = ProTrial(System::currentTimeMillis)

    /** Whether this build runs the trial at all. Off under instrumented tests. */
    private var trialOffered = true

    /** Read at launch, its phase kept for the session like an ended pass. Null without a trial. */
    private var trialState: ProTrial.State? = null

    private var onTrialChanged: (() -> Unit)? = null

    private val billingTimeout = Handler(Looper.getMainLooper())

    /** Fires when the trial's screens may have become due or gone: play answered, or took long. */
    fun setTrialListener(listener: () -> Unit) {
        onTrialChanged = listener
    }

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
            val state = trial.atLaunch(preferences.trial(), Features.withAds, isPro(), isAdFree())
            preferences.setTrial(state.stored)
            trialState = state

            // the intro waits for play, but not for ever
            billingTimeout.postDelayed(
                {
                    updateTrial { it.billingTimedOut() }
                },
                BILLING_TIMEOUT_MILLIS,
            )
        }

        // also without play: the last answer stands until play gives a new one
        Features.unlocked = trialState?.unlocked ?: isPro()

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
            PlayBilling(
                context,
                crashManager,
                { entitlement, purchased, passPending ->
                    crashManager.log("billing answered")

                    apply(entitlement, purchased, passPending)
                },
                { endPurchase() },
            )
        playBilling?.queryOwned()
    }

    /** Whether this launch started the trial. */
    fun startedTrial(): Boolean = trialState?.startedNow == true

    /**
     * Reads the trial's phase again, for a process that outlived the trial's end. Only where no
     * document is open, so no tool is taken away mid-edit.
     */
    fun recheckTrial() {
        val state = trialState ?: return
        val next = trial.recheck(state)
        if (next == state) {
            return
        }

        if (next.phase != state.phase) {
            Features.unlocked = isPro() || next.phase == ProTrial.Phase.RUNNING
        }

        // The caller is opening or closing a document. It presents any due screen once that
        // transition finishes, rather than from a synchronous listener here.
        updateTrial(notifying = false) { next }
    }

    private fun updateTrial(notifying: Boolean = true, change: (ProTrial.State) -> ProTrial.State) {
        val state = trialState ?: return
        val next = change(state)

        trialState = next
        billingPreferences?.setTrial(next.stored)

        if (notifying) {
            onTrialChanged?.invoke()
        }
    }

    private fun apply(entitlement: Entitlement, purchased: Boolean, passPending: Boolean) {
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

        // pro answers the end screen too, and a pass that lapses later brings today's ads back
        billingTimeout.removeCallbacksAndMessages(null)
        updateTrial { it.billingAnswered(isPro(), isAdFree(), passPending) }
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
    private fun holdsAds(): Boolean = trialState?.adsHeld == true

    /** The trial's days left while it runs, rounded up; null otherwise or with pro. */
    fun trialDaysLeft(): Int? {
        val state = trialState ?: return null
        if (state.phase != ProTrial.Phase.RUNNING || isPro()) {
            return null
        }

        return state.stored.startedAt?.let { trial.daysLeft(it) }
    }

    /** Whether the start screen is due: the trial runs, play answered, and it was never closed. */
    fun isTrialIntroDue(): Boolean = trialState?.introDue == true && !isPro()

    fun setTrialIntroShown() {
        updateTrial { it.introShown() }
    }

    /** Whether the start or end screen is due, or the start still waits for play. */
    fun isTrialScreenPending(): Boolean = trialState?.screenPending == true && !isPro()

    /** Whether the end screen is due: the trial is over and the user has not chosen yet. */
    fun isTrialEndDue(): Boolean = trialState?.endDue == true && !isPro()

    private fun endPurchase() {
        updateTrial { it.purchaseEnded() }
    }

    /** Whether the end screen offers ads: not to an old ad removal, which closes it instead. */
    fun trialEndOffersAds(): Boolean = trialState?.endShowsAdsButton ?: !isAdFree()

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
        updateTrial { it.settled() }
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
        val playBilling = playBilling
        if (playBilling == null) {
            onUnavailable()

            return
        }

        updateTrial { it.purchaseStarted() }
        playBilling.buyPass(activity) {
            endPurchase()

            onUnavailable()
        }
    }

    fun destroy() {
        playBilling?.end()
        playBilling = null

        billingTimeout.removeCallbacksAndMessages(null)

        onEntitlementChanged = null
        onTrialChanged = null
    }

    fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
    }

    fun setTrialOffered(offered: Boolean) {
        trialOffered = offered
    }

    private companion object {
        /** How long the intro waits for play's answer on owned purchases. */
        const val BILLING_TIMEOUT_MILLIS = 3_000L
    }
}
