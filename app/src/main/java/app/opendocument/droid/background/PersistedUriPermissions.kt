package app.opendocument.droid.background

import android.content.Context
import android.content.Intent
import android.content.UriPermission
import android.net.Uri

/**
 * Retains SAF read grants for recent documents and pending loads. [prune] releases unused grants.
 */
object PersistedUriPermissions {

    private const val READ_FLAG = Intent.FLAG_GRANT_READ_URI_PERMISSION
    private const val WRITE_FLAG = Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    /**
     * Grants protected from pruning until their documents enter the recent list. Unfinished loads
     * are reclaimed on the next process start.
     */
    private val pendingGrants = HashSet<String>()

    /**
     * Takes a persistable read permission for [uri], and the write permission too where the picker
     * granted one, so edits can be saved back to a document reopened from recents.
     *
     * @return whether a persisted grant is held afterwards. False for providers that do not offer
     *   persistable permissions at all, and for uris that did not arrive on an intent of ours.
     */
    fun takeRead(context: Context, uri: Uri): Boolean {
        // marked before the grant exists, so a concurrent prune never sees it unspoken for. one
        // that turns out not to be persistable stays in the set: an earlier session may have
        // persisted it, and that grant is exactly the one to hold on to
        markPending(uri.toString())

        for (flags in arrayOf(READ_FLAG or WRITE_FLAG, READ_FLAG)) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, flags)

                return true
            } catch (e: Exception) {
                // no write grant to persist - read alone is still worth keeping
            }
        }

        return false
    }

    /**
     * Whether an existing read grant for [uri] survives process restart, including grants from
     * earlier sessions.
     */
    fun isRetained(context: Context, uri: Uri): Boolean {
        val value = uri.toString()

        return context.contentResolver.persistedUriPermissions.any { permission ->
            permission.isReadPermission && permission.uri.toString() == value
        }
    }

    /** Releases grants of documents neither recent, open nor loading. Run off the main thread. */
    fun prune(context: Context) {
        // this order on purpose: a grant taken while this runs is either missing from the snapshot
        // or still pending when the pending set is read, so it cannot fall through both
        val held = context.contentResolver.persistedUriPermissions

        val keep = HashSet<String>()
        for (entry in RecentDocumentsUtil.getRecentDocuments(context)) {
            keep.add(entry.uri)
        }
        // an open document may be older than any recent one
        OpenDocuments.all(context).mapTo(keep) { it.uri.toString() }

        keep.addAll(settlePending(keep))

        for (permission in held) {
            if (permission.uri.toString() !in keep) {
                release(context, permission)
            }
        }
    }

    private fun release(context: Context, permission: UriPermission) {
        var flags = 0
        if (permission.isReadPermission) {
            flags = flags or READ_FLAG
        }
        if (permission.isWritePermission) {
            flags = flags or WRITE_FLAG
        }

        try {
            // releasing with flags we do not hold throws, hence taking them off the grant
            context.contentResolver.releasePersistableUriPermission(permission.uri, flags)
        } catch (e: Exception) {
            // nothing to do about it, and it will be retried on the next launch
        }
    }

    /** Remembers a grant until one of the stored lists names it. */
    @Synchronized
    internal fun markPending(uri: String) {
        pendingGrants.add(uri)
    }

    /**
     * Drops the pending grants [keep] has caught up with - those are reclaimable the ordinary way
     * from now on - and hands back the ones that are still in flight.
     */
    @Synchronized
    internal fun settlePending(keep: Set<String>): Set<String> {
        pendingGrants.removeAll(keep)

        return HashSet(pendingGrants)
    }
}
