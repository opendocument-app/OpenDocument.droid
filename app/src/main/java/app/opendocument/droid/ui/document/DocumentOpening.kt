package app.opendocument.droid.ui.document

import android.net.Uri
import app.opendocument.droid.document.DocumentLoader
import app.opendocument.droid.document.DocumentRequest
import app.opendocument.droid.document.IdentifiedFile
import app.opendocument.droid.document.LoadedDocument
import app.opendocument.droid.document.ReadingPosition
import app.opendocument.droid.library.Checkpoint
import app.opendocument.droid.library.CheckpointStore
import app.opendocument.droid.library.OpenDocument
import app.opendocument.droid.ui.SnackbarHelper
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.DocumentViewModel
import app.opendocument.droid.ui.activity.MainActivity

/**
 * Asks [loader] for what [fragment] is to show: a file, the same document once more, or one with
 * the edits kept of it. [LoadOutcomes] hears what comes of it.
 */
class DocumentOpening(
    private val fragment: DocumentFragment,
    private val state: DocumentViewModel,
    private val loader: DocumentLoader,
    private val saving: DocumentSaving,
) {

    /**
     * [freshOpen] is false for a load the user did not ask for, which then does not count towards a
     * review being earned.
     */
    fun load(
        uri: Uri,
        persistentUri: Boolean,
        editable: Boolean = false,
        freshOpen: Boolean = true,
        password: String? = null,
        position: ReadingPosition? = null,
    ) {
        // the document on screen is being left for another
        fragment.rememberPosition()

        fragment.renewPageView()

        val request =
            DocumentRequest(uri, persistentUri).apply {
                this.editable = editable
                this.password = password
            }
        begin(DocumentViewModel.Load(request, freshOpen, position))
        loader.load(request)
    }

    /** Loads the document that was on screen as the process ended, and offers its edits. */
    fun loadAgain() {
        val open = fragment.openDocument
        val request = state.lastRequest
        val uri = open?.uri ?: request?.uri ?: return
        load(uri, open?.persistentUri ?: request?.persistentUri == true)
    }

    /** Shows [open] again, with its edits and where it was read. */
    fun reopen(open: OpenDocument) {
        state.openId = open.id
        val expected = open.checkpoint
        val checkpoint = expected?.let { CheckpointStore.of(fragment.requireContext()).read(it) }
        if (checkpoint != null) {
            restore(checkpoint, open)

            return
        }

        val isGone = expected != null || open.hasLostEdits
        open.forgetEdits()

        fragment.renewPageView()

        val request =
            DocumentRequest(open.uri, open.persistentUri).apply {
                password = open.password
                modified = open.modified
            }
        begin(
            DocumentViewModel.Load(
                request,
                fresh = false,
                position = open.position,
                edit = open.wasEditing,
                saysChanged = !open.originChanged,
                saysGone = isGone,
            )
        )
        // the copy of a restored document has some of the edits, and is not the original
        loader.reopen(request, open.file, isOutdated = isGone)
    }

    /** Opens [checkpoint] as the document it is of, unsaved. [open] is what this run knows. */
    fun restore(checkpoint: Checkpoint, open: OpenDocument? = null) {
        val request =
            DocumentRequest(checkpoint.uri, checkpoint.persistentUri).apply {
                password = (open ?: fragment.openDocument)?.password
            }
        restore(checkpoint, request, restored = true, open)
    }

    fun restore(
        checkpoint: Checkpoint,
        request: DocumentRequest,
        restored: Boolean,
        open: OpenDocument? = null,
    ) {
        fragment.renewPageView()

        request.checkpoint = checkpoint.id
        state.restoredTime = checkpoint.time
        state.session = null
        begin(
            DocumentViewModel.Load(
                request,
                fresh = false,
                position = open?.position ?: checkpoint.position,
                // later edits than a save are not restored: the page stays as it was
                edit = restored && open?.wasEditing != false,
                saysChanged = restored && open?.originChanged != true,
            )
        )
        loader.restore(request, checkpoint, hasChanged = open?.originChanged == true)
    }

    /** Renders the current document again without counting another open. */
    fun reload(document: LoadedDocument, position: ReadingPosition? = null) {
        if (!fragment.isAdded || state.isReplaced(document.request)) return

        if (state.rendersOriginal) {
            // our copy has the edits that were given up
            val request = document.request
            load(
                request.uri,
                request.persistentUri,
                freshOpen = false,
                password = request.password,
                position = position,
            )
            return
        }

        begin(DocumentViewModel.Load(document.request, fresh = false, position = position))
        loader.reload(document.request, document.file)
    }

    /**
     * Drops the page's edits by rendering the cached copy again. Of a restored document that copy
     * has the edits, so the original is opened.
     */
    fun discardEdits() {
        state.lastDocument?.let { reload(it) }
    }

    /** Goes on with [load], and so with its review count and position. */
    fun goOnWithPassword(load: DocumentViewModel.Load, file: IdentifiedFile, password: String) {
        load.request.password = password

        begin(load)
        // the file is already in the cache - only the key to it was missing
        loader.reload(load.request, file, restorePosition = true)
    }

    /** The edits of [document] are of an older file: says so, and a save asks for a place. */
    fun setApartFromOriginal(document: LoadedDocument) {
        document.request.originChanged = true
        fragment.openDocument?.markOriginChanged()
        (fragment.activity as? MainActivity)?.sayOriginalChanged(fragment)
    }

    /**
     * The shown document is opened again. One nobody edited takes what the original has by now, and
     * one with edits says that they are of an older file.
     */
    fun followOriginal() {
        val document = state.lastDocument ?: return
        if (document.request.originChanged) {
            (fragment.activity as? MainActivity)?.sayOriginalChanged(fragment)
            return
        }

        loader.checkOriginal(document) {
            if (!fragment.isAdded || !state.isShown(document)) {
                return@checkOriginal
            }
            if (saving.isUnderWay) {
                // what changed it is our own save
                return@checkOriginal
            }
            if (fragment.hasUnsavedEdits()) {
                setApartFromOriginal(document)
            } else {
                val request = document.request
                load(
                    request.uri,
                    request.persistentUri,
                    request.editable,
                    freshOpen = false,
                    password = request.password,
                    position = fragment.currentPosition(),
                )
            }
        }
    }

    private fun begin(load: DocumentViewModel.Load) {
        state.pending = load
        state.currentEditPayload = null
        state.lostPayloadMark = null
        state.leftSession = null
        load.encryptedFile = null

        fragment.onLoadBegins()

        // whatever the last load had to say was about the last document. the offer to reopen is
        // indefinite, so without this it sits over the document that came after it
        if (!saving.takeKeepsMessage()) {
            SnackbarHelper.dismiss(fragment.requireActivity())
        }

        fragment.progress.show()

        // the page that held them is going, and the one replacing it starts with a clean log
        fragment.setEditState(dirty = false, canUndo = false, canRedo = false)

        state.beginLoadIdling()
    }
}
