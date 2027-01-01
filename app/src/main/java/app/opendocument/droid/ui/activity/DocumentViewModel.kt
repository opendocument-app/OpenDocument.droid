package app.opendocument.droid.ui.activity

import android.net.Uri
import androidx.lifecycle.ViewModel
import app.opendocument.droid.document.DocumentRequest
import app.opendocument.droid.document.IdentifiedFile
import app.opendocument.droid.document.LoadedDocument
import app.opendocument.droid.document.ReadingPosition
import app.opendocument.droid.library.Checkpoints
import app.opendocument.droid.library.OpenDocuments
import app.opendocument.droid.ui.OpenFileIdling

/** Survives a configuration change, so the document and any unsaved edits outlive it. */
class DocumentViewModel : ViewModel() {

    /** The last document asked for, whether or not it opened. */
    var lastRequest: DocumentRequest? = null

    /** Null until something was read, and again for a document that could not be read at all. */
    var lastFile: IdentifiedFile? = null

    /** Only ever the document currently on screen. */
    var lastDocument: LoadedDocument? = null

    /** What the page handed over for the save in progress: its operations, or its marks. */
    var currentEditPayload: String? = null

    /** Stands for a payload that went with the process, and whose edits only a checkpoint has. */
    var lostPayloadMark: String? = null

    /** A save on its way to the file, of what the page had handed over: null for a copy. */
    class Saving(val payload: String?)

    var saving: Saving? = null

    /** The restored document was given up, and what is on screen still shows it. */
    var rendersOriginal = false

    /**
     * Whether the page holds edits or marks no save has written - see
     * [DocumentFragment.hasUnsavedEdits].
     */
    var editsDirty = false
    var canUndo = false
    var canRedo = false

    /** Where the edits of the open document are kept until a save. Null once given up. */
    var session: Checkpoints.Session? = null
        set(value) {
            field?.let { Checkpoints.release(it) }
            value?.let { Checkpoints.hold(it) }
            field = value
        }

    /**
     * Has edits that went with their page while they were being saved. Asked about if that fails.
     */
    var leftSession: Checkpoints.Session? = null

    /** Newer edits than the restored ones on screen wait for an answer. */
    var asksAboutNewerEdits = false

    /** The copy [session] is about, which a save or another document replaces. */
    var sessionFile: Uri? = null

    /** Whether the document was being edited as the screen was last left. */
    var wasEditing = false

    /** When the restored checkpoint that is shown was written. */
    var restoredTime = 0L

    /** The entry among [OpenDocuments] this shows. */
    var openId: String? = null

    /** A document that failed to take its edits back: Save asks where for it instead. */
    var refusedWriteBack: Uri? = null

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

    /** A stale reload would replace the current document on the core's server. */
    fun isReplaced(request: DocumentRequest): Boolean =
        (pending?.request ?: lastRequest) !== request

    /** Whether [document] is still the one on screen, and no other is on its way. */
    fun isShown(document: LoadedDocument): Boolean =
        document === lastDocument && !isReplaced(document.request)

    var lastSelectedTab: Int = -1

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
}
