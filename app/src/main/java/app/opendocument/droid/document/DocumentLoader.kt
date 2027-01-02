package app.opendocument.droid.document

import android.app.Application
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.lifecycle.AndroidViewModel
import app.opendocument.core.OdrException
import app.opendocument.droid.files.StreamUtil
import app.opendocument.droid.library.Checkpoint
import app.opendocument.droid.library.CheckpointStore
import app.opendocument.droid.library.Origin
import app.opendocument.droid.library.PersistedUriPermissions
import app.opendocument.droid.library.RecentDocumentsUtil
import app.opendocument.droid.nonfree.AnalyticsConstants
import app.opendocument.droid.nonfree.AnalyticsManager
import app.opendocument.droid.nonfree.CrashManager
import java.io.File
import java.io.IOException

/**
 * Activity-scoped loader. Caches and renders documents on a worker thread, then delivers results on
 * the main thread.
 */
class DocumentLoader(application: Application) : AndroidViewModel(application) {

    private val context = application

    private val mainHandler = Handler(Looper.getMainLooper())

    private val backgroundThread =
        HandlerThread(DocumentLoader::class.java.simpleName).apply { start() }

    private val backgroundHandler = Handler(backgroundThread.looper)

    private val crashManager = CrashManager().apply { initialize() }

    private val analyticsManager = AnalyticsManager().apply { initialize(context) }

    private val fileIdentifier = FileIdentifier(crashManager)

    private val coreLoader = CoreLoader(context, crashManager)

    private val documentSaver = DocumentSaver(context, crashManager)

    /**
     * Where the outcomes go. `DocumentFragment` attaches both before it asks for anything, so an
     * outcome arriving with nothing to hand it to means the fragment went away mid-load - see
     * [deliver].
     */
    var loadListener: LoadListener? = null
    var saveListener: SaveListener? = null

    init {
        // posted, not called: loading the native library is not work for the thread putting the
        // first frame up, and everything that reaches the core is posted to this one anyway
        backgroundHandler.post { coreLoader.initialize() }
    }

    fun load(request: DocumentRequest) {
        backgroundHandler.post { loadSync(request) }
    }

    /**
     * Re-renders the cached file after a password, a margin change, or discarded edits. It does not
     * read the provider again or change the ordering of recents. [restorePosition] is for a
     * document that has not been shown yet, so where its reader last left it still applies.
     */
    fun reload(request: DocumentRequest, file: IdentifiedFile, restorePosition: Boolean = false) {
        backgroundHandler.post { renderSync(request, file, restorePosition) }
    }

    /**
     * Opens [checkpoint] as the document [request] names, and looks whether the original changed.
     * One that [hasChanged] before stays so.
     */
    fun restore(request: DocumentRequest, checkpoint: Checkpoint, hasChanged: Boolean = false) {
        backgroundHandler.post { restoreSync(request, checkpoint, hasChanged) }
    }

    /**
     * Shows a document again of which [file] is the copy. The original is read again where it
     * changed since, or where the copy [isOutdated]; the copy stays where that cannot be shown.
     */
    fun reopen(request: DocumentRequest, file: IdentifiedFile, isOutdated: Boolean) {
        backgroundHandler.post { reopenSync(request, file, isOutdated) }
    }

    /** Tells where the original is no longer the file that [document] was opened from. */
    fun checkOriginal(document: LoadedDocument, onChanged: () -> Unit) {
        backgroundHandler.post {
            if (hasOriginalChanged(document)) {
                mainHandler.post(onChanged)
            }
        }
    }

    private fun hasOriginalChanged(document: LoadedDocument): Boolean {
        val uri = readableUri(document.request.uri)
        val checkpoint = document.request.checkpoint
        // a page that stays after a save is of an older copy, as is a checkpoint
        val origin =
            document.request.written
                ?: checkpoint?.let { CheckpointStore.of(context).read(it)?.origin }
        val copy = FileCache.getCacheFile(context, document.file.cacheUri)
        val hasChanged =
            if (origin != null) {
                hasChanged(uri, origin.size, origin.modified) { origin.sha256 }
            } else {
                copy
                    ?.takeIf { checkpoint == null }
                    ?.let {
                        hasChanged(uri, it.length(), document.request.modified) {
                            CheckpointStore.sha256(it)
                        }
                    }
            }

        return hasChanged == true
    }

    private fun reopenSync(request: DocumentRequest, file: IdentifiedFile, isOutdated: Boolean) {
        val copy = FileCache.getCacheFile(context, file.cacheUri)?.takeIf { it.exists() }
        if (copy == null) {
            loadSync(request)
            return
        }

        val uri = readableUri(request.uri)
        val modified = request.modified
        val hasChanged =
            isOutdated ||
                hasChanged(uri, copy.length(), modified) { CheckpointStore.sha256(copy) } == true
        if (!hasChanged) {
            renderSync(request, file, restorePosition = false)
            return
        }

        // it is not the original any more, so a save has to ask where to
        val showCopy = {
            request.modified = modified
            request.originChanged = true
            renderSync(request, file, restorePosition = false)
        }
        val original =
            try {
                request.modified = CheckpointStore.lastModified(context, uri)
                request.written = null
                fileIdentifier.identify(context, uri, FileCache.store(context, uri))
            } catch (e: Throwable) {
                crashManager.log(e)
                showCopy()
                return
            }
        renderSync(request, original, restorePosition = false, orElse = showCopy)
    }

    private fun restoreSync(
        request: DocumentRequest,
        checkpoint: Checkpoint,
        hasChanged: Boolean,
    ) {
        val file =
            try {
                val origin = checkpoint.origin
                request.modified = origin.modified
                val changed =
                    hasChanged(checkpoint.uri, origin.size, origin.modified) { origin.sha256 }
                request.originChanged = hasChanged || changed == true
                request.originMissing = changed == null
                IdentifiedFile(
                    FileCache.getCacheFileUri(
                        context,
                        FileCache.storeCopy(context, checkpoint.document),
                    ),
                    checkpoint.filename,
                    checkpoint.mimeType,
                    checkpoint.extension,
                )
            } catch (e: Throwable) {
                failed("restore_error", null, request, e)
                deliver(::loadListener) { it.onError(request, null, e) }

                return
            }

        renderSync(request, file, restorePosition = false)
    }

    /**
     * Whether [uri] is no longer the file of this [size], [modified] then, with this [sha256]. Read
     * whole where its provider does not say that both are the same. Null where it cannot be read.
     */
    private fun hasChanged(
        uri: Uri,
        size: Long,
        modified: Long?,
        sha256: () -> String,
    ): Boolean? {
        val now = CheckpointStore.lastModified(context, uri)
        if (modified != null && modified == now && CheckpointStore.size(context, uri) == size) {
            return false
        }

        val copy = File.createTempFile("original", null, context.cacheDir)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: return null
            StreamUtil.copy(input, copy)

            return copy.length() != size || CheckpointStore.sha256(copy) != sha256()
        } catch (_: Exception) {
            return if (modified != null && now != null && modified != now) true else null
        } finally {
            copy.delete()
        }
    }

    /** Remembers [position] with [request]'s recent entry, for when it is opened again. */
    fun rememberPosition(request: DocumentRequest, position: ReadingPosition) {
        if (!request.persistentUri) {
            return
        }

        backgroundHandler.post {
            try {
                RecentDocumentsUtil.setReadingPosition(
                    context,
                    readableUri(request.uri),
                    position,
                )
            } catch (e: IOException) {
                crashManager.log(e)
            }
        }
    }

    /** Lets go of the document that is served, once its page is gone. */
    fun release() {
        backgroundHandler.post { coreLoader.close() }
    }

    /** [kept] is the document with its edits, where a checkpoint has them and no [payload]. */
    fun save(document: LoadedDocument, target: Uri, payload: String?, kept: File? = null) {
        backgroundHandler.post { saveSync(document, target, payload, kept) }
    }

    /**
     * Copies the cached document to a file named after it, for handing to another app, and answers
     * on the main thread. Null where the copy failed.
     *
     * On the background thread: a copy is as long as the document is big.
     */
    fun copyForHandover(file: IdentifiedFile, onCopied: (Uri?) -> Unit) {
        backgroundHandler.post {
            val handoverUri =
                try {
                    val cacheFile = checkNotNull(FileCache.getCacheFile(context, file.cacheUri))
                    val handoverFile =
                        FileCache.handoverFile(cacheFile, file.filename, file.extension)

                    // a document opened back into this app is already the copy, and
                    // copying it onto itself empties it
                    if (cacheFile != handoverFile) {
                        StreamUtil.copy(cacheFile, handoverFile)
                    }

                    FileCache.getCacheFileUri(context, handoverFile)
                } catch (e: Throwable) {
                    crashManager.log(e)

                    null
                }

            mainHandler.post { onCopied(handoverUri) }
        }
    }

    private fun loadSync(request: DocumentRequest) {
        val uri = readableUri(request.uri)

        // before it is read: what changes in between is noticed later
        request.modified = CheckpointStore.lastModified(context, uri)
        request.written = null
        val file =
            try {
                fileIdentifier.identify(context, uri, FileCache.store(context, uri))
            } catch (e: Throwable) {
                failed("load_error", null, request, e)

                // a document that cannot be read is not one the recent list should offer again
                try {
                    RecentDocumentsUtil.removeRecentDocument(context, uri)
                } catch (e1: Exception) {
                    crashManager.log(e1)
                }

                deliver(::loadListener) { it.onError(request, null, e) }

                return
            }

        remember(request, uri, file)

        renderSync(request, file, restorePosition = true)
    }

    /** [orElse] shows something else where [file] cannot be shown. */
    private fun renderSync(
        request: DocumentRequest,
        file: IdentifiedFile,
        restorePosition: Boolean,
        orElse: (() -> Unit)? = null,
    ) {
        try {
            val hosted = coreLoader.render(request, file)
            val position =
                if (restorePosition && request.persistentUri)
                    RecentDocumentsUtil.getReadingPosition(context, readableUri(request.uri))
                else null
            if (request.persistentUri) {
                try {
                    RecentDocumentsUtil.setFileType(
                        context,
                        readableUri(request.uri),
                        hosted.fileType,
                    )
                } catch (e: IOException) {
                    crashManager.log(e)
                }

                hosted.thumbnail?.let {
                    DocumentThumbnails.storeCarried(context, readableUri(request.uri), it)
                }
            }

            report("load_success", file)

            val document = hosted.loaded(request, file)
            deliver(::loadListener) { it.onLoadSuccess(document, position) }
        } catch (e: CoreFiles.UndecryptableFile) {
            encrypted(request, file, e, canDecrypt = false)
        } catch (e: OdrException.FileEncrypted) {
            encrypted(request, file, e)
        } catch (e: OdrException.WrongPassword) {
            encrypted(request, file, e)
        } catch (e: OdrException.DecryptionFailed) {
            encrypted(request, file, e)
        } catch (e: CoreServer.NetworkDenied) {
            // the user's setting, not a bug: reported, not logged as a crash
            report("load_error_network_denied", file)

            deliver(::loadListener) { it.onError(request, file, e) }
        } catch (e: Throwable) {
            failed("load_odf_error", file, request, e)

            if (orElse != null) {
                orElse()
            } else if (SupportedDocumentTypes.isRenderedByCore(file.mimeType)) {
                // the core names the format and still said no, so the file is what is wrong,
                // not the format
                deliver(::loadListener) { it.onError(request, file, e) }
            } else {
                deliver(::loadListener) { it.onUnsupported(request, file) }
            }
        }
    }

    private fun encrypted(
        request: DocumentRequest,
        file: IdentifiedFile,
        error: Throwable,
        canDecrypt: Boolean = true,
    ) {
        failed("load_error_encrypted", file, request, error)
        // a picture taken before it had a password would show what the password guards
        DocumentThumbnails.delete(context, readableUri(request.uri))

        deliver(::loadListener) { it.onEncrypted(request, file, canDecrypt) }
    }

    /**
     * Records the document in the recent list, under the uri that was actually opened rather than
     * the request's own spelling of it - see [readableUri].
     */
    private fun remember(request: DocumentRequest, uri: Uri, file: IdentifiedFile) {
        if (!request.persistentUri) {
            return
        }

        try {
            val evicted = RecentDocumentsUtil.addRecentDocument(context, file.filename, uri)
            if (evicted.isNotEmpty()) {
                // stay well below the per package grant limit
                PersistedUriPermissions.prune(context)
            }
        } catch (e: IOException) {
            crashManager.log(e)
        }
    }

    private fun saveSync(
        document: LoadedDocument,
        target: Uri,
        payload: String?,
        kept: File?,
    ) {
        try {
            // once that was said, the user may still pick the original
            val isOriginal = target == document.request.uri && !document.request.originChanged
            if (isOriginal && hasOriginalChanged(document)) {
                deliver(::saveListener) { it.onOriginalChanged(document) }

                return
            }

            var complete = true
            val saved = documentSaver.save(document, target, payload, kept) { complete = false }
            if (target == document.request.uri) {
                document.request.written = saved
            }

            report("save_success", document.file)

            deliver(::saveListener) { it.onSaveSuccess(document, target, saved, complete) }
        } catch (e: Throwable) {
            failed("save_error", document.file, document.request, e)

            deliver(::saveListener) { it.onSaveError(document, target) }
        }
    }

    private fun report(event: String, file: IdentifiedFile?) {
        analyticsManager.report(event, AnalyticsConstants.PARAM_CONTENT_TYPE, file?.mimeType)
    }

    private fun failed(
        event: String,
        file: IdentifiedFile?,
        request: DocumentRequest,
        error: Throwable,
    ) {
        report(event, file)
        crashManager.log(error, request.uri)
    }

    /** Delivers [outcome] on the main thread. Drops results when no listener remains. */
    private fun <T : Any> deliver(to: () -> T?, outcome: (T) -> Unit) {
        mainHandler.post {
            val listener = to()
            if (listener == null) {
                crashManager.log(RuntimeException("missing listener"))

                return@post
            }

            outcome(listener)
        }
    }

    override fun onCleared() {
        loadListener = null
        saveListener = null

        // posted, not called: the teardown must not race a load still on the thread
        backgroundHandler.post { coreLoader.close() }

        // quitSafely, not quit: quit() would drop the teardown just posted
        backgroundThread.quitSafely()
    }

    interface LoadListener {

        /** [position] is where the reader last left this document, for a fresh open only. */
        fun onLoadSuccess(document: LoadedDocument, position: ReadingPosition?)

        /**
         * The document needs a password, or the one it was given was wrong. [canDecrypt] is false
         * where odrcore cannot decrypt the format at all, so there is nothing to prompt for.
         */
        fun onEncrypted(request: DocumentRequest, file: IdentifiedFile, canDecrypt: Boolean)

        /** Not a format the core renders, so nothing is ever going to show it. */
        fun onUnsupported(request: DocumentRequest, file: IdentifiedFile)

        /** [file] is null when the document could not be read at all. */
        fun onError(request: DocumentRequest, file: IdentifiedFile?, error: Throwable)
    }

    interface SaveListener {

        /**
         * [saved] is what [target] holds now. [complete] is false where the core refused some
         * edits, which are not in the file.
         */
        fun onSaveSuccess(
            document: LoadedDocument,
            target: Uri,
            saved: Origin,
            complete: Boolean,
        )

        /** Nothing was written: the original is no longer the file that was opened. */
        fun onOriginalChanged(document: LoadedDocument)

        /** [target] is null when the page could not hand over its edits. */
        fun onSaveError(document: LoadedDocument, target: Uri?)
    }

    companion object {
        /**
         * Uris reach us spelled `/./content://...`, which resolves to nothing. Only what is opened
         * is corrected; the request keeps the spelling it was handed, which is what the reopen
         * offer and the abandoned-load check compare against.
         */
        fun readableUri(uri: Uri): Uri {
            val value = uri.toString()

            return if (value.startsWith("/./")) Uri.parse(value.substring(2)) else uri
        }
    }
}
