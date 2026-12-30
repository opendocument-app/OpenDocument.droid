package app.opendocument.droid.ui.support

import android.app.Activity
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import app.opendocument.droid.R
import app.opendocument.droid.nonfree.AnalyticsManager
import app.opendocument.droid.nonfree.BillingManager

/**
 * The screens at the start and the end of the pro trial. [onAdsChosen] hears that the end was
 * answered with ads, and [onAnswered] any answer that changes what the home screen offers.
 */
class TrialScreens(
    private val activity: Activity,
    private val analyticsManager: AnalyticsManager,
    private val billingManager: BillingManager,
    private val offers: SupportOffers,
    private val onAdsChosen: () -> Unit,
    private val onAnswered: () -> Unit,
) {

    private var dialog: AlertDialog? = null

    // the end screen comes back on every resume until answered, and is counted once per launch
    private var isEndReported = false

    val isShowing: Boolean
        get() = dialog != null

    /** Whether one is up or still to come. */
    val isPending: Boolean
        get() = isShowing || billingManager.isTrialScreenPending()

    /** Shows the one that is due, and answers whether there was one. */
    fun showIfDue(): Boolean {
        when {
            billingManager.isTrialIntroDue() -> showIntro()
            billingManager.isTrialEndDue() -> showEnd()
            else -> return false
        }

        return true
    }

    /** Takes down what is up: there is nothing left to say. */
    fun dismiss() {
        dialog?.dismiss()
    }

    /** Takes down what is up without an answer, for the next activity to show it again. */
    fun close() {
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        dialog = null
    }

    private fun showIntro() {
        val message =
            listOf(
                    R.string.trial_start_body,
                    R.string.trial_start_after,
                    R.string.trial_privacy,
                )
                .joinToString("\n\n") { activity.getString(it) }

        dialog =
            AlertDialog.Builder(activity)
                .setTitle(R.string.trial_start_title)
                .setMessage(message)
                .setPositiveButton(R.string.trial_got_it, null)
                // back and a tap outside close it too
                .setOnDismissListener {
                    dialog = null

                    billingManager.setTrialIntroShown()
                }
                .show()
    }

    /**
     * The purchase sheet once the trial is over, with "Support us with ads" in place of "Not now".
     * It is not cancelable, and returns until an answer is picked. An old ad removal has no ads to
     * choose, and closes it instead.
     */
    private fun showEnd() {
        if (!isEndReported) {
            isEndReported = true

            analyticsManager.report("trial_end_shown")
        }

        val offersAds = billingManager.trialEndOffersAds()

        val view = activity.layoutInflater.inflate(R.layout.dialog_pass, null)
        val lead = view.findViewById<TextView>(R.id.pass_lead)
        lead.setText(R.string.trial_end_body)
        lead.visibility = View.VISIBLE
        view.findViewById<View>(R.id.pass_why).visibility = View.GONE
        view.findViewById<View>(R.id.pass_privacy).visibility = View.VISIBLE

        val builder =
            AlertDialog.Builder(activity)
                .setTitle(R.string.trial_end_title)
                .setView(view)
                .setCancelable(false)
                .setOnDismissListener { dialog = null }
        if (!offersAds) {
            builder.setNegativeButton(R.string.trial_end_close) { _, _ ->
                analyticsManager.report("trial_end_closed")

                billingManager.settleTrial()
                onAnswered()
            }
        }

        val dialog = builder.show()
        this.dialog = dialog

        offers.bindPassButtons(view, dialog)

        if (offersAds) {
            val adsButton = view.findViewById<View>(R.id.pass_ads)
            adsButton.visibility = View.VISIBLE
            view.findViewById<View>(R.id.pass_ads_note).visibility = View.VISIBLE

            adsButton.setOnClickListener {
                analyticsManager.report("trial_chose_ads")

                onAdsChosen()
                billingManager.chooseAds()

                dialog.dismiss()
                onAnswered()
            }
        }
    }
}
