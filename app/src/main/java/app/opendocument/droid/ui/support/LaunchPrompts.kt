package app.opendocument.droid.ui.support

import android.app.Activity
import android.app.Dialog
import app.opendocument.droid.R
import app.opendocument.droid.nonfree.AdManager
import app.opendocument.droid.nonfree.AnalyticsManager
import app.opendocument.droid.settings.WhatsNew
import app.opendocument.droid.ui.SnackbarHelper

/**
 * Decides which of the things the app has to say comes up, and when: one screen opens by itself per
 * launch - the consent form, else the trial's, else What's new - and a review is only asked for
 * where none of them is up or due.
 */
class LaunchPrompts(
    private val activity: Activity,
    private val host: Host,
    private val analyticsManager: AnalyticsManager,
) {

    interface Host {
        val isStarted: Boolean

        /** The home screen is in front, with nothing over it. */
        val isHomeInFront: Boolean
        val isDocumentShown: Boolean

        /** A document loads, is edited or is read aloud. */
        val isBusy: Boolean

        fun showWhatsNew(onRequest: Boolean)
    }

    private val reviewPrompt = ReviewPrompt(activity, analyticsManager)

    private lateinit var adManager: AdManager
    private lateinit var trialScreens: TrialScreens

    /** A dialog the trial's screens wait for, such as why a document failed to open. */
    private var heldBy: Dialog? = null

    /**
     * What's new is due and the app came from its icon. It waits for the home screen and for the
     * trial, and a trial screen at this launch puts it off to the next one.
     */
    private var whatsNewWaiting = false

    /** A review is due, and asked for once the consent flow has settled. */
    private var reviewWaitingForConsent = false

    /** "Support us with ads" was picked, and is thanked for once the consent flow has settled. */
    private var thankForAds = false

    private val consentBlocks: Boolean
        get() = adManager.isConsentPending || adManager.askedThisLaunch

    /** The trial's start or end screen is up or still to come. */
    val isTrialScreenPending: Boolean
        get() = trialScreens.isPending

    /** The managers these come from are made anew once Play Services were installed. */
    fun follow(adManager: AdManager, trialScreens: TrialScreens) {
        this.adManager = adManager
        this.trialScreens = trialScreens
    }

    /** The app was opened from its icon, which What's new waits for. */
    fun onLaunchedFromIcon() {
        whatsNewWaiting = true
    }

    fun onAdsChosen() {
        thankForAds = true
    }

    /** The consent flow is over, or the form for the privacy options is. */
    fun onConsentSettled() {
        showScreenIfDue()

        if (reviewWaitingForConsent) {
            reviewWaitingForConsent = false
            if (host.isHomeInFront) {
                askForReviewIfEarned()
            }
        }

        if (thankForAds) {
            thankForAds = false

            SnackbarHelper.show(activity, R.string.trial_ads_thanks)
        }
    }

    /** Keeps the screens back while [dialog] is up, and checks for them once it closes. */
    fun waitFor(dialog: Dialog) {
        heldBy = dialog

        dialog.setOnDismissListener {
            if (heldBy === dialog) {
                heldBy = null
            }

            showScreenIfDue()
        }
    }

    /**
     * The trial's screens: the start once, and the end until one of its answers is picked - also
     * after "Pay once" or a purchase that did not go through, when the user comes back. Over a
     * document only once it has rendered, and never in the edit mode.
     */
    fun showScreenIfDue() {
        if (
            !host.isStarted ||
                activity.isFinishing ||
                trialScreens.isShowing ||
                heldBy?.isShowing == true ||
                host.isBusy
        ) {
            return
        }

        if (trialScreens.showIfDue()) {
            whatsNewWaiting = false
        } else {
            showWhatsNewIfDue()
        }
    }

    private fun showWhatsNewIfDue() {
        if (!whatsNewWaiting || trialScreens.isPending || adManager.isConsentPending) {
            return
        }

        // a document opened first, or the consent form: the next launch from the icon
        whatsNewWaiting = false
        if (!host.isDocumentShown && !adManager.askedThisLaunch) {
            host.showWhatsNew(onRequest = false)
        }
    }

    /** A document another app handed over has rendered. */
    fun onExternalDocumentShown() {
        hintWhatsNewIfDue()

        if (!trialScreens.isPending && reviewPrompt.isDue) {
            reviewPrompt.prepare()
        }
    }

    /**
     * Most documents arrive from other apps, and the pages wait for a launch from the icon that may
     * never come. A bar over the document points at them instead, once per release.
     */
    private fun hintWhatsNewIfDue() {
        if (
            host.isBusy ||
                trialScreens.isPending ||
                consentBlocks ||
                // the document's own bar, such as a sheet cut short or the offer to reopen it,
                // came first and matters more; the hint waits for the next document
                SnackbarHelper.isShowing() ||
                !WhatsNew.isHintDue(activity)
        ) {
            return
        }

        WhatsNew.markHinted(activity)
        analyticsManager.report("whats_new_hint")
        SnackbarHelper.show(
            activity,
            R.string.whats_new_hint,
            SnackbarHelper.Action(R.string.whats_new_hint_see) {
                analyticsManager.report("whats_new_hint_open")
                host.showWhatsNew(onRequest = true)
            },
        )
    }

    /** Not after a failed document, the last moment on earth to ask for stars. */
    fun askForReviewIfEarned() {
        if (whatsNewWaiting || trialScreens.isPending || !reviewPrompt.isDue) {
            return
        }

        if (consentBlocks) {
            reviewWaitingForConsent = adManager.isConsentPending && !adManager.askedThisLaunch
            return
        }

        reviewPrompt.ask()
    }

    /**
     * A document from another app is put down, the only moment to ask about it. Answers whether
     * that happened, and calls [onDone] only then.
     */
    fun askForReviewOnLeaving(onDone: () -> Unit): Boolean =
        reviewPrompt.showPrepared(
            isAllowed = host.isDocumentShown && !consentBlocks && !trialScreens.isPending,
            onDone,
        )

    /** The window goes, and what is up with it. The next one shows it again. */
    fun close() {
        trialScreens.close()
    }
}
