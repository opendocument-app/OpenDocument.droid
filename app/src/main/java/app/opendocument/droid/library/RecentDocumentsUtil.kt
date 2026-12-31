package app.opendocument.droid.library

import android.content.Context
import android.net.Uri
import app.opendocument.core.FileType
import app.opendocument.droid.document.FileCache
import app.opendocument.droid.document.ReadingPosition
import app.opendocument.droid.files.JsonFileStore
import org.json.JSONObject

/**
 * Stores recent documents through [JsonFileStore] and [RecentDocumentList]. Synchronization
 * protects concurrent loader and landing-screen access.
 */
object RecentDocumentsUtil {

    private const val FILENAME = "recent_documents.json"

    private const val KEY_URI = "uri"
    private const val KEY_FILENAME = "filename"
    private const val KEY_FILE_TYPE = "fileType"
    private const val KEY_LAST_OPENED_AT = "lastOpenedAt"
    private const val KEY_FAVORITE = "favorite"
    private const val KEY_POSITION = "position"
    private const val KEY_TAB = "tab"
    private const val KEY_PAGE = "page"
    private const val KEY_PLACE = "place"

    /**
     * The recently opened documents, newest first.
     *
     * Returns an empty list when nothing was ever saved, rather than making every caller catch the
     * [java.io.FileNotFoundException] that reading a missing file throws.
     */
    @Synchronized
    fun getRecentDocuments(context: Context): List<RecentDocumentList.Entry> = read(context)

    /**
     * Records [uri] as the most recently opened document.
     *
     * @return the entries that fell out of the list, so [PersistedUriPermissions] can release the
     *   uri permissions they were holding.
     */
    @Synchronized
    fun addRecentDocument(
        context: Context,
        title: String?,
        uri: Uri,
    ): List<RecentDocumentList.Entry> {
        if (title == null) {
            return emptyList()
        }

        // documents copied into our own cache are reachable through the cache, not through the
        // uri we were handed, so remembering them would hand back a uri that no longer resolves
        if (FileCache.isCached(context, uri)) {
            return emptyList()
        }

        val update =
            RecentDocumentList.open(
                read(context),
                title,
                uri.toString(),
                System.currentTimeMillis(),
            )

        write(context, update.entries)

        return update.evicted
    }

    /** Record the type actually opened by core without reordering or reviving a removed entry. */
    @Synchronized
    fun setFileType(context: Context, uri: Uri, fileType: FileType) {
        val current = read(context)
        val updated = current.map {
            if (it.uri == uri.toString()) it.copy(fileType = fileType) else it
        }
        if (updated != current) write(context, updated)
    }

    /** Where the reader of [uri] was when they last left it, if it is in the list. */
    @Synchronized
    fun getReadingPosition(context: Context, uri: Uri): ReadingPosition? =
        read(context).firstOrNull { it.uri == uri.toString() }?.position

    /** Remembers where the reader of [uri] is, without reordering or reviving a removed entry. */
    @Synchronized
    fun setReadingPosition(context: Context, uri: Uri, position: ReadingPosition) {
        val current = read(context)
        val updated = RecentDocumentList.withPosition(current, uri.toString(), position)
        if (updated != current) write(context, updated)
    }

    /** Stars [uri] on the home screen, or takes its star away. */
    @Synchronized
    fun setFavorite(context: Context, uri: Uri, favorite: Boolean) {
        val current = read(context)
        val updated = current.map {
            if (it.uri == uri.toString()) it.copy(favorite = favorite) else it
        }
        if (updated != current) write(context, updated)
    }

    /**
     * Restores a removed document at its previous index. Returns entries evicted by the list limit.
     */
    @Synchronized
    fun restoreRecentDocument(
        context: Context,
        entry: RecentDocumentList.Entry,
        index: Int,
    ): List<RecentDocumentList.Entry> {
        val update = RecentDocumentList.insert(read(context), entry, index)

        write(context, update.entries)

        return update.evicted
    }

    /** Drops [uri] from the list. Does nothing if it is not in it. */
    @Synchronized
    fun removeRecentDocument(context: Context, uri: Uri) {
        val current = read(context)
        val remaining = RecentDocumentList.remove(current, uri.toString())

        if (remaining.size != current.size) {
            write(context, remaining)
        }
    }

    private fun read(context: Context): List<RecentDocumentList.Entry> {
        val entries =
            JsonFileStore.read(file(context)) { document ->
                val filename = document.optString(KEY_FILENAME, "")
                val uri = document.optString(KEY_URI, "")

                if (filename.isEmpty() || uri.isEmpty()) null
                else
                    RecentDocumentList.Entry(
                        filename,
                        uri,
                        document.optLong(KEY_LAST_OPENED_AT, 0),
                        // Names survive enum reordering; absent or newer values remain optional.
                        FileType.entries.firstOrNull {
                            it.name == document.optString(KEY_FILE_TYPE)
                        },
                        document.optBoolean(KEY_FAVORITE, false),
                        document.optJSONObject(KEY_POSITION)?.let(::readPosition),
                    )
            }

        // the file stays in the append order older versions wrote, so upgrading needs no
        // migration - the list is only turned around here, on the way out
        return entries.reversed()
    }

    private fun write(context: Context, entries: List<RecentDocumentList.Entry>) {
        JsonFileStore.write(file(context), entries.reversed().map(::writeEntry))
    }

    private fun file(context: Context) = context.getFileStreamPath(FILENAME)

    private fun writeEntry(entry: RecentDocumentList.Entry) =
        JSONObject().apply {
            put(KEY_URI, entry.uri)
            put(KEY_FILENAME, entry.filename)
            put(KEY_LAST_OPENED_AT, entry.lastOpenedAt)
            put(KEY_FILE_TYPE, entry.fileType?.name)
            if (entry.favorite) put(KEY_FAVORITE, true)
            entry.position?.let { put(KEY_POSITION, writePosition(it)) }
        }

    private fun readPosition(json: JSONObject): ReadingPosition {
        val tab = json.optInt(KEY_TAB, 0)
        val place =
            json.optJSONObject(KEY_PLACE)
                // 4.28 kept no more than the page
                ?: return ReadingPosition.atPage(
                    tab,
                    if (json.has(KEY_PAGE)) json.optInt(KEY_PAGE) else null,
                )

        return ReadingPosition(tab, place.toString())
    }

    private fun writePosition(position: ReadingPosition) =
        JSONObject().apply {
            put(KEY_TAB, position.tab)
            position.place?.let { put(KEY_PLACE, JSONObject(it)) }
        }
}
