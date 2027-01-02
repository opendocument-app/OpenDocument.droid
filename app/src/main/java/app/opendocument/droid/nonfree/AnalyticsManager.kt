package app.opendocument.droid.nonfree

import android.app.Activity
import android.content.Context
import android.util.Log

/**
 * Reporting has been local logging only since the firebase analytics integration was removed; the
 * call sites are kept so an analytics backend can be wired back in here.
 *
 * Nothing that names a document goes in here: no address, no file name.
 */
class AnalyticsManager {

    fun initialize(context: Context) {}

    fun report(
        event: String,
        key1: String? = null,
        value1: Any? = null,
        key2: String? = null,
        value2: Any? = null,
    ) {
        // keys only: what someone does with a document has no business in logcat
        Log.i(
            TAG,
            buildString {
                append(event)
                if (key1 != null) append(" $key1")
                if (key2 != null) append(" $key2")
            },
        )
    }

    fun setCurrentScreen(activity: Activity, name: String) {
        Log.i(TAG, "screen $name (${activity.javaClass.simpleName})")
    }

    private companion object {
        const val TAG = "smn"
    }
}
