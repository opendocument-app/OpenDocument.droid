package app.opendocument.droid.nonfree

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProTrialTest {

    private var now = START

    private val trial = ProTrial { now }

    @Test
    fun nothingRunsBeforeTheStart() {
        assertEquals(ProTrial.Phase.NONE, trial.phase(null, settled = false))
    }

    @Test
    fun runsForSevenTimesTwentyFourHours() {
        assertEquals(ProTrial.Phase.RUNNING, trial.phase(START, settled = false))

        now = START + ProTrial.LENGTH_MILLIS - 1
        assertEquals(ProTrial.Phase.RUNNING, trial.phase(START, settled = false))

        now = START + ProTrial.LENGTH_MILLIS
        assertEquals(ProTrial.Phase.ENDED, trial.phase(START, settled = false))
    }

    @Test
    fun anAnswerEndsItForGood() {
        assertEquals(ProTrial.Phase.NONE, trial.phase(START, settled = true))

        now = START + 30 * ProTrial.DAY_MILLIS
        assertEquals(ProTrial.Phase.NONE, trial.phase(START, settled = true))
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
    fun aClockSetBackDoesNotCountPastSeven() {
        now = START - 3 * ProTrial.DAY_MILLIS
        assertEquals(7, trial.daysLeft(START))
        assertEquals(ProTrial.Phase.RUNNING, trial.phase(START, settled = false))
    }

    @Test
    fun onlyFreeUsersOfAnEditionWithThePassAreEligible() {
        assertTrue(ProTrial.isEligible(sellsPass = true, holdsPro = false))
        assertFalse(ProTrial.isEligible(sellsPass = true, holdsPro = true))
        assertFalse(ProTrial.isEligible(sellsPass = false, holdsPro = false))
    }

    private companion object {
        const val START = 1_800_000_000_000L
    }
}
