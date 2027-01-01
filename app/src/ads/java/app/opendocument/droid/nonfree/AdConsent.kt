package app.opendocument.droid.nonfree

import android.app.Activity
import android.os.Handler
import android.os.Looper
import app.opendocument.droid.R
import app.opendocument.droid.ui.SnackbarHelper
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.FormError
import com.google.android.ump.UserMessagingPlatform

/**
 * The consent that google's ump sdk asks for, and the privacy options that change it.
 *
 * [onSettled] hears of the answer, whatever it is, and [onOptionsClosed] when the privacy options
 * may have changed it.
 */
class AdConsent(
    private val activity: Activity,
    private val crashManager: CrashManager,
    private val onSettled: () -> Unit,
    private val onOptionsClosed: () -> Unit,
) {

    /** Asks for the privacy options form again while it loads. */
    private val formRetries = Handler(Looper.getMainLooper())

    /** Null until [request] has settled. */
    private var information: ConsentInformation? = null

    val isSettled: Boolean
        get() = information != null

    /** Whether the consent form may still open at this launch, which nothing else opens over. */
    var isPending = false
        private set

    /** Whether the consent form was put in front of the user at this launch. */
    var askedThisLaunch = false
        private set

    /**
     * Whether the sdk holds an answer to send. A refusal counts; an update that never came back on
     * a device that has never had one does not, and would send no tc string to pick from.
     */
    val hasDecision: Boolean
        get() =
            when (information?.consentStatus) {
                ConsentInformation.ConsentStatus.OBTAINED,
                ConsentInformation.ConsentStatus.NOT_REQUIRED -> true
                else -> false
            }

    /** Updates the answer, and with [showsForm] asks the user where one is required. */
    fun request(showsForm: Boolean) {
        if (showsForm) {
            isPending = true
        }

        update(
            onUpdated = { if (showsForm) showFormIfRequired(it) else settle(it) },
            onFailed = ::settle,
        )
    }

    /**
     * Neither callback comes once the activity is gone: they come off the network, seconds later.
     */
    private fun update(
        onUpdated: (ConsentInformation) -> Unit,
        onFailed: (ConsentInformation) -> Unit,
    ) {
        val params = ConsentRequestParameters.Builder().setTagForUnderAgeOfConsent(false).build()

        val information = UserMessagingPlatform.getConsentInformation(activity)
        information.requestConsentInfoUpdate(
            activity,
            params,
            {
                if (!activity.isGone) {
                    onUpdated(information)
                }
            },
            { error ->
                if (!activity.isGone) {
                    // fires for the mundane offline case too, not just a real failure
                    crashManager.log("consent info update failed: " + describe(error))

                    onFailed(information)
                }
            },
        )
    }

    private fun showFormIfRequired(information: ConsentInformation) {
        if (information.consentStatus == ConsentInformation.ConsentStatus.REQUIRED) {
            askedThisLaunch = true
        }

        UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { error ->
            if (activity.isGone) {
                return@loadAndShowConsentFormIfRequired
            }

            if (error != null) {
                // the ump sdk only logs an unspecific "Error making request."
                crashManager.log("consent form failed: " + describe(error))
            }

            settle(information)
        }
    }

    private fun settle(information: ConsentInformation) {
        this.information = information
        isPending = false

        // the served mode is not readable from here; this is what decides it
        crashManager.log(
            "consent settled, status=" +
                information.consentStatus +
                ", canRequestAds=" +
                information.canRequestAds()
        )

        activity.runOnUiThread(onSettled)
    }

    /** Only from user input - the sdk preloads the form for exactly this. */
    fun showPrivacyOptions() {
        // a second tap while the form loads takes over the first one's retries
        formRetries.removeCallbacksAndMessages(null)

        val information = information
        if (information != null) {
            showPrivacyOptions(information)
        } else {
            // no update in this launch yet: ask for one now, the tap being the reason, without the
            // banner that settling the consent flow brings
            update(
                onUpdated = ::showPrivacyOptions,
                onFailed = { showPrivacyOptionsUnavailable() },
            )
        }
    }

    private fun showPrivacyOptions(information: ConsentInformation) {
        if (
            information.privacyOptionsRequirementStatus ==
                ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
        ) {
            showPrivacyOptionsForm()
        } else {
            showNoPrivacyOptions()
        }
    }

    /** Google answered, and has no form for where the phone is: the row stays, as on ios. */
    private fun showNoPrivacyOptions() {
        SnackbarHelper.show(
            activity,
            R.string.privacy_options_none,
        )
    }

    /** Says so, rather than a tap that does nothing: offline, or the form failed. */
    private fun showPrivacyOptionsUnavailable() {
        SnackbarHelper.show(
            activity,
            R.string.privacy_options_unavailable,
            isError = true,
        )
    }

    private fun showPrivacyOptionsForm(attempt: Int = 0) {
        UserMessagingPlatform.showPrivacyOptionsForm(activity) { formError ->
            // a tap right after the update finds the form still loading, which the sdk refuses
            // as an invalid operation: the tap was meant for it, so ask again for a few seconds
            if (
                formError?.errorCode == FormError.ErrorCode.INVALID_OPERATION &&
                    attempt < FORM_LOADING_ATTEMPTS &&
                    !activity.isGone
            ) {
                formRetries.postDelayed(
                    { showPrivacyOptionsForm(attempt + 1) },
                    FORM_LOADING_DELAY_MS,
                )

                return@showPrivacyOptionsForm
            }

            // the answer may have changed, and what waited for the form can come now
            if (!activity.isGone) {
                activity.runOnUiThread { onOptionsClosed() }
            }

            if (formError != null) {
                crashManager.log("privacy options form failed: " + describe(formError))

                if (!activity.isGone) {
                    showPrivacyOptionsUnavailable()
                }
            }
        }
    }

    private fun describe(error: FormError) = "${error.errorCode}/${error.message}"

    private companion object {
        // half a second apart, five seconds in all, for the privacy options form to load
        const val FORM_LOADING_ATTEMPTS = 10
        const val FORM_LOADING_DELAY_MS = 500L
    }
}

/** For the callbacks of the sdks, which hold on to an activity that may have gone meanwhile. */
internal val Activity.isGone: Boolean
    get() = isFinishing || isDestroyed
