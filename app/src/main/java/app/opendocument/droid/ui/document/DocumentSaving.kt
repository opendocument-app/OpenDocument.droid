package app.opendocument.droid.ui.document

import android.net.Uri
import android.os.Handler
import android.os.Looper
import app.opendocument.droid.R
import app.opendocument.droid.document.DocumentLoader
import app.opendocument.droid.document.DocumentRequest
import app.opendocument.droid.document.LoadedDocument
import app.opendocument.droid.files.WritableUri
import app.opendocument.droid.library.CheckpointStore
import app.opendocument.droid.library.Checkpoints
import app.opendocument.droid.library.OpenDocuments
import app.opendocument.droid.library.Origin
import app.opendocument.droid.library.PersistedUriPermissions
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.ui.SnackbarHelper
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.DocumentViewModel
import app.opendocument.droid.ui.activity.MainActivity
import app.opendocument.droid.ui.widget.PageView

/** Saves the document on screen, and goes on with it as the file it was saved to. */
class DocumentSaving(
    private val fragment: DocumentFragment,
    private val state: DocumentViewModel,
    private val keeper: EditsKeeper,
    private val loader: DocumentLoader,
    private val crashManager: CrashManager,
) : DocumentLoader.SaveListener {

    private val handler = Handler(Looper.getMainLooper())

    /** The page that handed over the payload. One in a new activity never had those edits. */
    private var preparedPage: PageView? = null

    /** What waits for the save under way, until which its edits belong to no other file. */
    private val afterSave = mutableListOf<(Boolean) -> Unit>()

    /** Whether what a save had to say stays up while the saved document loads. */
    private var keepsMessage = false

    val isUnderWay: Boolean
        get() = state.saving != null

    /** Whether the page never had the edits being saved, as after a change of the theme. */
    private val isOfEarlierPage: Boolean
        get() = state.saving?.payload != null && fragment.pageView !== preparedPage

    /**
     * Edits of a page without the ones being saved would take their place. Answers whether the edit
     * mode has to wait, which then starts on the saved document.
     */
    fun delaysEditing(): Boolean {
        if (!isOfEarlierPage) return false

        fragment.editWhenFocused = true
        fragment.progress.show()
        afterwards { isOver -> if (!isOver) fragment.editWhenFocused = false }

        return true
    }

    /** [action] hears whether the save under way went through. */
    fun afterwards(action: (Boolean) -> Unit) {
        afterSave += action
    }

    /** Asked once, as the next document loads. */
    fun takeKeepsMessage(): Boolean = keepsMessage.also { keepsMessage = false }

    /**
     * Edits can remain on the page after the editor closes. Both Save buttons must include them.
     */
    fun prepare(callback: () -> Unit) {
        // the file is being written already, and what came later stays unsaved
        if (state.saving != null) return

        val page = fragment.pageView ?: return
        val document = state.lastDocument ?: return
        if (!fragment.hasUnsavedEdits() && !fragment.isEditing()) {
            state.currentEditPayload = null
            callback()
            return
        }

        page.editor.requestEditPayload(document.editing) { payload ->
            if (
                !fragment.isAdded || page !== fragment.pageView || document !== state.lastDocument
            ) {
                return@requestEditPayload
            }
            // a page that lost its edits must not write a file without them
            val isLost = state.editsDirty && payload != null && Autosave.isEmpty(payload)
            if (isLost || (payload == null && fragment.hasUnsavedEdits())) {
                fail(document, null)
                return@requestEditPayload
            }

            state.currentEditPayload = payload
            preparedPage = page
            callback()
        }
    }

    /** The open document, if the edits about to be saved can be written back into it. */
    fun writableOriginal(): Uri? {
        if (state.currentEditPayload == null) {
            return null
        }

        return state.lastRequest?.uri?.takeIf {
            it != state.refusedWriteBack &&
                !fragment.isApartFromOriginal &&
                WritableUri.canWrite(fragment.requireContext(), it)
        }
    }

    fun save(outFile: Uri) {
        if (state.saving != null) return

        val document = checkNotNull(state.lastDocument) { "no document is open" }
        val kept =
            state.lostPayloadMark?.let { mark ->
                val checkpoint =
                    leftCheckpoint()?.let {
                        CheckpointStore.of(fragment.requireContext()).read(it)
                    }
                if (checkpoint?.payloadMark != mark) {
                    // without the edits it would be another document
                    fail(document, outFile)
                    return
                }
                checkpoint.document
            }

        state.saving = DocumentViewModel.Saving(state.currentEditPayload)
        loader.save(document, outFile, state.currentEditPayload, kept)
    }

    /** What the edits went to before the screen or the process ended under the picker. */
    private fun leftCheckpoint(): String? =
        fragment.openDocument?.let { it.checkpoint ?: it.session }

    override fun onSaveSuccess(
        document: LoadedDocument,
        target: Uri,
        saved: Origin,
        complete: Boolean,
    ) {
        val payload = state.saving?.payload
        if (!state.isShown(document)) {
            end()
            return
        }

        state.currentEditPayload = null
        keeper.endLeftSession(payload)

        SnackbarHelper.show(
            fragment.requireActivity(),
            if (complete) R.string.toast_edit_status_saved else R.string.edits_dropped,
            isIndefinite = !complete,
            isError = !complete,
        )
        keepsMessage = true

        // nothing is typed while the written document takes the place of the page
        fragment.progress.show()
        handler.post { goOnWithSaved(document, target, saved, payload) }
    }

    /** [payload] was saved. What the page has beyond that was typed meanwhile. */
    private fun goOnWithSaved(
        document: LoadedDocument,
        target: Uri,
        saved: Origin,
        payload: String?,
    ) {
        val page = fragment.pageView
        val isReplaced = {
            !fragment.isAdded || page !== fragment.pageView || !state.isShown(document)
        }
        if (isReplaced()) {
            end()
            return
        }

        // a stale one has nothing but what was saved
        if (page == null || !page.isAlive || fragment.isStale) {
            showSaved(document, target)
            return
        }

        val isOfEarlierPage = this.isOfEarlierPage
        page.editor.requestEditsToKeep(document.editing, evenIfBusy = true) { edits ->
            when {
                isReplaced() -> end()
                edits == payload -> showSaved(document, target)
                // one that is still loading has no edits
                edits == null -> if (isOfEarlierPage) showSaved(document, target) else stayUnsaved()
                // undone meanwhile, unless the page lost what was saved
                Autosave.isEmpty(edits) &&
                    (payload == null || state.editsDirty || isOfEarlierPage) ->
                    showSaved(document, target)
                else -> keepLaterEdits(document, target, saved, edits)
            }
        }
    }

    /** The page may have later edits that nothing else has. They are tried again. */
    private fun stayUnsaved() {
        keepsMessage = false
        fragment.progress.dismiss()
        keeper.autosave.onEdited()
        end()
    }

    /** The written document, in the mode the user left the old one in. */
    private fun showSaved(document: LoadedDocument, target: Uri) {
        // before the session ends, which the open entry still names
        followSave(target, checkpoint = null)
        keeper.endSession()
        (fragment.activity as? MainActivity)?.onSavedTo(fragment, target)
        fragment.opening.load(
            target,
            PersistedUriPermissions.isRetained(fragment.requireContext(), target),
            fragment.requireLastRequest().editable,
            freshOpen = false,
            // written with the password it was opened with
            password = document.request.password,
        )
        end()
    }

    /** [edits] go on as the unsaved edits of the document as it was [saved] to [target]. */
    private fun keepLaterEdits(
        document: LoadedDocument,
        target: Uri,
        saved: Origin,
        edits: String,
    ) {
        val context = fragment.requireContext()
        val request =
            DocumentRequest(target, PersistedUriPermissions.isRetained(context, target)).apply {
                password = document.request.password
                editable = document.request.editable
            }
        val session = Checkpoints.Session(origin = saved)
        Checkpoints.keep(
            context,
            session,
            document.copy(request = request),
            edits,
            fragment.currentPosition(),
            crashManager,
        ) {
            if (!fragment.isAdded || document !== state.lastDocument) {
                end()
                return@keep
            }

            val kept = CheckpointStore.of(context).read(session.id)
            if (it.error != null || kept == null) {
                // the page goes on under the session it had
                Checkpoints.delete(context, session)
                stayUnsaved()

                return@keep
            }

            keeper.endSession()
            followSave(target, checkpoint = kept.id)
            (fragment.activity as? MainActivity)?.onSavedTo(fragment, target)
            fragment.opening.restore(kept, request, restored = false)
            end()
        }
    }

    override fun onOriginalChanged(document: LoadedDocument) {
        // the edits are not on the page, where "Save a copy" would look for them
        if (!state.isShown(document) || fragment.isStale || isOfEarlierPage) {
            fail(document, document.request.uri)
            return
        }

        state.currentEditPayload = null
        fragment.opening.setApartFromOriginal(document)
        end(isOver = false)
    }

    override fun onSaveError(document: LoadedDocument, target: Uri?) {
        if (target != null && target == document.request.uri) {
            state.refusedWriteBack = target
        }
        fail(document, target)
    }

    /** Nothing was saved. [target] itself may be fine. */
    private fun fail(document: LoadedDocument, target: Uri?) {
        target?.let { (fragment.activity as? MainActivity)?.saves?.onFailed(it) }

        // said over another document too: nothing else tells that the edits were not written
        if (state.isShown(document)) {
            state.currentEditPayload = null
        }

        SnackbarHelper.show(
            fragment.requireActivity(),
            R.string.toast_error_save_failed,
            isIndefinite = true,
            isError = true,
        )
        // another document would take the message away
        end(isOver = false)
        keeper.offerLeftEdits()
    }

    /** The save under way is over: the document is what was saved, or as unsaved as before. */
    fun end(isOver: Boolean = true) {
        state.saving = null
        val waiting = afterSave.toList()
        afterSave.clear()
        if (!isOver && waiting.isNotEmpty()) {
            fragment.progress.dismiss()
        }
        waiting.forEach { it(isOver) }
    }

    /** The open entry is of [target] already while that loads, with [checkpoint] as its edits. */
    private fun followSave(target: Uri, checkpoint: String?) {
        val context = fragment.requireContext()
        val open = OpenDocuments.byId(context, state.openId) ?: return
        leftCheckpoint()?.let { Checkpoints.delete(context, it) }
        open.saveTo(target, PersistedUriPermissions.isRetained(context, target), checkpoint)
    }
}
