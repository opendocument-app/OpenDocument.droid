package app.opendocument.droid.nonfree

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import app.opendocument.droid.R
import app.opendocument.droid.background.ReviewInvitation
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Without a store to rate in, the ask is for a star or an issue on GitHub. It is our own dialog,
 * which no quota holds back, hence [askLimit].
 */
object InAppReview {

    val askLimit: Int? = 2

    private const val REPOSITORY = "https://github.com/opendocument-app/OpenDocument.droid"

    fun request(activity: Activity, analyticsManager: AnalyticsManager, onAsked: () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) {
            return
        }

        analyticsManager.report("github_ask_start")
        onAsked()

        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.github_ask_title)
            .setMessage(R.string.github_ask_body)
            .setPositiveButton(R.string.github_ask_star) { _, _ ->
                analyticsManager.report("github_ask_star")
                ReviewInvitation.stopAsking(activity)
                open(activity, REPOSITORY)
            }
            // stacked, as the labels are too long for one row, this reads star, problem, not now;
            // side by side, not now stands apart on the left
            .setNegativeButton(R.string.github_ask_issue) { _, _ ->
                analyticsManager.report("github_ask_issue")
                ReviewInvitation.stopAsking(activity)
                open(activity, "$REPOSITORY/issues")
            }
            .setNeutralButton(R.string.not_now, null)
            .show()
    }

    /** Nothing to fetch ahead, and the moment it is for, leaving the app, is not held up here. */
    fun prepare(activity: Activity, analyticsManager: AnalyticsManager): Prepared = Prepared()

    class Prepared {

        fun showIfReady(onAsked: () -> Unit, onDone: () -> Unit): Boolean = false
    }

    private fun open(activity: Activity, url: String) {
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            // no browser: nothing else to offer
        }
    }
}
