package app.opendocument.droid.ui.support

import android.app.Activity
import app.opendocument.droid.nonfree.AnalyticsManager
import app.opendocument.droid.nonfree.InAppReview
import app.opendocument.droid.settings.ReviewInvitation

/** Asks for a review, once per activity at the most. The activity knows the moments for it. */
class ReviewPrompt(
    private val activity: Activity,
    private val analyticsManager: AnalyticsManager,
) {

    // the answer to a request is asynchronous, so a second qualifying moment before recordAsk
    // lands would pass isEarned again. never reset: one hand-off per activity is plenty
    private var isRequested = false

    // fetched while an externally opened document is read: back must not wait on the network
    private var prepared: InAppReview.Prepared? = null

    val isDue: Boolean
        get() = !isRequested && ReviewInvitation.isEarned(activity)

    fun ask() {
        isRequested = true
        InAppReview.request(activity, analyticsManager) { ReviewInvitation.recordAsk(activity) }
    }

    /** Fetches what [showPrepared] shows later on. */
    fun prepare() {
        isRequested = true
        prepared = InAppReview.prepare(activity, analyticsManager)
    }

    /**
     * Shows what was prepared, and answers whether there was anything: [onDone] is called only
     * then. It is given up where it is not [isAllowed] now.
     */
    fun showPrepared(isAllowed: Boolean, onDone: () -> Unit): Boolean {
        val prepared = this.prepared
        this.prepared = null

        return isAllowed &&
            prepared?.showIfReady(
                onAsked = { ReviewInvitation.recordAsk(activity) },
                onDone = onDone,
            ) == true
    }
}
