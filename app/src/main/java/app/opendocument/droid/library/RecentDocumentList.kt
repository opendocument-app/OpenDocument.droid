package app.opendocument.droid.library

import app.opendocument.core.FileType
import app.opendocument.droid.document.ReadingPosition

/**
 * The ordering, de-duplication and capping rules of the recently opened documents list.
 *
 * Deliberately free of Android dependencies so it can be covered by plain JVM unit tests; in
 * production [RecentDocumentsUtil] adds the file and JSON handling around it.
 */
object RecentDocumentList {

    /**
     * How many documents to remember. Every entry holds a persisted uri permission, and those are
     * capped per package (128 before android 11, 512 from it), so this cannot grow without bound.
     */
    const val MAX_ENTRIES: Int = 32

    data class Entry(
        val filename: String,
        val uri: String,
        val lastOpenedAt: Long,
        val fileType: FileType? = null,
        val favorite: Boolean = false,
        val position: ReadingPosition? = null,
    )

    /**
     * The list after an [add] or an [insert], plus whatever fell off the end of it. The evicted
     * entries are handed back so their persisted uri permissions can be released again.
     */
    class Update internal constructor(val entries: List<Entry>, val evicted: List<Entry>)

    /**
     * Puts [entry] at the front of [current], newest first. An entry for the same uri that is
     * already in the list is replaced rather than duplicated, and anything past [max] is evicted.
     */
    fun add(current: List<Entry>, entry: Entry, max: Int = MAX_ENTRIES): Update {
        val entries = ArrayList<Entry>(current.size + 1)
        entries.add(entry)
        current.filterTo(entries) { it.uri != entry.uri }

        return cap(entries, max)
    }

    /**
     * [add] for a document opened just now, which keeps what was learned about it before: its type,
     * its star and where the reader was.
     */
    fun open(current: List<Entry>, filename: String, uri: String, openedAt: Long): Update {
        val known = current.firstOrNull { it.uri == uri }

        return add(
            current,
            Entry(
                filename,
                uri,
                openedAt,
                known?.fileType,
                known?.favorite ?: false,
                known?.position,
            ),
        )
    }

    /** Puts [position] on the entry for [uri], without moving it. Unchanged if there is none. */
    fun withPosition(current: List<Entry>, uri: String, position: ReadingPosition?): List<Entry> =
        current.map {
            if (it.uri == uri) it.copy(position = position) else it
        }

    /** Drops every entry for [uri]. Returns [current] unchanged if there is none. */
    fun remove(current: List<Entry>, uri: String): List<Entry> = current.filter { it.uri != uri }

    /** Restores [entry] at the clamped [index], removes duplicates, and enforces [max]. */
    fun insert(current: List<Entry>, entry: Entry, index: Int, max: Int = MAX_ENTRIES): Update {
        val entries = ArrayList<Entry>(current.size + 1)
        current.filterTo(entries) { it.uri != entry.uri }

        entries.add(index.coerceIn(0, entries.size), entry)

        return cap(entries, max)
    }

    /**
     * Keeps every favorite, the first entry - the document just opened - even past [max], and the
     * newest of the rest up to [max] in all. The others are handed back to be released.
     */
    private fun cap(entries: List<Entry>, max: Int): Update {
        val kept = entries.filterIndexed { index, entry -> index == 0 || entry.favorite }
        val dropped = (entries - kept.toSet()).drop(maxOf(max - kept.size, 0)).toSet()

        return Update(entries.filterNot { it in dropped }, dropped.toList())
    }
}
