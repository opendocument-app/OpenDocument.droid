package app.opendocument.droid.nonfree

import android.util.Log

/** Logs what a document went through to logcat: opened, refused, saved. Nothing is sent. */
object AnalyticsManager {

    private const val TAG = "smn"

    fun report(event: String) {
        Log.i(TAG, event)
    }
}
