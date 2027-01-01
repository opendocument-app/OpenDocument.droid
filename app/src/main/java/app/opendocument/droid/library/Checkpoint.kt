package app.opendocument.droid.library

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import app.opendocument.droid.document.EditingKind
import app.opendocument.droid.document.ReadingPosition
import app.opendocument.droid.files.stringOrNull
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import org.json.JSONObject

/** The file edits were made in, as it was when it was opened. [modified] is null where unknown. */
class Origin(val size: Long, val modified: Long?, val sha256: String)

/**
 * A document with edits no save has written yet: [document] is the whole file with them, in its own
 * format, and with its password where it has one ([encrypted]).
 */
class Checkpoint(
    val id: String,
    val uri: Uri,
    val persistentUri: Boolean,
    val filename: String,
    val mimeType: String?,
    val extension: String?,
    val encrypted: Boolean,
    val editing: EditingKind,
    val origin: Origin,
    val position: ReadingPosition?,
    val time: Long,
    val document: File,
    /** Tells which edits it has, where they were large - see [CheckpointStore.markOf]. */
    val payloadMark: String? = null,
)

/**
 * The checkpoints, a folder for each document being edited. They are in the no-backup folder, and
 * never touch the user's file. Blocking: called on [Checkpoints]' thread.
 */
class CheckpointStore(private val root: File) {

    /** Every whole checkpoint, the newest first. */
    fun list(): List<Checkpoint> =
        root.listFiles().orEmpty().mapNotNull { read(it.name) }.sortedByDescending { it.time }

    fun read(id: String): Checkpoint? =
        try {
            val directory = File(root, id)
            val json = JSONObject(File(directory, DESCRIPTION).readText())
            val origin = json.getJSONObject("origin")
            Checkpoint(
                    id,
                    Uri.parse(json.getString("uri")),
                    json.getBoolean("persistentUri"),
                    json.getString("filename"),
                    json.stringOrNull("mimeType"),
                    json.stringOrNull("extension"),
                    json.getBoolean("encrypted"),
                    EditingKind.valueOf(json.getString("editing")),
                    Origin(
                        origin.getLong("size"),
                        if (origin.isNull("modified")) null else origin.getLong("modified"),
                        origin.getString("sha256"),
                    ),
                    if (json.isNull("tab")) null
                    else ReadingPosition(json.getInt("tab"), json.stringOrNull("place")),
                    json.getLong("time"),
                    File(directory, json.getString("document")),
                    json.stringOrNull("payloadMark"),
                )
                .takeIf { it.document.isFile }
        } catch (_: Exception) {
            null
        }

    /**
     * Keeps what [writeDocument] writes under the path prefix it is given, described by [describe].
     * The one before stays until the new one is complete.
     */
    fun write(id: String, writeDocument: (String) -> File, describe: (File) -> Checkpoint) {
        val directory = File(root, id)
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("cannot create $directory")
        }

        val name = "document-" + System.nanoTime()
        try {
            val document = writeDocument(File(directory, name).path)
            RandomAccessFile(document, "rw").use { it.fd.sync() }

            val description = File(directory, "$name.json")
            FileOutputStream(description).use {
                it.write(toJson(describe(document)).toString().toByteArray())
                it.fd.sync()
            }
            // the moment the new one takes over
            if (!description.renameTo(File(directory, DESCRIPTION))) {
                throw IOException("cannot replace the checkpoint in $directory")
            }

            directory.listFiles().orEmpty().forEach {
                if (it != document && it.name != DESCRIPTION) it.delete()
            }
        } catch (e: Throwable) {
            directory.listFiles().orEmpty().forEach {
                if (it.name.startsWith(name)) it.delete()
            }

            throw e
        }
    }

    /** Puts edits that could not be applied beside the last good checkpoint. */
    fun keepPayload(id: String, payload: String) {
        val directory = File(root, id)
        directory.mkdirs()
        File(directory, PAYLOAD).writeText(payload)
    }

    fun delete(id: String) {
        File(root, id).deleteRecursively()
    }

    fun clear() {
        root.deleteRecursively()
    }

    /** Deletes what nobody asked for in [MAX_AGE_MS], but not [except]. */
    fun expire(now: Long, except: Collection<String> = emptyList()) {
        for (directory in root.listFiles().orEmpty().filter { it.name !in except }) {
            val time = read(directory.name)?.time ?: directory.lastModified()
            if (now - time > MAX_AGE_MS) {
                directory.deleteRecursively()
            }
        }
    }

    private fun toJson(checkpoint: Checkpoint): JSONObject =
        JSONObject()
            .put("uri", checkpoint.uri.toString())
            .put("persistentUri", checkpoint.persistentUri)
            .put("filename", checkpoint.filename)
            .put("mimeType", checkpoint.mimeType ?: JSONObject.NULL)
            .put("extension", checkpoint.extension ?: JSONObject.NULL)
            .put("encrypted", checkpoint.encrypted)
            .put("editing", checkpoint.editing.name)
            .put(
                "origin",
                JSONObject()
                    .put("size", checkpoint.origin.size)
                    .put("modified", checkpoint.origin.modified ?: JSONObject.NULL)
                    .put("sha256", checkpoint.origin.sha256),
            )
            .put("tab", checkpoint.position?.tab ?: JSONObject.NULL)
            .put("place", checkpoint.position?.place ?: JSONObject.NULL)
            .put("time", checkpoint.time)
            .put("document", checkpoint.document.name)
            .put("payloadMark", checkpoint.payloadMark)

    companion object {
        const val MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000

        private const val DESCRIPTION = "checkpoint.json"
        private const val PAYLOAD = "payload.json"

        /** In characters, of two bytes each. All the saved state of a window has to fit in 1 MB. */
        private const val LARGE_PAYLOAD = 64 * 1024

        /** Stands for a [payload] too large for the saved state. Null for any other. */
        fun markOf(payload: String): String? =
            if (payload.length > LARGE_PAYLOAD) "${payload.length}-${payload.hashCode()}" else null

        fun of(context: Context): CheckpointStore =
            CheckpointStore(File(context.noBackupFilesDir, "checkpoints"))

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }

            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        /** When [uri] last changed, where its provider says so. */
        fun lastModified(context: Context, uri: Uri): Long? =
            ask(context, uri, DocumentsContract.Document.COLUMN_LAST_MODIFIED)

        /** How long [uri] is, where its provider says so. */
        fun size(context: Context, uri: Uri): Long? = ask(context, uri, OpenableColumns.SIZE)

        private fun ask(context: Context, uri: Uri, column: String): Long? =
            try {
                context.contentResolver
                    .query(
                        uri,
                        arrayOf(column),
                        null,
                        null,
                        null,
                    )
                    ?.use { cursor ->
                        // some providers answer more columns than they are asked for
                        val index = cursor.getColumnIndex(column)
                        if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index))
                            cursor.getLong(index)
                        else null
                    }
            } catch (_: Exception) {
                null
            }
    }
}
