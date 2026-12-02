package app.opendocument.droid.nonfree

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HouseAdTurnTest {

    private var now = 1_000_000L

    private val turn = HouseAdTurn { now }

    @Test
    fun everyFifthDocumentStartsATurn() {
        val starts = (1..15).filter { HouseAdTurn(clock = { now }).documentOpened(it) }

        assertEquals(listOf(5, 10, 15), starts)
    }

    @Test
    fun onlyDocumentsWithABannerAllowedAndOnScreenCount() {
        assertTrue(HouseAdTurn.counts(bannerAllowed = true, paused = false))
        assertFalse(HouseAdTurn.counts(bannerAllowed = false, paused = false))
        assertFalse(HouseAdTurn.counts(bannerAllowed = true, paused = true))
    }

    @Test
    fun aTurnRunsUntilEnded() {
        assertFalse(turn.isRunning)
        assertFalse(turn.documentOpened(4))
        assertFalse(turn.isRunning)

        assertTrue(turn.documentOpened(5))
        assertTrue(turn.isRunning)

        turn.end()
        assertFalse(turn.isRunning)
    }

    @Test
    fun aPausedTurnWaitsOnlyWhatIsLeft() {
        turn.documentOpened(5)

        now += 20_000L
        turn.pause()
        assertTrue(turn.isRunning)

        // time in the background does not count
        now += 600_000L
        assertEquals(HouseAdTurn.LENGTH_MILLIS - 20_000L, turn.resume())
        assertTrue(turn.isRunning)

        assertNull(turn.resume())
    }

    @Test
    fun aTurnPausedPastItsEndEndsAtOnceOnResume() {
        turn.documentOpened(5)

        now += HouseAdTurn.LENGTH_MILLIS + 1
        turn.pause()

        assertEquals(0L, turn.resume())
    }

    @Test
    fun aDocumentWaitsForConsentAndCountsOnlyOnce() {
        turn.documentShown()
        assertFalse(turn.takeDocument(bannerAllowed = false, paused = false))
        assertFalse(turn.takeDocument(bannerAllowed = true, paused = true))
        assertTrue(turn.takeDocument(bannerAllowed = true, paused = false))
        assertFalse(turn.takeDocument(bannerAllowed = true, paused = false))
    }

    @Test
    fun aClosedDocumentDoesNotCountWhenConsentArrives() {
        turn.documentShown()
        turn.documentClosed()
        assertFalse(turn.takeDocument(bannerAllowed = true, paused = false))

        turn.documentShown()
        assertTrue(turn.takeDocument(bannerAllowed = true, paused = false))
    }

    @Test
    fun noTurnMeansNothingToResume() {
        turn.pause()

        assertNull(turn.resume())
        assertFalse(turn.isRunning)
    }
}
