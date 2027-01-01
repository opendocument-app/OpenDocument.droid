package app.opendocument.droid.ui.document

import app.opendocument.droid.R
import app.opendocument.droid.document.LoadedDocument
import app.opendocument.droid.document.ReadingPosition
import app.opendocument.droid.library.Checkpoints
import app.opendocument.droid.library.OpenDocument
import app.opendocument.droid.library.OpenDocuments
import app.opendocument.droid.nonfree.AnalyticsManager
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.ui.SnackbarHelper
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.DocumentViewModel
import app.opendocument.droid.ui.activity.MainActivity
import app.opendocument.droid.ui.widget.PageView
import java.util.UUID

/**
 * Keeps the edits of the document on screen as a checkpoint, and its entry among the
 * [OpenDocuments] in step with them.
 */
class EditsKeeper(
    private val fragment: DocumentFragment,
    private val state: DocumentViewModel,
    private val analyticsManager: AnalyticsManager,
    crashManager: CrashManager,
) {

    private val autosaveSource =
        object : Autosave.Source {
            override val document: LoadedDocument?
                get() = state.lastDocument

            override val pageView: PageView?
                get() = fragment.pageView

            override val position: ReadingPosition?
                get() = fragment.currentPosition()

            override val isDirty: Boolean
                get() = fragment.hasUnsavedEdits()

            override val isPageDirty: Boolean
                get() = state.editsDirty

            override val session: Checkpoints.Session?
                get() = state.session

            override fun onNotKept(time: Long) {
                analyticsManager.report("checkpoint_failed")
                val activity = fragment.activity as? MainActivity ?: return

                SnackbarHelper.show(
                    activity,
                    fragment.getString(
                        R.string.checkpoint_failed,
                        CheckpointTime.format(activity, time),
                    ),
                    SnackbarHelper.Action(R.string.action_save_copy) {
                        activity.saves.save(fragment, asCopy = true)
                    },
                    isIndefinite = true,
                    isError = true,
                )
            }
        }

    val autosave =
        Autosave(fragment.requireContext().applicationContext, crashManager, autosaveSource)

    /** The edits [document] gets from here on have a checkpoint of their own. */
    fun startSession(document: LoadedDocument) {
        if (state.session == null || state.sessionFile != document.file.cacheUri) {
            state.session = Checkpoints.Session(document.request.checkpoint)
            state.sessionFile = document.file.cacheUri
        }
        followSession()
    }

    /** After a crash, this tells which checkpoint has the edits of the open document. */
    private fun followSession() {
        val open = fragment.openDocument ?: return
        if (open.window != null && open.session != state.session?.id) {
            open.followSession(state.session?.id)
        }
    }

    /** The edits are saved, or given up. */
    fun endSession() {
        autosave.reset()
        state.session?.let { Checkpoints.delete(fragment.requireContext(), it) }
        state.session = null
        followSession()
    }

    /** The activity was made anew, as for the dark theme: the page, and the edits on it, went. */
    fun offerLostEdits() {
        // the page may have been left before it told of its first edit
        if (!state.editsDirty && !state.wasEditing && !state.asksAboutNewerEdits) {
            return
        }

        state.asksAboutNewerEdits = state.lastDocument?.request?.checkpoint != null
        fragment.setEditState(dirty = false, canUndo = false, canRedo = false)
        state.leftSession = state.leftSession ?: state.session
        state.session = null
        state.lastDocument?.let { startSession(it) }
        offerLeftEdits()
    }

    /** Asks about the edits of a page that is gone, unless a save of them is still to come. */
    fun offerLeftEdits() {
        val document = state.lastDocument ?: return
        if (state.leftSession == null || isBeingSaved(document)) {
            return
        }

        state.leftSession = null
        // the newer edits of a restored document are kept under its own name
        offerKeptEdits(document, except = emptyList())
    }

    private fun isBeingSaved(document: LoadedDocument): Boolean =
        state.saving != null ||
            (fragment.activity as? MainActivity)?.saves?.savingCopy == document.file.cacheUri

    /** [payload] was saved, and is not to be asked about. */
    fun endLeftSession(payload: String?) {
        val left = state.leftSession ?: return
        state.leftSession = null
        // that of a restored document goes on, and ends with the page
        if (payload != null && left.id != state.session?.id) {
            Checkpoints.deleteSaved(fragment.requireContext(), left, payload)
        }
    }

    fun offerKeptEdits(
        document: LoadedDocument,
        except: List<String?> = listOf(state.session?.id),
    ) {
        Checkpoints.find(
            fragment.requireContext(),
            document.request.uri,
            document.file.cacheUri,
            except = except + OpenDocuments.checkpoints(fragment.requireContext(), state.openId),
            own = state.session?.id,
        ) {
            val isShown = it.id == document.request.checkpoint && it.time == state.restoredTime
            if (fragment.isAdded && !isShown && state.isShown(document)) {
                (fragment.activity as? MainActivity)?.checkpointOffers?.offer(it, fragment)
            }
        }
    }

    /** The open entry follows what is on screen. */
    fun followOpenDocument(document: LoadedDocument) {
        val context = fragment.requireContext()
        var open = OpenDocuments.byId(context, state.openId)
        if (open == null) {
            open =
                OpenDocument(
                    document.request.uri,
                    document.request.persistentUri,
                    document.file,
                    id = state.openId ?: UUID.randomUUID().toString(),
                )
            state.openId = open.id
            OpenDocuments.add(context, open)
        }

        open.show(
            document,
            fragment.activity as? MainActivity,
            state.session?.id,
            fragment.hasUnsavedEdits(),
        )
    }

    /** The window is gone, and the document lives on as what was kept of it. */
    fun leaveWithWindow() {
        val open = fragment.openDocument ?: return
        if (open.window !== fragment.activity) {
            return
        }

        val session = open.loseWindow(state.wasEditing) ?: return
        // the last edits may still be on their way, or there were none
        Checkpoints.isKept(fragment.requireContext().applicationContext, session) { isKept ->
            open.settle(session, isKept)
        }
    }

    /** The dot of the tab. */
    fun followUnsavedEdits() {
        val context = fragment.context ?: return
        val open = OpenDocuments.byId(context, state.openId) ?: return
        if (
            state.pending == null &&
                open.checkpoint == null &&
                open.isDirty != fragment.hasUnsavedEdits()
        ) {
            open.setDirty(fragment.hasUnsavedEdits())
        }
    }
}
