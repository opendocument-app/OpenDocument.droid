package app.opendocument.droid.nonfree

import app.opendocument.droid.nonfree.ProTrial.Phase
import app.opendocument.droid.nonfree.ProTrial.Stored
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProTrialTest {

    private var now = START

    private val trial = ProTrial { now }

    private fun launch(
        stored: Stored = NOTHING,
        holdsPro: Boolean = false,
        adFree: Boolean = holdsPro,
        sellsPass: Boolean = true,
    ) = trial.atLaunch(stored, sellsPass, holdsPro, adFree)

    @Test
    fun theFirstFreeLaunchStartsIt() {
        val state = launch()

        assertTrue(state.startedNow)
        assertEquals(START, state.stored.startedAt)
        assertEquals(Phase.RUNNING, state.phase)
        assertTrue(state.adsHeld)
        assertTrue(state.unlocked)
        assertFalse(state.endDue)
    }

    @Test
    fun theNextLaunchDoesNotStartItAgain() {
        val first = launch()

        now = START + ProTrial.DAY_MILLIS
        val second = launch(first.stored)

        assertFalse(second.startedNow)
        assertEquals(START, second.stored.startedAt)
        assertEquals(Phase.RUNNING, second.phase)
    }

    @Test
    fun aBuildWithoutThePassHasNone() {
        val state = launch(sellsPass = false)

        assertNull(state.stored.startedAt)
        assertEquals(Phase.NONE, state.phase)
        assertFalse(state.adsHeld)
        assertFalse(state.unlocked)
    }

    @Test
    fun proAtLaunchSettlesItAndNeverStartsIt() {
        val state = launch(holdsPro = true)

        assertNull(state.stored.startedAt)
        assertTrue(state.stored.settled)
        assertEquals(Phase.NONE, state.phase)

        // the pass lapses: today's app, not a trial
        val lapsed = launch(state.stored, holdsPro = false)
        assertEquals(Phase.NONE, lapsed.phase)
        assertFalse(lapsed.startedNow)
    }

    @Test
    fun theIntroWaitsForPlay() {
        val state = launch()

        assertFalse(state.introDue)
        assertTrue(
            state.billingAnswered(holdsPro = false, adFree = false, passPending = false).introDue
        )
        assertTrue(state.billingTimedOut().introDue)
        assertFalse(state.billingTimedOut().introShown().introDue)
    }

    @Test
    fun aReinstallByABuyerSettlesBeforeTheIntro() {
        val state = launch().billingAnswered(holdsPro = true, adFree = true, passPending = false)

        assertFalse(state.introDue)
        assertTrue(state.stored.settled)

        now = START + ProTrial.LENGTH_MILLIS
        val later = launch(state.stored, holdsPro = false)
        assertEquals(Phase.NONE, later.phase)
        assertFalse(later.endDue)
    }

    @Test
    fun runsForSevenTimesTwentyFourHours() {
        val stored = launch().stored

        now = START + ProTrial.LENGTH_MILLIS - 1
        assertEquals(Phase.RUNNING, launch(stored).phase)

        now = START + ProTrial.LENGTH_MILLIS
        val ended = launch(stored)
        assertEquals(Phase.ENDED, ended.phase)
        assertTrue(ended.adsHeld)
        assertFalse(ended.unlocked)
        assertTrue(ended.endDue)
        assertTrue(ended.endShowsAdsButton)
    }

    @Test
    fun theEndStaysUntilAnswered() {
        val stored = launch().stored

        now = START + 30 * ProTrial.DAY_MILLIS
        assertTrue(launch(stored).endDue)
        assertTrue(launch(stored).billingTimedOut().endDue)
    }

    @Test
    fun choosingAdsEndsItForGood() {
        val stored = launch().stored

        now = START + ProTrial.LENGTH_MILLIS
        val chosen = launch(stored).settled()

        assertEquals(Phase.NONE, chosen.phase)
        assertFalse(chosen.adsHeld)
        assertFalse(chosen.endDue)
        assertFalse(chosen.unlocked)

        now += ProTrial.DAY_MILLIS
        val next = launch(chosen.stored)
        assertEquals(Phase.NONE, next.phase)
        assertFalse(next.endDue)
    }

    @Test
    fun anOldAdRemovalGetsTheTrialAndAClose() {
        val first = launch(adFree = true)
        assertEquals(Phase.RUNNING, first.phase)
        assertTrue(first.unlocked)

        now = START + ProTrial.LENGTH_MILLIS
        val ended = launch(first.stored, adFree = true)
        assertTrue(ended.endDue)
        assertFalse(ended.endShowsAdsButton)
        assertFalse(ended.unlocked)
    }

    @Test
    fun anAdRemovalPlayReportsLateTakesTheAdsButtonAway() {
        val stored = launch().stored

        now = START + ProTrial.LENGTH_MILLIS
        val ended =
            launch(stored).billingAnswered(holdsPro = false, adFree = true, passPending = false)

        assertTrue(ended.endDue)
        assertFalse(ended.endShowsAdsButton)
    }

    @Test
    fun thePassDuringTheTrialSettlesIt() {
        val running = launch().billingAnswered(holdsPro = true, adFree = true, passPending = false)

        assertTrue(running.stored.settled)
        assertTrue(running.unlocked)
        // the session keeps its phase, like an ended pass
        assertEquals(Phase.RUNNING, running.phase)

        now = START + ProTrial.LENGTH_MILLIS
        val ended = launch(running.stored, holdsPro = false)
        assertEquals(Phase.NONE, ended.phase)
        assertFalse(ended.endDue)
    }

    @Test
    fun aClockSetBackStartsTheSevenDaysAtTheCorrection() {
        val stored = launch().stored

        now = START - 3 * ProTrial.DAY_MILLIS
        val corrected = launch(stored)
        assertEquals(now, corrected.stored.startedAt)
        assertEquals(Phase.RUNNING, corrected.phase)
        assertEquals(7, trial.daysLeft(corrected.stored.startedAt!!))

        now += ProTrial.LENGTH_MILLIS
        assertEquals(Phase.ENDED, launch(corrected.stored).phase)
    }

    @Test
    fun aLongLivedProcessReachesTheEndOnRecheck() {
        val running = launch().billingTimedOut()

        now = START + ProTrial.LENGTH_MILLIS - 1
        assertEquals(Phase.RUNNING, trial.recheck(running).phase)

        now = START + ProTrial.LENGTH_MILLIS
        val ended = trial.recheck(running)
        assertEquals(Phase.ENDED, ended.phase)
        assertTrue(ended.endDue)
        assertFalse(ended.unlocked)
        assertTrue(ended.adsHeld)
        // what the session learned stays
        assertTrue(ended.billingAnswered)
        assertEquals(running.stored.copy(ended = true), ended.stored)
    }

    @Test
    fun aRecheckLeavesWhatIsNotRunningAlone() {
        now = START + ProTrial.LENGTH_MILLIS
        val chosen = launch(launch().stored.copy(startedAt = START)).settled()

        now += ProTrial.DAY_MILLIS
        assertEquals(chosen, trial.recheck(chosen))

        val none = launch(sellsPass = false)
        assertEquals(none, trial.recheck(none))
    }

    @Test
    fun aRecheckWithTheClockSetBackStartsAgainFromTheCorrection() {
        val running = launch()

        now = START - ProTrial.DAY_MILLIS
        val corrected = trial.recheck(running)
        assertEquals(now, corrected.stored.startedAt)
        assertEquals(Phase.RUNNING, corrected.phase)
    }

    @Test
    fun aClockSetBackAfterTheEndGivesNoMoreDays() {
        val stored = launch().stored

        now = START + ProTrial.LENGTH_MILLIS
        val ended = launch(stored)
        assertTrue(ended.stored.ended)

        now = START - 3 * ProTrial.DAY_MILLIS
        val later = launch(ended.stored)
        assertEquals(START, later.stored.startedAt)
        assertEquals(Phase.ENDED, later.phase)
        assertTrue(later.endDue)
    }

    @Test
    fun aRecheckAfterTheEndGivesNoMoreDays() {
        val running = launch()

        now = START + ProTrial.LENGTH_MILLIS
        val ended = trial.recheck(running)
        assertTrue(ended.stored.ended)

        now = START - ProTrial.DAY_MILLIS
        assertEquals(ended, trial.recheck(ended))
        assertEquals(Phase.ENDED, launch(ended.stored).phase)
    }

    @Test
    fun theEndScreenWaitsWhileAPurchaseIsInFlight() {
        val stored = launch().stored

        now = START + ProTrial.LENGTH_MILLIS
        val ended = launch(stored).billingTimedOut()
        assertTrue(ended.endDue)

        val buying = ended.purchaseStarted()
        assertFalse(buying.endDue)
        assertTrue(buying.adsHeld)

        // cancelled, failed, or play could not be asked
        assertTrue(buying.purchaseEnded().endDue)

        // play answers without the pass
        assertTrue(
            buying.billingAnswered(holdsPro = false, adFree = false, passPending = false).endDue
        )

        // play answers with the pass
        val bought = buying.billingAnswered(holdsPro = true, adFree = true, passPending = false)
        assertFalse(bought.endDue)
        assertTrue(bought.stored.settled)
    }

    @Test
    fun aPendingPassKeepsTheEndScreenAwayUntilItCompletesOrLapses() {
        val stored = launch().stored

        now = START + ProTrial.LENGTH_MILLIS
        val pending =
            launch(stored)
                .purchaseStarted()
                .billingAnswered(holdsPro = false, adFree = false, passPending = true)
        assertFalse(pending.endDue)
        assertTrue(pending.adsHeld)

        // the next launch's answer still has it pending
        val next =
            launch(pending.stored)
                .billingAnswered(holdsPro = false, adFree = false, passPending = true)
        assertFalse(next.endDue)

        // play dropped it
        assertTrue(
            next.billingAnswered(holdsPro = false, adFree = false, passPending = false).endDue
        )

        // play completed it
        val completed = next.billingAnswered(holdsPro = true, adFree = true, passPending = false)
        assertFalse(completed.endDue)
        assertTrue(completed.stored.settled)
    }

    @Test
    fun choosingAdsLiftsTheHoldAndClosingDoesTooForAnAdRemoval() {
        val stored = launch().stored

        now = START + ProTrial.LENGTH_MILLIS
        val ended = launch(stored)
        assertTrue(ended.adsHeld)
        assertFalse(ended.settled().adsHeld)

        val adFree = launch(stored, adFree = true)
        assertFalse(adFree.endShowsAdsButton)
        assertFalse(adFree.settled().endDue)
    }

    @Test
    fun aScreenIsPendingFromTheStartUntilTheIntroIsSeenAndAgainAtTheEnd() {
        val running = launch()
        assertTrue(running.screenPending)
        assertFalse(running.introDue)

        val seen = running.billingTimedOut().introShown()
        assertFalse(seen.screenPending)

        assertFalse(
            running
                .billingAnswered(holdsPro = true, adFree = true, passPending = false)
                .screenPending
        )

        now = START + ProTrial.LENGTH_MILLIS
        val ended = launch(seen.stored)
        assertTrue(ended.screenPending)
        assertFalse(ended.settled().screenPending)
        assertFalse(ended.purchaseStarted().screenPending)
    }

    @Test
    fun theCounterRoundsUp() {
        assertEquals(7, trial.daysLeft(START))

        now = START + 1
        assertEquals(7, trial.daysLeft(START))

        now = START + ProTrial.DAY_MILLIS
        assertEquals(6, trial.daysLeft(START))

        now = START + 6 * ProTrial.DAY_MILLIS + 1
        assertEquals(1, trial.daysLeft(START))
    }

    @Test
    fun theCounterStaysOnOneUntilTheNextLaunch() {
        now = START + ProTrial.LENGTH_MILLIS + ProTrial.DAY_MILLIS
        assertEquals(1, trial.daysLeft(START))
    }

    @Test
    fun onlyFreeUsersOfAnEditionWithThePassAreEligible() {
        assertTrue(ProTrial.isEligible(sellsPass = true, holdsPro = false))
        assertFalse(ProTrial.isEligible(sellsPass = true, holdsPro = true))
        assertFalse(ProTrial.isEligible(sellsPass = false, holdsPro = false))
    }

    private companion object {
        const val START = 1_800_000_000_000L

        val NOTHING = Stored(startedAt = null, settled = false, introShown = false)
    }
}
