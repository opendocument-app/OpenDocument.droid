package app.opendocument.droid.background

import android.content.Context
import androidx.core.content.edit
import app.opendocument.droid.nonfree.ProTrial

/** The last answer from play, so that a launch starts without waiting for the next one. */
class BillingPreferences(context: Context) {

    private val sharedPreferences =
        context.getSharedPreferences(
            "modifyMeIfYouWantToRemoveAdsIllegally",
            Context.MODE_PRIVATE,
        )

    /** No ads, for good: an old purchase, or a build without ads. */
    fun hasPurchased(): Boolean = sharedPreferences.getBoolean(PURCHASE_KEY, false)

    fun setPurchased(purchased: Boolean) {
        sharedPreferences.edit { putBoolean(PURCHASE_KEY, purchased) }
    }

    /** The pro features, for good: an old purchase that was for life. */
    fun hasLifetimePro(): Boolean = sharedPreferences.getBoolean(LIFETIME_PRO_KEY, false)

    fun setLifetimePro(lifetimePro: Boolean) {
        sharedPreferences.edit { putBoolean(LIFETIME_PRO_KEY, lifetimePro) }
    }

    /** The yearly pass, as play last reported it. */
    fun hasPass(): Boolean = sharedPreferences.getBoolean(PASS_KEY, false)

    fun setPass(pass: Boolean) {
        sharedPreferences.edit { putBoolean(PASS_KEY, pass) }
    }

    /** The pro trial: when it started, whether its end is answered, whether its intro was seen. */
    fun trial(): ProTrial.Stored =
        ProTrial.Stored(
            startedAt = sharedPreferences.getLong(TRIAL_STARTED_AT_KEY, -1L).takeIf { it >= 0 },
            settled = sharedPreferences.getBoolean(TRIAL_SETTLED_KEY, false),
            introShown = sharedPreferences.getBoolean(TRIAL_INTRO_KEY, false),
            ended = sharedPreferences.getBoolean(TRIAL_ENDED_KEY, false),
        )

    fun setTrial(trial: ProTrial.Stored) {
        sharedPreferences.edit {
            val startedAt = trial.startedAt
            if (startedAt == null) remove(TRIAL_STARTED_AT_KEY)
            else putLong(TRIAL_STARTED_AT_KEY, startedAt)
            putBoolean(TRIAL_SETTLED_KEY, trial.settled)
            putBoolean(TRIAL_INTRO_KEY, trial.introShown)
            putBoolean(TRIAL_ENDED_KEY, trial.ended)
        }
    }

    private companion object {
        const val PURCHASE_KEY = "purchaseAcknowledged"
        const val LIFETIME_PRO_KEY = "lifetimePro"
        const val PASS_KEY = "pass"
        const val TRIAL_STARTED_AT_KEY = "trialStartedAt"
        const val TRIAL_SETTLED_KEY = "trialSettled"
        const val TRIAL_INTRO_KEY = "trialIntroShown"
        const val TRIAL_ENDED_KEY = "trialEnded"
    }
}
