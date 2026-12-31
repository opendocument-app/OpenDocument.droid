package app.opendocument.droid.ui.document

import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.WindowManager
import android.widget.EditText
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.edit
import app.opendocument.droid.R
import app.opendocument.droid.document.EditingKind
import app.opendocument.droid.document.InsertedPicture
import app.opendocument.droid.settings.SignatureStore
import app.opendocument.droid.ui.SnackbarHelper
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.widget.SignatureDialog
import app.opendocument.droid.ui.widget.SignaturePad
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray

/**
 * What is put into a document from outside of it: a picture, a comment, a signature or a slide. To
 * be made with the [fragment], as the picture's picker is registered then.
 */
class DocumentInserts(private val fragment: DocumentFragment) {

    /** Hears which tool the page has armed, or null for none. */
    var onToolArmed: (String?) -> Unit = {}

    /** Hears why the page takes no slide. */
    var onRefused: (String) -> Unit = {}

    private val handler = Handler(Looper.getMainLooper())
    private var signatureDialog: SignatureDialog? = null
    private var commentDialog: Dialog? = null

    /** The picked picture on its way into the page. */
    private val picturePicker =
        fragment.registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            uri?.let { insertPicture(it) }
        }

    fun table() = atTheCaret { fragment.pageView?.editor?.insertTable() }

    fun comment() = atTheCaret { askForComment() }

    /** A slide and a drawing take a picture without a caret. */
    fun picture() {
        val needsNoCaret =
            fragment.editingKind == EditingKind.PRESENTATION ||
                fragment.lastDocument?.isDrawing == true
        if (needsNoCaret) pickPicture() else atTheCaret { pickPicture() }
    }

    /** Runs [insert] if the text has a caret to put something at. If not, asks for one. */
    private fun atTheCaret(insert: () -> Unit) {
        val page = fragment.pageView ?: return
        page.editor.askForCaret { hasCaret ->
            if (!fragment.isAdded || page !== fragment.pageView || !fragment.isEditing()) {
                return@askForCaret
            }
            if (hasCaret) {
                insert()

                return@askForCaret
            }

            onToolArmed(null)
            SnackbarHelper.show(
                fragment.requireActivity(),
                R.string.insert_needs_cursor,
            )
        }
    }

    /** The system's picker, which hands over the one picture and needs no permission. */
    private fun pickPicture() {
        fragment.pageView?.editor?.keepSelection()
        try {
            picturePicker.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        } catch (e: ActivityNotFoundException) {
            fragment.crashManager.log(e)
            sayPictureFailed()
        }
    }

    private fun insertPicture(uri: Uri) {
        val context = fragment.requireContext().applicationContext
        val document = fragment.lastDocument
        Thread {
            val picture =
                try {
                    InsertedPicture.read(context, uri)
                } catch (e: Exception) {
                    fragment.crashManager.log(e)
                    null
                } catch (e: OutOfMemoryError) {
                    fragment.crashManager.log(e)
                    null
                }
            handler.post {
                if (
                    !fragment.isAdded || !fragment.isEditing() || document !== fragment.lastDocument
                ) {
                    return@post
                }
                if (picture == null) sayPictureFailed()
                else fragment.pageView?.editor?.insertPicture(picture)
            }
        }
            .start()
    }

    private fun sayPictureFailed() {
        SnackbarHelper.show(
            fragment.requireActivity(),
            R.string.picture_failed,
            isError = true,
        )
    }

    /** The comment and the name on it, which the next one starts with. */
    private fun askForComment() {
        val pageView = fragment.pageView ?: return
        val document = fragment.lastDocument
        pageView.editor.keepSelection()

        val builder = MaterialAlertDialogBuilder(fragment.requireContext())
        val fields = LayoutInflater.from(builder.context).inflate(R.layout.dialog_comment, null)
        val text = fields.findViewById<EditText>(R.id.comment_text)
        val author = fields.findViewById<EditText>(R.id.comment_author)
        val preferences =
            fragment.requireContext().getSharedPreferences(COMMENTS, Context.MODE_PRIVATE)
        author.setText(preferences.getString(COMMENT_AUTHOR, ""))

        val dialog =
            builder
                .setTitle(R.string.tool_insert_comment)
                .setView(fields)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    // the page takes one line without tabs
                    val line = { field: EditText ->
                        field.text.toString().replace(Regex("\\s+"), " ").trim()
                    }
                    if (line(text).isEmpty() || document !== fragment.lastDocument) {
                        return@setPositiveButton
                    }
                    preferences.edit { putString(COMMENT_AUTHOR, line(author)) }
                    pageView.editor.insertComment(line(text), line(author))
                }
                .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        commentDialog = dialog
        text.requestFocus()
    }

    /**
     * Arms the signature for a tap on the page. Without one kept, or to [drawNew], the pad opens
     * first, and the tool is armed once it is done.
     */
    fun signature(drawNew: Boolean) {
        val context = fragment.requireContext()
        val kept =
            if (drawNew) null else fragment.openDocument?.signature ?: SignatureStore.load(context)
        if (kept != null) {
            armSignature(kept, toggle = true)

            return
        }

        signatureDialog?.dismiss()
        signatureDialog =
            SignatureDialog(
                    context,
                    if (drawNew) R.string.signature_draw_new else R.string.signature_draw,
                ) { strokes, keep ->
                    signatureDialog = null
                    if (keep == SignatureStore.Keep.DOCUMENT) {
                        SignatureStore.setKeep(context, keep)
                        fragment.openDocument?.signature = strokes
                    } else {
                        SignatureStore.save(context, strokes, keep)
                        fragment.openDocument?.signature = null
                    }
                    armSignature(strokes, toggle = false)
                }
                .also { it.show() }
    }

    private fun armSignature(strokes: JSONArray, toggle: Boolean) {
        val pageView = fragment.pageView ?: return
        pageView.editor.armStamp(strokes, SignaturePad.INK, SignaturePad.INK_WIDTH, toggle) { armed
            ->
            if (!fragment.isAdded) {
                return@armStamp
            }
            onToolArmed(armed)
            if (armed == "stamp") {
                SnackbarHelper.show(
                    fragment.requireActivity(),
                    R.string.signature_place,
                )
            }
        }
    }

    /** Adds a slide after the current one, asking for its layout where there is a choice. */
    fun slide(layouts: List<String>, index: Int? = null) {
        if (!fragment.isAdded) {
            return
        }

        when (layouts.size) {
            0 -> onRefused("unsupportedEdit")
            1 -> insertSlide(0, index)
            else ->
                MaterialAlertDialogBuilder(fragment.requireContext())
                    .setTitle(R.string.slide_layout_title)
                    .setItems(layouts.toTypedArray()) { _, which -> insertSlide(which, index) }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
        }
    }

    private fun insertSlide(layout: Int, index: Int?) {
        if (index == null) fragment.pageView?.pages?.insertSlide(layout)
        else fragment.pageView?.pages?.insertSlide(layout, index)
    }

    /** A dialog would leak the window of an activity being recreated. */
    fun dismissDialogs() {
        signatureDialog?.dismiss()
        signatureDialog = null
        commentDialog?.dismiss()
        commentDialog = null
    }

    private companion object {
        const val COMMENTS = "comments"
        const val COMMENT_AUTHOR = "author"
    }
}
