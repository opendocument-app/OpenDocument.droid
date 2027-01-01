package app.opendocument.droid.library

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.opendocument.droid.document.DocumentLoader
import app.opendocument.droid.document.EditWriter
import app.opendocument.droid.document.FileCache
import app.opendocument.droid.document.LoadedDocument
import app.opendocument.droid.document.ReadingPosition
import app.opendocument.droid.nonfree.CrashManager
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

/**
 * Writes checkpoints on a thread of its own, which outlives the screen: the last one is written as
 * the app goes to the background.
 */
object Checkpoints {

    /** Below this a document is never too large to be kept. */
    private const val LARGE_BYTES = 128L * 1024 * 1024

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /**
     * The edits of one opened document. One [restored] goes on with the checkpoint of that id, and
     * is unsaved from the start. [origin] is the file the edits are made in, where that is not the
     * copy they are applied to.
     */
    class Session(restored: String? = null, origin: Origin? = null) {

        val id: String = restored ?: UUID.randomUUID().toString()
        val isRestored = restored != null

        /** Only touched on [worker]. */
        internal var origin: Origin? = origin
        internal var isDeleted = false

        /** The length and hash of what was kept last. */
        internal var keptPayload: Pair<Int, Int>? = null

        /** Set where the core refused some of those edits, and the rest was kept without them. */
        internal var keptError: Throwable? = null

        /** When the last good one was written, or else when the document was opened. */
        @Volatile
        var lastGood: Long = System.currentTimeMillis()
            internal set
    }

    /** The documents on screen go on with these, whoever else asks for them to be deleted. */
    private val inUse = CopyOnWriteArraySet<Session>()

    fun hold(session: Session) {
        inUse += session
    }

    fun release(session: Session) {
        inUse -= session
    }

    private fun idsInUse(): List<String> = inUse.map { it.id }

    /** Pages that still owe the edits they were left with, and the searches waiting for them. */
    private var expected = 0
    private val waiting = mutableListOf<() -> Unit>()

    /** Lets [find] wait for a checkpoint about to be handed in, until the result is called. */
    fun expectOne(): () -> Unit {
        expected++

        return {
            expected--
            if (expected == 0) {
                val ready = waiting.toList()
                waiting.clear()
                ready.forEach { it() }
            }
        }
    }

    /** Tells whether there is a checkpoint [id], once nothing is being written, or about to be. */
    fun isKept(context: Context, id: String, onAnswer: (Boolean) -> Unit) {
        if (expected > 0) {
            waiting += { isKept(context, id, onAnswer) }
            return
        }

        val store = CheckpointStore.of(context)
        worker.execute {
            val isKept = store.read(id) != null
            main.post { onAnswer(isKept) }
        }
    }

    /** Calls [onSettled] once nothing is being written, or about to be. */
    fun settle(onSettled: () -> Unit) {
        if (expected > 0) {
            waiting += { settle(onSettled) }
        } else {
            worker.execute { main.post(onSettled) }
        }
    }

    /** What a finished checkpoint tells, on the main thread. */
    class Outcome(val error: Throwable?, val millis: Long)

    /** Deletes what is too old. A document that is still open keeps its edits. */
    fun expire(context: Context) {
        val store = CheckpointStore.of(context)
        val open = OpenDocuments.all(context).flatMap { listOfNotNull(it.checkpoint, it.session) }
        worker.execute { store.expire(System.currentTimeMillis(), open + idsInUse()) }
    }

    /** Applies [payload] to [document] as it was opened, and keeps the result. */
    fun keep(
        context: Context,
        session: Session,
        document: LoadedDocument,
        payload: String,
        position: ReadingPosition?,
        crashManager: CrashManager,
        onDone: (Outcome) -> Unit,
    ) {
        val app = context.applicationContext
        worker.execute {
            val start = SystemClock.elapsedRealtime()
            val mark = payload.length to payload.hashCode()
            val store = CheckpointStore.of(app)
            val isKept = session.keptPayload == mark && store.read(session.id) != null
            if (session.isDeleted || isKept) {
                val error = session.keptError.takeIf { !session.isDeleted }
                main.post { onDone(Outcome(error, 0)) }
                return@execute
            }

            val error =
                try {
                    val isComplete = write(app, store, session, document, payload, position)
                    session.keptPayload = mark
                    session.keptError =
                        if (isComplete) null else IOException("the core refused some edits")
                    if (isComplete) {
                        session.lastGood = System.currentTimeMillis()
                    } else {
                        keepPayload(store, session, document, payload)
                    }

                    session.keptError
                } catch (e: Throwable) {
                    crashManager.log(e)
                    keepPayload(store, session, document, payload)

                    e
                }

            main.post { onDone(Outcome(error, SystemClock.elapsedRealtime() - start)) }
        }
    }

    /** Answers whether all edits went in. Where some were refused, the others are still kept. */
    private fun write(
        context: Context,
        store: CheckpointStore,
        session: Session,
        document: LoadedDocument,
        payload: String,
        position: ReadingPosition?,
    ): Boolean {
        val file = document.file
        val request = document.request
        val opened =
            checkNotNull(FileCache.getCacheFile(context, file.cacheUri)) { "the copy is gone" }
        val uri = DocumentLoader.readableUri(request.uri)
        val origin =
            (session.origin ?: store.read(session.id)?.origin)
                ?: Origin(
                    opened.length(),
                    request.modified,
                    CheckpointStore.sha256(opened),
                )
        session.origin = origin

        checkMemory(context)
        var isComplete = true
        store.write(
            session.id,
            { prefix ->
                EditWriter.write(
                    opened.path,
                    request.password,
                    file.filename,
                    document.editing,
                    payload,
                    prefix,
                ) {
                    isComplete = false
                }
            },
        ) { written ->
            Checkpoint(
                session.id,
                uri,
                request.persistentUri,
                file.filename,
                file.mimeType,
                file.extension,
                request.password != null,
                document.editing,
                origin,
                position,
                System.currentTimeMillis(),
                written,
                if (isComplete) CheckpointStore.markOf(payload) else null,
            )
        }

        return isComplete
    }

    /**
     * A second decode takes about what the open document takes. Where a large one does not fit, the
     * system would end the app, and the edits with it.
     */
    private fun checkMemory(context: Context) {
        val needed = Debug.getNativeHeapAllocatedSize()
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)

        if (needed > LARGE_BYTES && needed > memory.availMem - memory.threshold) {
            throw IOException("not enough memory for a checkpoint")
        }
    }

    /** The edits themselves, for a file without a password only: they are plain text. */
    private fun keepPayload(
        store: CheckpointStore,
        session: Session,
        document: LoadedDocument,
        payload: String,
    ) {
        if (document.request.password != null) {
            return
        }

        try {
            store.keepPayload(session.id, payload)
        } catch (_: Throwable) {
            // full or refused: the same thing the outcome says already
        }
    }

    /** After a save, or as the edits are given up. */
    fun delete(context: Context, session: Session) {
        val store = CheckpointStore.of(context)
        worker.execute {
            session.isDeleted = true
            store.delete(session.id)
        }
    }

    /** Deletes what was kept of a page that is gone, if that is the saved [payload] and no more. */
    fun deleteSaved(context: Context, session: Session, payload: String) {
        val store = CheckpointStore.of(context)
        val mark = payload.length to payload.hashCode()
        // the page may not have handed over its edits yet
        settle {
            worker.execute {
                if (session.keptPayload == mark) {
                    session.isDeleted = true
                    store.delete(session.id)
                }
            }
        }
    }

    /** Deletes [id], unless a document on screen goes on with it. */
    fun delete(context: Context, id: String) {
        val store = CheckpointStore.of(context)
        worker.execute { if (id !in idsInUse()) store.delete(id) }
    }

    /**
     * Finds the newest checkpoint, of any document or of the one at [uri], which [opened] is a copy
     * of: another app hands the same file over at another address each time. Not [except], nor one
     * that a document on screen goes on with, unless that is [own].
     */
    fun find(
        context: Context,
        uri: Uri? = null,
        opened: Uri? = null,
        except: Collection<String?> = emptyList(),
        own: String? = null,
        onFound: (Checkpoint) -> Unit,
    ) {
        if (expected > 0) {
            waiting += { find(context, uri, opened, except, own, onFound) }
            return
        }

        val app = context.applicationContext
        worker.execute {
            val others = idsInUse() - setOfNotNull(own)
            val kept =
                CheckpointStore.of(app).list().filter { it.id !in except && it.id !in others }
            if (kept.isEmpty()) {
                return@execute
            }

            val found =
                if (uri == null) {
                    kept.first()
                } else {
                    val readable = DocumentLoader.readableUri(uri)
                    kept.firstOrNull { it.uri == readable }
                        ?: opened
                            ?.let { FileCache.getCacheFile(app, it) }
                            ?.let { file ->
                                val sha256 by lazy { CheckpointStore.sha256(file) }
                                kept.firstOrNull {
                                    it.origin.size == file.length() && it.origin.sha256 == sha256
                                }
                            }
                }
            if (found != null) {
                main.post { onFound(found) }
            }
        }
    }
}
