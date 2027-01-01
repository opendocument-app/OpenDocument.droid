package app.opendocument.droid.document

import android.content.Context
import android.net.Uri
import app.opendocument.droid.files.StreamUtil
import app.opendocument.droid.files.UriWriter
import app.opendocument.droid.library.CheckpointStore
import app.opendocument.droid.library.Origin
import app.opendocument.droid.nonfree.CrashManager
import java.io.File

/** Saves on the loader thread with a backup of the target. Keeps the backup if rollback fails. */
class DocumentSaver(
    private val context: Context,
    private val crashManager: CrashManager,
) {

    /**
     * Saves [document] to [target].
     *
     * @param payload the edits or marks still only in the page, or null for a "full save" of the
     *   file as it is on disk.
     * @param kept the document with its edits, to be saved in place of the cached one.
     * @param onDropped runs where the core refused some of the edits, and the file is saved without
     *   them.
     * @return what [target] holds now.
     */
    fun save(
        document: LoadedDocument,
        target: Uri,
        payload: String?,
        kept: File? = null,
        onDropped: () -> Unit = {},
    ): Origin {
        // only the edited file is ours to remove afterwards - the other branch hands back the
        // cache file of the document that is still open
        var edited: File? = null
        var backup: File? = null
        var backupIsTheLastCopy = false

        try {
            val cachedFile =
                checkNotNull(FileCache.getCacheFile(context, document.file.cacheUri)) {
                    "not a cached file: " + document.file.cacheUri
                }

            // without edits a "full save" from the main UI
            val fileToSave =
                if (payload == null) kept ?: cachedFile
                else
                    EditWriter.write(
                            cachedFile.path,
                            document.request.password,
                            document.file.filename,
                            document.editing,
                            payload,
                            File(FileCache.getCacheDirectory(cachedFile), "edited").path,
                            onDropped,
                        )
                        .also { edited = it }

            // the write goes straight into the user's own document, so keep what is there
            // until the new content has landed whole
            backup = backUp(target)

            try {
                if (!writeTo(target, fileToSave)) {
                    crashManager.log("saved without truncating: $target")
                }
            } catch (e: Throwable) {
                backupIsTheLastCopy = !restore(target, backup)

                throw e
            }

            return Origin(
                fileToSave.length(),
                CheckpointStore.lastModified(context, DocumentLoader.readableUri(target)),
                CheckpointStore.sha256(fileToSave),
            )
        } finally {
            edited?.delete()

            // if the rollback did not get the old content back in, this copy is all that is
            // left of it - leave it in the cache rather than finishing the job
            if (!backupIsTheLastCopy) {
                backup?.let { FileCache.deleteCacheFile(it) }
            }
        }
    }

    /** Copies [source] over [uri]. False if the provider would not truncate first. */
    private fun writeTo(uri: Uri, source: File): Boolean =
        UriWriter.write(context, uri, source) { crashManager.log(it, uri) }

    /** What [uri] holds right now, so a half finished write can be rolled back. */
    private fun backUp(uri: Uri): File? {
        val backup = FileCache.createCacheFile(context)

        return try {
            val input =
                checkNotNull(context.contentResolver.openInputStream(uri)) { "cannot read $uri" }
            StreamUtil.copy(input, backup)

            if (backup.length() > 0) {
                backup
            } else {
                // a document that was just created has nothing worth keeping
                FileCache.deleteCacheFile(backup)

                null
            }
        } catch (e: Throwable) {
            // unreadable target: no worse than before, the save just cannot be rolled back
            crashManager.log(e, uri)
            FileCache.deleteCacheFile(backup)

            null
        }
    }

    /**
     * Puts [backup] back into [uri]. False if the old content could not be restored, including a
     * write that did not truncate and so left the tail of the failed save behind it.
     */
    private fun restore(uri: Uri, backup: File?): Boolean {
        if (backup == null) {
            return false
        }

        return try {
            writeTo(uri, backup)
        } catch (e: Throwable) {
            crashManager.log(e, uri)

            false
        }
    }
}
