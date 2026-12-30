package app.opendocument.droid.ui.support

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import app.opendocument.droid.R
import app.opendocument.droid.nonfree.AnalyticsConstants
import app.opendocument.droid.nonfree.AnalyticsManager
import app.opendocument.droid.nonfree.BillingManager
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.ui.SnackbarHelper

/** The ways to pay for the app: the pass and the pro app in lite, the sponsors anywhere else. */
class SupportOffers(
    private val activity: Activity,
    private val analyticsManager: AnalyticsManager,
    private val crashManager: CrashManager,
    private val billingManager: BillingManager,
) {

    /** Whether "Support the app" is offered: in lite while the pass is for sale, always in foss. */
    val isOffered: Boolean
        get() =
            when {
                !Features.promotesSupport -> false
                Features.withAds -> billingManager.offersPass()
                else -> true
            }

    /** The pro trial's days left while it runs, rounded up; null otherwise. */
    val trialDaysLeft: Int?
        get() = billingManager.trialDaysLeft()

    /** The pass in lite, the sponsors anywhere else. */
    fun offerSupport() {
        if (Features.withAds) {
            offerPass(null)
        } else {
            openSponsorPage()
        }
    }

    /**
     * Offers the yearly pass, with a link to the pro app beside it. Lite only. From the gate,
     * [feature] says what was just tried; null from every other way in.
     */
    fun offerPass(feature: ProFeature?) {
        if (feature != null) {
            // the names OpenDocument.ios reports the same gate under
            analyticsManager.report("pro_gate_shown", "feature", feature.name.lowercase())
        } else {
            analyticsManager.report("pass_shown")
        }

        val view = activity.layoutInflater.inflate(R.layout.dialog_pass, null)
        val featureView = view.findViewById<TextView>(R.id.pass_feature)

        if (feature != null) {
            featureView.setText(feature.message)
            featureView.visibility = View.VISIBLE
        }

        // during the trial the sheet is the counter's, and says what subscribing keeps
        val trialDays = billingManager.trialDaysLeft()
        if (trialDays != null) {
            val lead = view.findViewById<TextView>(R.id.pass_lead)
            lead.setText(R.string.trial_pass_line)
            lead.visibility = View.VISIBLE
        }

        val dialog =
            AlertDialog.Builder(activity)
                .setTitle(
                    when {
                        feature != null -> activity.getString(R.string.pro_offer_title)
                        trialDays != null ->
                            activity.resources.getQuantityString(
                                R.plurals.trial_counter,
                                trialDays,
                                trialDays,
                            )
                        else -> activity.getString(R.string.pass_title)
                    }
                )
                .setView(view)
                .setNegativeButton(R.string.not_now, null)
                .show()

        bindPassButtons(view, dialog, feature)
    }

    /** The two ways to pay on the purchase sheet: the pass, and the pro app's listing. */
    fun bindPassButtons(view: View, dialog: AlertDialog, feature: ProFeature? = null) {
        val buyButton = view.findViewById<Button>(R.id.pass_buy)
        val proButton = view.findViewById<View>(R.id.pass_get_pro)

        // the button is up from the start, and shows the price once play gives one. without play,
        // a tap says so
        billingManager.queryPassPrice { price ->
            if (price == null || !dialog.isShowing) {
                return@queryPassPrice
            }

            buyButton.text = activity.getString(R.string.pass_buy, price)
        }

        buyButton.setOnClickListener {
            analyticsManager.report("pass_tapped", "feature", feature?.name?.lowercase() ?: "none")
            if (feature != null) {
                // the gate's purchase, as OpenDocument.ios reports it
                analyticsManager.report("pro_gate_tapped", "feature", feature.name.lowercase())
            }

            dialog.dismiss()

            billingManager.buyPass(activity) {
                SnackbarHelper.show(
                    activity,
                    R.string.pass_unavailable,
                    isError = true,
                )
            }
        }

        proButton.setOnClickListener {
            if (feature != null) {
                analyticsManager.report("pro_gate_tapped", "feature", feature.name.lowercase())
            }

            // the sheet stays up until the listing is: the end screen leaves no moment without it,
            // and stays where nothing takes the link
            if (openProListing()) {
                dialog.dismiss()
            }
        }
    }

    /** What [offerPass] is for a build with nothing to sell. */
    fun openSponsorPage() {
        analyticsManager.report(AnalyticsConstants.EVENT_ADD_TO_CART)

        openLink("https://github.com/sponsors/opendocument-app")
    }

    /**
     * The pro app's listing: the way to pay once, and the edition without the ads sdk. Answers
     * whether it opened.
     */
    private fun openProListing(): Boolean {
        analyticsManager.report(AnalyticsConstants.EVENT_ADD_TO_CART)

        // the play listing id is the applicationId, not the renamed java package
        return openLink("https://play.google.com/store/apps/details?id=at.tomtasche.reader.pro")
    }

    /** Whether [link] opened: a device can have nothing that takes it. */
    private fun openLink(link: String): Boolean =
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))

            true
        } catch (e: ActivityNotFoundException) {
            crashManager.log(e)

            false
        }
}
