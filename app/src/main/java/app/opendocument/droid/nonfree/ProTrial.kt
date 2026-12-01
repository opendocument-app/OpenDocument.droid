package app.opendocument.droid.nonfree

import kotlin.math.ceil

/**
 * Seven days of pro for every free install, once, from the launch that starts them. Only the time
 * math: [BillingManager] stores the start and the answer to the end screen, and reads the phase at
 * launch, so the trial ends at the next launch rather than under an open document.
 */
class ProTrial(private val clock: () -> Long) {

    enum class Phase {
        /** Not started, or answered: the app is what the entitlement says. */
        NONE,

        /** Pro tools on, no ads, no consent form. */
        RUNNING,

        /** Over, and the end screen not answered yet: Pro tools locked, still no ads. */
        ENDED,
    }

    /** [startedAt] is when the trial started, or null before it has. */
    fun phase(startedAt: Long?, settled: Boolean): Phase =
        when {
            startedAt == null || settled -> Phase.NONE
            clock() - startedAt < LENGTH_MILLIS -> Phase.RUNNING
            else -> Phase.ENDED
        }

    /** The days left, rounded up: 7 at the start and 1 during the last day, and after it. */
    fun daysLeft(startedAt: Long): Int {
        val left = startedAt + LENGTH_MILLIS - clock()

        return ceil(left.toDouble() / DAY_MILLIS).toInt().coerceIn(1, DAYS)
    }

    companion object {

        const val DAYS = 7
        const val DAY_MILLIS = 24 * 60 * 60 * 1000L
        const val LENGTH_MILLIS = DAYS * DAY_MILLIS

        /**
         * Who gets the trial: a build that sells the pass, to someone who does not hold pro. An old
         * ad removal without pro counts as free here. Every country.
         */
        fun isEligible(sellsPass: Boolean, holdsPro: Boolean): Boolean = sellsPass && !holdsPro
    }
}
