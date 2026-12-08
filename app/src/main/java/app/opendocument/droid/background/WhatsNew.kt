package app.opendocument.droid.background

import android.content.Context

/**
 * Which release's What's new the user has seen. [NUMBER] is raised by hand, only for a release a
 * user would notice; a bug-fix release keeps it and shows nothing.
 */
object WhatsNew {

    const val NUMBER = 1

    private const val PREF_SEEN = "whats_new_seen"
    private const val PREF_HINTED = "whats_new_hinted"

    /**
     * Whether the pages are due. A new install has nothing to catch up on: it stores [NUMBER] and
     * shows nothing. An update from before this screen stored nothing, and is due.
     */
    fun isDue(context: Context): Boolean {
        val preferences = AppPreferences.of(context)
        if (!preferences.contains(PREF_SEEN) && isNewInstall(context)) {
            markSeen(context)
        }

        return preferences.getInt(PREF_SEEN, 0) < NUMBER
    }

    /**
     * Whether the hint over a document opened from another app is due: once per [NUMBER]. The pages
     * stay due after it, for a launch from the icon.
     */
    fun isHintDue(context: Context): Boolean =
        isDue(context) && AppPreferences.of(context).getInt(PREF_HINTED, 0) < NUMBER

    fun markHinted(context: Context) {
        AppPreferences.of(context).edit().putInt(PREF_HINTED, NUMBER).apply()
    }

    fun markSeen(context: Context) {
        AppPreferences.of(context).edit().putInt(PREF_SEEN, NUMBER).apply()
    }

    private fun isNewInstall(context: Context): Boolean {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)

        return info.firstInstallTime == info.lastUpdateTime
    }
}
