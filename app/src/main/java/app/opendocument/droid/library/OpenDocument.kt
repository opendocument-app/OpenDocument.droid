package app.opendocument.droid.library

import android.net.Uri
import androidx.annotation.VisibleForTesting
import app.opendocument.droid.document.DocumentLoader
import app.opendocument.droid.document.IdentifiedFile
import app.opendocument.droid.document.LoadedDocument
import app.opendocument.droid.document.ReadingPosition
import app.opendocument.droid.files.stringOrNull
import app.opendocument.droid.settings.SignatureStore
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * A document that is open. Only the ones on screen are loaded: any other is its cached copy, or the
 * [checkpoint] with its edits, until it is shown again.
 *
 * Changed on the main thread, through what happens to it; [OpenDocuments] stores and tells each
 * change. The loaders' threads read where its files are.
 */
class OpenDocument(
    uri: Uri,
    persistentUri: Boolean,
    file: IdentifiedFile,
    val id: String = UUID.randomUUID().toString(),
    seen: Long = System.currentTimeMillis(),
    position: ReadingPosition? = null,
    checkpoint: String? = null,
) {
    @Volatile
    var uri: Uri = uri
        private set

    var persistentUri: Boolean = persistentUri
        private set

    @Volatile
    var file: IdentifiedFile = file
        private set

    /** When it was last on screen. */
    var seen: Long = seen
        private set

    var position: ReadingPosition? = position
        private set

    /** Holds the edits it was left with. Null while it is on screen, where its page has them. */
    @Volatile
    var checkpoint: String? = checkpoint
        private set

    /**
     * The checkpoint its edits go to while it is on screen, which may not exist yet. After its
     * window went, only until that is known.
     */
    @Volatile
    var session: String? = null
        private set

    /** The app ended with it on screen: its edits are offered rather than just shown again. */
    var isLost = false
        private set

    /** The window that shows it. */
    var window: OpenDocuments.Window? = null
        private set

    /** Kept for this run only: after it, the file asks again. */
    var password: String? = null
        private set

    /** A signature drawn for it only - see [SignatureStore.Keep.DOCUMENT]. For this run too. */
    var signature: JSONArray? = null

    /** Whether the page on screen has edits no save has written. */
    var isDirty = false
        private set

    /** Whether it was left in the edit mode. */
    var wasEditing = false
        private set

    /** The original is no longer what is open here, which is told once. */
    var originChanged = false
        private set

    /** When the original had last changed as it was read, or null where unknown. */
    var modified: Long? = null
        private set

    /** The edits it was left with could not be kept, and nobody was there to be told. */
    var hasLostEdits = false
        private set

    /** Set by [OpenDocuments] while it is among them. */
    internal var onChanged: () -> Unit = {}

    val hasUnsavedEdits: Boolean
        get() = isDirty || checkpoint != null

    /** Its last window just went, and it is not known yet whether its edits were kept. */
    val isSettling: Boolean
        get() = window == null && session != null

    /** [document] is on screen as this, and its edits go to [session]. */
    fun show(
        document: LoadedDocument,
        window: OpenDocuments.Window?,
        session: String?,
        isDirty: Boolean,
    ) = change {
        val request = document.request
        uri = DocumentLoader.readableUri(request.uri)
        persistentUri = request.persistentUri
        file = document.file
        password = request.password
        originChanged = request.originChanged
        modified = request.modified
        checkpoint = null
        isLost = false
        hasLostEdits = false
        this.window = window
        this.session = session
        this.isDirty = isDirty
        seen = System.currentTimeMillis()
    }

    /** [window] shows it, or is about to. */
    fun attach(window: OpenDocuments.Window) = change { this.window = window }

    /** Its page has edits, or none any more. */
    fun setDirty(isDirty: Boolean) = change { this.isDirty = isDirty }

    /** The edits made on screen go to [session] from here on. */
    fun followSession(session: String?) = change { this.session = session }

    /** It was looked at until just now. */
    fun touch() = change { seen = System.currentTimeMillis() }

    fun markOriginChanged() = change { originChanged = true }

    /** Another document takes its place on screen. Its edits, if any, are in [checkpoint]. */
    fun leave(position: ReadingPosition?, checkpoint: String?, wasEditing: Boolean) = change {
        this.position = position
        this.checkpoint = checkpoint
        this.wasEditing = wasEditing
        isDirty = false
        seen = System.currentTimeMillis()
        detach()
    }

    /** It is left before it was loaded, and stays what it was. */
    fun leaveUnloaded(wasEditing: Boolean) = change {
        this.wasEditing = this.wasEditing || wasEditing
        isDirty = false
        detach()
    }

    /** Its window no longer shows it. */
    fun release() = change { detach() }

    /**
     * Its window is gone without it being left. Answers the checkpoint that may still get its last
     * edits, which [settle] has to be told about, or null where there are none.
     */
    fun loseWindow(wasEditing: Boolean): String? {
        change {
            window = null
            if (!isDirty && !wasEditing) session = null
            if (session == null) isDirty = false
        }

        return session
    }

    /** Whether [session] got the edits it was left with - see [loseWindow]. */
    fun settle(session: String, isKept: Boolean) {
        if (window != null || this.session != session) {
            return
        }

        change {
            checkpoint = session.takeIf { isKept }
            isLost = isKept
            hasLostEdits = !isKept && isDirty
            isDirty = false
            this.session = null
        }
    }

    /** It was saved to [uri]. Edits made since then are in [checkpoint]. */
    fun saveTo(uri: Uri, persistentUri: Boolean, checkpoint: String?) = change {
        this.uri = DocumentLoader.readableUri(uri)
        this.persistentUri = persistentUri
        this.checkpoint = checkpoint
        isLost = false
        isDirty = false
        modified = null
        originChanged = false
    }

    /** Its edits are given up. */
    fun forgetEdits() = change {
        checkpoint = null
        isLost = false
        hasLostEdits = false
    }

    /** Its edits cannot be read, which is told as it is shown. */
    fun loseEdits() = change {
        checkpoint = null
        hasLostEdits = true
    }

    /**
     * After a new start: [hasEdits] tells whether the checkpoint it was last on screen with is
     * there.
     */
    internal fun recover(hasEdits: (String) -> Boolean) {
        val left = session
        session = null
        if (checkpoint == null && left != null && hasEdits(left)) {
            checkpoint = left
            isLost = true
        }
    }

    @VisibleForTesting
    fun forgetPassword() {
        password = null
    }

    private fun detach() {
        window = null
        session = null
    }

    private inline fun change(block: () -> Unit) {
        block()
        onChanged()
    }

    internal fun toJson(): JSONObject =
        JSONObject()
            .put("id", id)
            .put("uri", uri.toString())
            .put("persistentUri", persistentUri)
            .put("cacheUri", file.cacheUri.toString())
            .put("filename", file.filename)
            .put("mimeType", file.mimeType)
            .put("extension", file.extension)
            .put("seen", seen)
            .put("tab", position?.tab)
            .put("place", position?.place)
            .put("checkpoint", checkpoint)
            .put("session", session)
            .put("lost", isLost)
            .put("modified", modified)

    internal companion object {

        /** Null where [json] is not one. */
        fun fromJson(json: JSONObject): OpenDocument? =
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
}
