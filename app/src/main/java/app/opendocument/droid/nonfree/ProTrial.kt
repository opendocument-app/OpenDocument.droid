package app.opendocument.droid.nonfree

import kotlin.math.ceil

/**
 * Seven days of pro for every free install, once, from the launch that starts them. Only the
 * decisions: [BillingManager] stores [Stored] and asks play, and the clock is passed in. The phase
 * is read at launch and kept for the session, so the trial ends at the next launch rather than
 * under an open document.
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

    /**
     * What the device keeps. [startedAt] is null before the trial has started. [ended] holds once
     * the trial was seen over, so a clock set back cannot give it more days.
     */
    data class Stored(
        val startedAt: Long?,
        val settled: Boolean,
        val introShown: Boolean,
        val ended: Boolean = false,
    )

    /** Where the trial stands in this session. */
    data class State(
        val stored: Stored,
        val phase: Phase,
        val holdsPro: Boolean,
        val adFree: Boolean,
        /** Whether play has answered, or was waited for long enough. */
        val billingAnswered: Boolean,
        /** Whether this launch started the trial. */
        val startedNow: Boolean,
        /**
         * From the tap on subscribe until play answers on it, and while the pass is pending: the
         * end screen waits, so it does not come back to someone who paid.
         */
        val purchaseInFlight: Boolean = false,
    ) {

        /** No banner and no call to google. */
        val adsHeld: Boolean
            get() = phase != Phase.NONE

        val unlocked: Boolean
            get() = holdsPro || phase == Phase.RUNNING

        /** Not before play answered: a reinstall by a buyer would see it for nothing. */
        val introDue: Boolean
            get() = phase == Phase.RUNNING && !holdsPro && !stored.introShown && billingAnswered

        val endDue: Boolean
            get() = phase == Phase.ENDED && !holdsPro && !purchaseInFlight

        /** The intro or the end screen is due, or the intro waits for play: no review prompt. */
        val screenPending: Boolean
            get() = endDue || (phase == Phase.RUNNING && !holdsPro && !stored.introShown)

        /** An old ad removal has no ads to choose, and closes the end screen instead. */
        val endShowsAdsButton: Boolean
            get() = !adFree

        /**
         * Pro answers the end screen too; the phase stays for the session. A pass that play holds
         * as pending keeps the purchase in flight.
         */
        fun billingAnswered(holdsPro: Boolean, adFree: Boolean, passPending: Boolean): State =
            copy(
                stored = if (holdsPro) stored.copy(settled = true) else stored,
                holdsPro = holdsPro,
                adFree = adFree,
                billingAnswered = true,
                purchaseInFlight = passPending,
            )

        fun purchaseStarted(): State = copy(purchaseInFlight = true)

        /** Cancelled, failed, or play could not be asked whether it went through. */
        fun purchaseEnded(): State = copy(purchaseInFlight = false)

        /** Play did not answer in time. Only the intro waits for it. */
        fun billingTimedOut(): State = copy(billingAnswered = true)

        fun introShown(): State = copy(stored = stored.copy(introShown = true))

        /** The end screen is answered: ads, or close. */
        fun settled(): State = copy(stored = stored.copy(settled = true), phase = Phase.NONE)
    }

    /**
     * Starts the trial at the first eligible launch. A clock set back before the start of a running
     * trial moves the start to now, so it cannot run longer than seven days from the correction. An
     * ended trial stays ended.
     */
    fun atLaunch(stored: Stored, sellsPass: Boolean, holdsPro: Boolean, adFree: Boolean): State {
        val now = clock()

        var next = if (holdsPro) stored.copy(settled = true) else stored
        var startedNow = false

        val startedAt = next.startedAt
        if (startedAt == null) {
            if (!next.settled && isEligible(sellsPass, holdsPro)) {
                next = next.copy(startedAt = now)
                startedNow = true
            }
        } else if (now < startedAt && !next.ended) {
            next = next.copy(startedAt = now)
        }

        val phase = phase(next, now)
        if (phase == Phase.ENDED) {
            next = next.copy(ended = true)
        }

        return State(
            stored = next,
            phase = phase,
            holdsPro = holdsPro,
            adFree = adFree,
            billingAnswered = false,
            startedNow = startedNow,
        )
    }

    /**
     * Reads the phase again in a running process, where no document is open: a process can live for
     * days, and the trial ends at the same moment as on ios. What is not running stays so.
     */
    fun recheck(state: State): State {
        if (state.phase != Phase.RUNNING) {
            return state
        }

        val now = clock()

        var stored = state.stored
        val startedAt = stored.startedAt
        if (startedAt != null && now < startedAt) {
            stored = stored.copy(startedAt = now)
        }

        val phase = phase(stored, now)
        if (phase == Phase.ENDED) {
            stored = stored.copy(ended = true)
        }

        return state.copy(stored = stored, phase = phase)
    }

    /** The days left, rounded up: 7 at the start and 1 during the last day, and after it. */
    fun daysLeft(startedAt: Long): Int {
        val left = startedAt + LENGTH_MILLIS - clock()

        return ceil(left.toDouble() / DAY_MILLIS).toInt().coerceIn(1, DAYS)
    }

    private fun phase(stored: Stored, now: Long): Phase {
        val startedAt = stored.startedAt

        return when {
            startedAt == null || stored.settled -> Phase.NONE
            stored.ended -> Phase.ENDED
            now - startedAt < LENGTH_MILLIS -> Phase.RUNNING
            else -> Phase.ENDED
        }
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
