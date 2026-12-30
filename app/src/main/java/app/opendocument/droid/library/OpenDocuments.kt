package app.opendocument.droid.library

import android.content.Context
import android.net.Uri
import app.opendocument.droid.document.DocumentLoader
import app.opendocument.droid.document.FileCache
import app.opendocument.droid.files.JsonFileStore
import java.io.File
import java.util.concurrent.Executors

/** The open documents of every window, the first opened first. They outlive the process. */
object OpenDocuments {

    /** On a phone, one without unsaved edits closes itself after this long unseen. */
    const val MAX_UNSEEN_MS = 24L * 60 * 60 * 1000

    private const val FILENAME = "open.json"

    /** One of the app's windows. A document is on screen in one of them at a time. */
    interface Window {
        /** Another window shows [id], or [discard]s it. [onLeft] hears whether it can. */
        fun handOver(id: String, discard: Boolean, onLeft: (Boolean) -> Unit)
    }

    private val writer = Executors.newSingleThreadExecutor()
    private val listeners = mutableSetOf<() -> Unit>()

    /** Read by the loaders' threads too, see [FileCache]. */
    private var entries: MutableList<OpenDocument>? = null

    @Synchronized fun all(context: Context): List<OpenDocument> = entries(context).toList()

    fun byId(context: Context, id: String?): OpenDocument? =
        if (id == null) null else all(context).firstOrNull { it.id == id }

    fun find(context: Context, uri: Uri): OpenDocument? {
        val readable = DocumentLoader.readableUri(uri)
        return all(context).firstOrNull { it.uri == readable }
    }

    /** The checkpoints that belong to open documents other than [id], not those to ask about. */
    fun checkpoints(context: Context, id: String? = null): List<String> =
        all(context)
            .filter { it.id != id && !it.isLost }
            .flatMap { listOfNotNull(it.checkpoint, it.session) }

    /** The edits kept as [checkpoint] are given up. */
    fun forgetCheckpoint(context: Context, checkpoint: String) {
        all(context).filter { it.checkpoint == checkpoint }.forEach { it.forgetEdits() }
    }

    fun add(context: Context, document: OpenDocument) {
        follow(context, document)
        synchronized(this) { entries(context).add(document) }
        changed(context)
    }

    /** Lets go of [id], which keeps its place among the recent documents. */
    fun remove(context: Context, id: String?) {
        val removed = synchronized(this) { entries(context).removeAll { it.id == id } }
        if (removed) {
            changed(context)
        }
    }

    /** Closes the ones nobody looked at for [MAX_UNSEEN_MS]. Never one with unsaved edits. */
    fun expire(context: Context, now: Long) {
        val removed =
            synchronized(this) {
                entries(context).removeAll {
                    !it.hasUnsavedEdits && it.window == null && now - it.seen > MAX_UNSEEN_MS
                }
            }
        if (removed) {
            changed(context)
        }
    }

    fun clear(context: Context) {
        synchronized(this) { entries(context).clear() }
        changed(context)
    }

    /** Stores the list and tells whoever shows it. */
    private fun changed(context: Context) {
        val entries = all(context).map { it.toJson() }
        val file = file(context)
        writer.execute {
            try {
                JsonFileStore.write(file, entries)
            } catch (_: Exception) {
                // storage is full: the list lasts as long as the process
            }
        }

        listeners.toList().forEach { it() }
    }

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    private fun entries(context: Context): MutableList<OpenDocument> =
        entries ?: read(context).also { entries = it }

    private fun file(context: Context) = File(context.applicationContext.noBackupFilesDir, FILENAME)

    private fun read(context: Context): MutableList<OpenDocument> {
        val checkpoints = CheckpointStore.of(context)

        return JsonFileStore.read(file(context), OpenDocument::fromJson)
            .onEach { document ->
                document.recover { checkpoints.read(it) != null }
                follow(context, document)
            }
            .toMutableList()
    }

    private fun follow(context: Context, document: OpenDocument) {
        val app = context.applicationContext
        document.onChanged = { changed(app) }
    }
}
