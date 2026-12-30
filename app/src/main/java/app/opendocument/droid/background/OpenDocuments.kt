package app.opendocument.droid.background

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

/**
 * A document that is open. Only the ones on screen are loaded: any other is its cached copy, or the
 * [checkpoint] with its edits, until it is shown again.
 */
class OpenDocument(
    var uri: Uri,
    var persistentUri: Boolean,
    var file: IdentifiedFile,
    val id: String = UUID.randomUUID().toString(),
    /** When it was last on screen. */
    var seen: Long = System.currentTimeMillis(),
    var position: ReadingPosition? = null,
    /** Holds the edits it was left with. Null while it is on screen, where its page has them. */
    var checkpoint: String? = null,
) {
    /**
     * The checkpoint its edits go to while it is on screen, which may not exist yet. After its
     * window went, only until that is known.
     */
    var session: String? = null

    /** The app ended with it on screen: its edits are offered rather than just shown again. */
    var isLost = false

    /** The window that shows it. */
    var window: OpenDocuments.Window? = null

    /** Kept for this run only: after it, the file asks again. */
    var password: String? = null

    /** A signature drawn for it only - see [SignatureStore.Keep.DOCUMENT]. For this run too. */
    var signature: JSONArray? = null

    /** Whether the page on screen has edits no save has written. */
    var isDirty = false

    /** Whether it was left in the edit mode. */
    var wasEditing = false

    /** The original is no longer what is open here, which is told once. */
    var originChanged = false

    /** When the original had last changed as it was read, or null where unknown. */
    var modified: Long? = null

    /** The edits it was left with could not be kept, and nobody was there to be told. */
    var hasLostEdits = false

    val hasUnsavedEdits: Boolean
        get() = isDirty || checkpoint != null
}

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
        for (document in all(context).filter { it.checkpoint == checkpoint }) {
            document.checkpoint = null
            document.isLost = false
        }
        changed(context)
    }

    fun add(context: Context, document: OpenDocument) {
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
    fun changed(context: Context) {
        val json = JSONArray(all(context).map { toJson(it) }).toString()
        val file = file(context)
        writer.execute {
            try {
                val next = File(file.path + ".next")
                next.writeText(json)
                next.renameTo(file)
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

    private fun read(context: Context): MutableList<OpenDocument> =
        try {
            val json = JSONArray(file(context).readText())
            (0 until json.length())
                .mapNotNull { fromJson(json.getJSONObject(it)) }
                .onEach { document ->
                    val left = document.session
                    document.session = null
                    if (
                        document.checkpoint == null &&
                            left != null &&
                            CheckpointStore.of(context).read(left) != null
                    ) {
                        document.checkpoint = left
                        document.isLost = true
                    }
                }
                .toMutableList()
        } catch (_: Exception) {
            mutableListOf()
        }

    private fun toJson(document: OpenDocument): JSONObject =
        JSONObject()
            .put("id", document.id)
            .put("uri", document.uri.toString())
            .put("persistentUri", document.persistentUri)
            .put("cacheUri", document.file.cacheUri.toString())
            .put("filename", document.file.filename)
            .put("mimeType", document.file.mimeType)
            .put("extension", document.file.extension)
            .put("seen", document.seen)
            .put("tab", document.position?.tab)
            .put("place", document.position?.place)
            .put("checkpoint", document.checkpoint)
            .put("session", document.session)
            .put("lost", document.isLost)
            .put("modified", document.modified)

    private fun fromJson(json: JSONObject): OpenDocument? =
        try {
            OpenDocument(
                    Uri.parse(json.getString("uri")),
                    json.getBoolean("persistentUri"),
                    IdentifiedFile(
                        Uri.parse(json.getString("cacheUri")),
                        json.getString("filename"),
                        json.stringOrNull("mimeType"),
                        json.stringOrNull("extension"),
                    ),
                    json.getString("id"),
                    json.getLong("seen"),
                    if (json.has("tab"))
                        ReadingPosition(json.getInt("tab"), json.stringOrNull("place"))
                    else null,
                    json.stringOrNull("checkpoint"),
                )
                .apply {
                    session = json.stringOrNull("session")
                    isLost = json.optBoolean("lost")
                    modified = if (json.has("modified")) json.getLong("modified") else null
                }
        } catch (_: Exception) {
            null
        }
}
