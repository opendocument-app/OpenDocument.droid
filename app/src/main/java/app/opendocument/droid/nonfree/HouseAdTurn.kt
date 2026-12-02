package app.opendocument.droid.nonfree

/**
 * Which documents start with the house ad, and how long its turn has left. The count of documents
 * is kept by AdManager, and the clock is passed in.
 */
class HouseAdTurn(private val clock: () -> Long) {

    private var documentPending = false

    fun documentShown() {
        documentPending = true
    }

    fun documentClosed() {
        documentPending = false
    }

    /** Counts the current document once, even if it rendered before consent finished. */
    fun takeDocument(bannerAllowed: Boolean, paused: Boolean): Boolean {
        if (!documentPending || !counts(bannerAllowed, paused)) return false
        documentPending = false
        return true
    }

    /** When the running turn ends, or null. */
    private var endsAt: Long? = null

    /** What is left of a turn paused with the activity, or null. */
    private var pausedLeft: Long? = null

    /** While true, the house ad has the slot and no request goes to google. */
    val isRunning: Boolean
        get() = endsAt != null || pausedLeft != null

    /** Takes the [opened]th counted document; true when it starts a turn of [LENGTH_MILLIS]. */
    fun documentOpened(opened: Int): Boolean {
        if (opened % EVERY != 0) {
            return false
        }

        endsAt = clock() + LENGTH_MILLIS
        pausedLeft = null

        return true
    }

    fun pause() {
        val endsAt = this.endsAt ?: return

        pausedLeft = (endsAt - clock()).coerceAtLeast(0)
        this.endsAt = null
    }

    /** The time left of a paused turn, to wait again; null without one. */
    fun resume(): Long? {
        val left = pausedLeft ?: return null

        pausedLeft = null
        endsAt = clock() + left

        return left
    }

    fun end() {
        endsAt = null
        pausedLeft = null
    }

    companion object {

        /** The house ad takes the first banner of every fifth document. */
        const val EVERY = 5

        /** One banner's time, the rate the unit refreshes at. */
        const val LENGTH_MILLIS = 60_000L

        /** A document counts where consent lets a banner be asked for, and on screen. */
        fun counts(bannerAllowed: Boolean, paused: Boolean): Boolean = bannerAllowed && !paused
    }
}
