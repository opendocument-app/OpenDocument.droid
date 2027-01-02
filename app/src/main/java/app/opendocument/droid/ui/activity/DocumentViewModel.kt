package app.opendocument.droid.ui.activity

import android.net.Uri
import android.os.Bundle
import androidx.lifecycle.ViewModel
import app.opendocument.droid.document.DocumentRequest
import app.opendocument.droid.document.IdentifiedFile
import app.opendocument.droid.document.LoadedDocument
import app.opendocument.droid.document.ReadingPosition
import app.opendocument.droid.library.Checkpoint
import app.opendocument.droid.library.CheckpointStore
import app.opendocument.droid.library.Checkpoints
import app.opendocument.droid.library.OpenDocuments
import app.opendocument.droid.ui.OpenFileIdling

/**
 * What is on screen in a [DocumentFragment], on its way there, and not saved yet. Survives a
 * configuration change, so the document and any unsaved edits outlive it.
 *
 * Changes only through what happens to the document, so that what belongs together changes
 * together.
 */
class DocumentViewModel : ViewModel() {

    /** The last document asked for, whether or not it opened. */
    var lastRequest: DocumentRequest? = null
        private set

    /** Null until something was read, and again for a document that could not be read at all. */
    var lastFile: IdentifiedFile? = null
        private set

    /** Only ever the document currently on screen. */
    var lastDocument: LoadedDocument? = null
        private set

    /** What the page handed over for the save in progress: its operations, or its marks. */
    var currentEditPayload: String? = null
        private set

    /** Stands for a payload that went with the process, and whose edits only a checkpoint has. */
    var lostPayloadMark: String? = null
        private set

    /** A save on its way to the file, of what the page had handed over: null for a copy. */
    class Saving(val payload: String?)

    var saving: Saving? = null
        private set

    /** The restored document was given up, and what is on screen still shows it. */
    var rendersOriginal = false
        private set

    /** Whether the page itself holds edits or marks no save has written. */
    var editsDirty = false
        private set

    var canUndo = false
        private set

    var canRedo = false
        private set

    /** Whether there are edits or marks no save has written, on the page or restored with it. */
    val hasUnsavedEdits: Boolean
        get() = editsDirty || isRestored

    /** Whether the document on screen came with edits kept of it. */
    private val isRestored: Boolean
        get() = lastDocument?.request?.checkpoint != null

    /** Whether the document is in the edit mode. */
    var isEditing: Boolean
        get() = lastRequest?.editable == true
        set(value) {
            lastRequest?.editable = value
        }

    /** Where the edits of the open document are kept until a save. Null once given up. */
    var session: Checkpoints.Session? = null
        private set(value) {
            field?.let { Checkpoints.release(it) }
            value?.let { Checkpoints.hold(it) }
            field = value
        }

    /**
     * Has edits that went with their page while they were being saved. Asked about if that fails.
     */
    private var leftSession: Checkpoints.Session? = null

    /** Newer edits than the restored ones on screen wait for an answer. */
    private var asksAboutNewerEdits = false

    /** The copy [session] is about, which a save or another document replaces. */
    private var sessionFile: Uri? = null

    /** Whether the document was being edited as the screen was last left. */
    var wasEditing = false
        private set

    /** When the restored checkpoint that is shown was written. */
    var restoredTime = 0L
        private set

    /** The entry among [OpenDocuments] this shows. */
    var openId: String? = null
        private set

    /** A document that failed to take its edits back: Save asks where for it instead. */
    var refusedWriteBack: Uri? = null
        private set

    // The request and its restore target must survive recreation together. Two opens of the
    // same URI are distinct requests, even if the first one has not finished yet.
    class Load(
        val request: DocumentRequest,
        val fresh: Boolean,
        val position: ReadingPosition? = null,
        val edit: Boolean = false,
        /** Whether to say that the original changed, which is said once. */
        val saysChanged: Boolean = false,
        /** Whether the edits it should come with could not be read. */
        val saysGone: Boolean = false,
    ) {
        /** The copy that waits for its password. */
        var encryptedFile: IdentifiedFile? = null
    }

    var pending: Load? = null
        private set

    /** A stale reload would replace the current document on the core's server. */
    fun isReplaced(request: DocumentRequest): Boolean =
        (pending?.request ?: lastRequest) !== request

    /** Whether [document] is still the one on screen, and no other is on its way. */
    fun isShown(document: LoadedDocument): Boolean =
        document === lastDocument && !isReplaced(document.request)

    var lastSelectedTab: Int = -1

    /** From here on this is the open document [id]. Null for one that is not among them yet. */
    fun follow(id: String?) {
        openId = id
    }

    /** [load] was asked for. The edits that wait for a save were of the page it replaces. */
    fun begin(load: Load) {
        pending = load
        load.encryptedFile = null
        dropPayload()
        leftSession = null
    }

    /** The load to begin next shows [checkpoint]. */
    fun restore(checkpoint: Checkpoint) {
        restoredTime = checkpoint.time
        session = null
    }

    /** [request] was answered, if only with an error. */
    fun answered(request: DocumentRequest, file: IdentifiedFile?) {
        lastRequest = request
        lastFile = file
    }

    /** [document] is on screen. Its edits have a checkpoint of their own from here on. */
    fun show(document: LoadedDocument) {
        lastDocument = document
        rendersOriginal = false
        startSession(document)
    }

    /** What is on screen is all there is to come. Answers the load that brought it. */
    fun endLoad(): Load? = pending.also { pending = null }

    /** Nothing is on screen. The request and the file stay, for opening it in another app. */
    fun unload() {
        lastDocument = null
    }

    /** The document is left for another, or closed. Its edits are kept, or given up, by now. */
    fun leave() {
        session = null
        editsDirty = false
        openId = null
    }

    /** What the page says about its edits. */
    fun setEdits(dirty: Boolean, canUndo: Boolean, canRedo: Boolean) {
        editsDirty = dirty
        this.canUndo = canUndo
        this.canRedo = canRedo
    }

    /** The edits are given up, those the document was restored with too. */
    fun giveUpEdits() {
        currentEditPayload = null
        editsDirty = false
        asksAboutNewerEdits = false
        rendersOriginal = lastRequest?.checkpoint != null
        lastRequest?.checkpoint = null
    }

    fun startSession(document: LoadedDocument) {
        if (session == null || sessionFile != document.file.cacheUri) {
            session = Checkpoints.Session(document.request.checkpoint)
            sessionFile = document.file.cacheUri
        }
    }

    /** Answers the session that ended. */
    fun endSession(): Checkpoints.Session? = session.also { session = null }

    /** The screen was left, maybe for good. */
    fun stop() {
        wasEditing = isEditing
    }

    /** Whether edits may have gone with a page that did not outlive its activity. */
    val mayHaveLostEdits: Boolean
        get() = editsDirty || wasEditing || asksAboutNewerEdits

    /** The page went, and its edits with it. The document goes on under a new session. */
    fun losePage() {
        asksAboutNewerEdits = isRestored
        leftSession = leftSession ?: session
        session = null
        lastDocument?.let { startSession(it) }
    }

    /** Answers the session of a page that is gone, once. */
    fun takeLeftSession(): Checkpoints.Session? = leftSession.also { leftSession = null }

    /** The page handed over [payload] to be saved, or nothing. */
    fun handOver(payload: String?) {
        currentEditPayload = payload
    }

    private fun dropPayload() {
        currentEditPayload = null
        lostPayloadMark = null
    }

    fun startSaving() {
        saving = Saving(currentEditPayload)
    }

    fun endSaving() {
        saving = null
    }

    /** [target] did not take its edits back. */
    fun refuseWriteBack(target: Uri) {
        refusedWriteBack = target
    }

    fun writeTo(outState: Bundle) {
        outState.putParcelable(SAVED_KEY_LAST_REQUEST, lastRequest)
        outState.putParcelable(SAVED_KEY_LAST_FILE, lastFile)
        outState.putParcelable(SAVED_KEY_LAST_DOCUMENT, lastDocument)
        val payload = currentEditPayload
        val mark = payload?.let { CheckpointStore.markOf(it) } ?: lostPayloadMark
        outState.putString(SAVED_KEY_PAYLOAD_MARK, mark)
        outState.putString(SAVED_KEY_CURRENT_EDIT_PAYLOAD, payload.takeIf { mark == null })
        outState.putString(SAVED_KEY_OPEN_ID, openId)
    }

    /** Takes what is missing from [savedState]. [isNew] after the process ended. */
    fun readFrom(savedState: Bundle, isNew: Boolean) {
        if (lastRequest == null) {
            @Suppress("DEPRECATION") // the typed getParcelable overload needs API 33
            lastRequest = savedState.getParcelable(SAVED_KEY_LAST_REQUEST)

            @Suppress("DEPRECATION")
            lastFile = savedState.getParcelable(SAVED_KEY_LAST_FILE)

            @Suppress("DEPRECATION")
            lastDocument = savedState.getParcelable(SAVED_KEY_LAST_DOCUMENT)
            openId = savedState.getString(SAVED_KEY_OPEN_ID)
            // Parceling separately breaks the shared request identity.
            lastDocument?.let { lastRequest = it.request }
        }
        if (currentEditPayload == null) {
            currentEditPayload = savedState.getString(SAVED_KEY_CURRENT_EDIT_PAYLOAD)
        }
        if (isNew) {
            lostPayloadMark = savedState.getString(SAVED_KEY_PAYLOAD_MARK)
        }
    }

    // one espresso token per fragment: a load started while another is in flight replaces it,
    // and it lives in the view model so a configuration change does not lose it
    private var loadIsIdling = false

    /** Keeps espresso busy until a loader callback has run. */
    fun beginLoadIdling() {
        if (!loadIsIdling) {
            loadIsIdling = true

            OpenFileIdling.increment()
        }
    }

    fun endLoadIdling() {
        if (loadIsIdling) {
            loadIsIdling = false

            OpenFileIdling.decrement()
        }
    }

    // no callback is coming, and the idling resource is a singleton the next test inherits
    override fun onCleared() {
        endLoadIdling()
        session = null
    }

    private companion object {
        const val SAVED_KEY_LAST_REQUEST = "LAST_REQUEST"
        const val SAVED_KEY_LAST_FILE = "LAST_FILE"
        const val SAVED_KEY_LAST_DOCUMENT = "LAST_DOCUMENT"
        const val SAVED_KEY_CURRENT_EDIT_PAYLOAD = "CURRENT_HTML_DIFF"
        const val SAVED_KEY_PAYLOAD_MARK = "PAYLOAD_MARK"
        const val SAVED_KEY_OPEN_ID = "OPEN_ID"
    }
}
