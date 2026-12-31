package app.opendocument.droid.ui.document

import android.os.Handler
import android.os.Looper
import app.opendocument.droid.R
import app.opendocument.droid.document.CoreLoader
import app.opendocument.droid.document.DocumentLoader
import app.opendocument.droid.document.DocumentRequest
import app.opendocument.droid.document.IdentifiedFile
import app.opendocument.droid.document.LoadedDocument
import app.opendocument.droid.document.ReadingPosition
import app.opendocument.droid.library.OpenDocuments
import app.opendocument.droid.nonfree.AnalyticsConstants
import app.opendocument.droid.nonfree.AnalyticsManager
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.settings.ReviewInvitation
import app.opendocument.droid.ui.SnackbarHelper
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.DocumentViewModel
import app.opendocument.droid.ui.activity.MainActivity
import java.io.FileNotFoundException

/** Puts a loaded document on screen in [fragment], or says why there is none. */
class LoadOutcomes(
    private val fragment: DocumentFragment,
    private val state: DocumentViewModel,
    private val keeper: EditsKeeper,
    private val parts: DocumentParts,
    private val passwordPrompt: PasswordPrompt,
    private val handover: DocumentHandover,
    private val analyticsManager: AnalyticsManager,
    private val crashManager: CrashManager,
) : DocumentLoader.LoadListener {

    private val handler = Handler(Looper.getMainLooper())

    /** One that arrived while the activity was stopped, for [onStart]. */
    private var delayed: (() -> Unit)? = null

    private val activity: MainActivity
        get() = fragment.requireActivity() as MainActivity

    fun onStart() {
        val outcome = delayed ?: return
        delayed = null

        // posted: onStart runs inside the fragment manager's dispatch, where the commitNow()
        // that closeFailedDocument ends in throws
        handler.post(outcome)
    }

    /**
     * Whether an outcome for [request] can be acted on now. If not, [replay] is what [onStart] runs
     * instead - it has to be the caller's own callback, or a failure comes back as a success.
     */
    private fun take(request: DocumentRequest, file: IdentifiedFile?, replay: () -> Unit): Boolean {
        if (state.isReplaced(request)) {
            crashManager.log("dropping result of abandoned load: " + request.uri)

            return false
        }

        if (fragment.activity == null || fragment.isStateSaved) {
            delayed = replay

            return false
        }

        // needs to be kept for errors too for features like "Open With" to work
        state.lastRequest = request
        state.lastFile = file

        delayed = null

        return true
    }

    override fun onLoadSuccess(document: LoadedDocument, position: ReadingPosition?) {
        if (!take(document.request, document.file) { onLoadSuccess(document, position) }) {
            return
        }

        state.lastDocument = document
        state.rendersOriginal = false
        keeper.startSession(document)
        keeper.followOpenDocument(document)

        // clears lastSelectedTab, so what renderAgain put aside is read after it
        parts.clear()

        val load = state.pending
        state.pending = null
        val place = load?.position ?: position

        fragment.onLoaded(document, place)

        parts.open(document, place)
        fragment.showActions(document)

        // the escape hatch for a file we show rather than read: an image, an archive listing.
        // the core's answer, not the mime type: a markdown file is read as prose while its bytes
        // are still named text/plain
        if (!document.readsAsDocument) {
            offerReopen(R.string.toast_hint_unsupported_file, false)
        }

        fragment.progress.dismiss()

        state.endLoadIdling()

        // only a fresh open counts - a reload, the webview and the reload after a save reach here
        // with none pending. the ask itself waits for the document to be closed again, where
        // nothing is pending
        if (load?.fresh == true) {
            onOpened(document)
        } else if (load != null) {
            activity.onDocumentReopened(
                fragment,
                edit = load.edit,
                saysChanged = load.saysChanged && document.request.originChanged,
                saysGone = load.saysGone,
            )
        }
    }

    private fun onOpened(document: LoadedDocument) {
        ReviewInvitation.recordDocumentOpen(activity)
        activity.onDocumentShown(fragment)

        fragment.pageView?.let { page ->
            takeThumbnail(activity.window, page, document) {
                fragment.isResumed && state.lastDocument === document
            }
        }
        keeper.offerKeptEdits(document)
    }

    override fun onError(request: DocumentRequest, file: IdentifiedFile?, error: Throwable) {
        if (!take(request, file) { onError(request, file, error) }) {
            return
        }

        // giving up takes the fragment out of it
        val activity = this.activity
        endLoad()
        state.endLoadIdling()

        when {
            error is CoreLoader.NetworkDenied -> {
                giveUp()
                FailureDialogs(activity).offerNetworkPermission()
            }
            request.checkpoint != null -> sayCheckpointGone()
            error is FileNotFoundException -> {
                offerReopen(R.string.toast_error_find_file, true)
                giveUp()
            }
            error is OutOfMemoryError -> {
                offerReopen(R.string.toast_error_out_of_memory, true)
                giveUp()
            }
            // unreadable, or named and still not openable: nothing is ever going to be shown for
            // this file, so the dialog comes up over the landing screen
            else -> {
                giveUp()
                FailureDialogs(activity).offerContact()
            }
        }
    }

    /**
     * Handles rendering failures reported after [onLoadSuccess], returning to the landing screen
     * with a contact offer.
     */
    fun onPageFailed() {
        // already given up on, or a second view of the same failure
        if (state.lastDocument == null) {
            return
        }

        if (fragment.activity == null || fragment.isStateSaved) {
            delayed = { onPageFailed() }

            return
        }

        analyticsManager.report(
            "page_failed",
            AnalyticsConstants.PARAM_CONTENT_TYPE,
            state.lastFile?.mimeType,
        )

        val activity = this.activity
        endLoad()
        giveUp()
        FailureDialogs(activity).offerContact()
    }

    override fun onEncrypted(request: DocumentRequest, file: IdentifiedFile, canDecrypt: Boolean) {
        if (!take(request, file) { onEncrypted(request, file, canDecrypt) }) {
            return
        }

        endLoad()

        val load = state.pending
        if (!canDecrypt) {
            // no password opens one of these; another app might, which is what the bar offers
            offerReopen(R.string.toast_error_cannot_decrypt, true)
            giveUp()
        } else if (load?.request === request) {
            passwordPrompt.ask(load, file)
        }

        // after show(), so espresso does not go idle until the dialog is on screen
        state.endLoadIdling()
    }

    override fun onUnsupported(request: DocumentRequest, file: IdentifiedFile) {
        if (!take(request, file) { onUnsupported(request, file) }) {
            return
        }

        endLoad()
        state.endLoadIdling()

        if (request.checkpoint != null) {
            sayCheckpointGone()
        } else {
            offerReopen(R.string.toast_error_illegal_file_reopen, true)
            giveUp()
        }
    }

    private fun endLoad() {
        fragment.unload()
        fragment.progress.dismiss()
    }

    /** It is our copy of the edits that cannot be shown, and not the file of the user. */
    private fun sayCheckpointGone() {
        val activity = this.activity
        val open = OpenDocuments.byId(activity, state.openId)
        if (open != null) {
            // the document itself may still be fine, and says that its edits are gone
            open.loseEdits()
            fragment.opening.reopen(open)

            return
        }

        giveUp()
        SnackbarHelper.show(
            activity,
            R.string.checkpoint_gone,
            isIndefinite = true,
            isError = true,
        )
    }

    private fun offerReopen(description: Int, isIndefinite: Boolean) =
        handover.offer(
            activity,
            fragment.requireLastRequest(),
            state.lastFile,
            description,
            isIndefinite,
        )

    /**
     * Closes a failed document while retaining its error message. Password prompts keep the
     * document open.
     */
    private fun giveUp() = activity.closeFailedDocument(fragment)
}
