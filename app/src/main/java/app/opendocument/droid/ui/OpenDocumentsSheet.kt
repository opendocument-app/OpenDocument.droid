package app.opendocument.droid.ui

import android.text.format.DateUtils
import android.view.View
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.opendocument.droid.R
import app.opendocument.droid.background.DocumentThumbnails
import app.opendocument.droid.background.OpenDocument
import app.opendocument.droid.background.OpenDocuments
import app.opendocument.droid.ui.activity.MainActivity
import app.opendocument.droid.ui.widget.LandingAdapter
import app.opendocument.droid.ui.widget.LandingItem
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/** The list of open documents: the home screen's tiles, each with a cross. */
class OpenDocumentsSheet(private val activity: MainActivity) : LandingAdapter.Listener {

    private val dialog = BottomSheetDialog(activity)
    private val adapter = LandingAdapter(this)
    private val follow: () -> Unit = { render() }

    fun show() {
        dialog.setContentView(R.layout.dialog_open_documents)

        val columns = maxOf(3, activity.resources.configuration.screenWidthDp / 120)
        val grid = GridLayoutManager(activity, minOf(columns, 5))
        grid.spanSizeLookup =
            object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int =
                    if (adapter.isFullWidth(position)) grid.spanCount else 1
            }
        val list = checkNotNull(dialog.findViewById<RecyclerView>(R.id.open_documents_list))
        list.layoutManager = grid
        list.adapter = adapter
        checkNotNull(dialog.findViewById<TextView>(R.id.open_documents_file)).setOnClickListener {
            dialog.dismiss()
            activity.analyticsManager.report("open_documents_file")
            activity.findDocument()
        }

        OpenDocuments.addListener(follow)
        dialog.setOnDismissListener { OpenDocuments.removeListener(follow) }
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        render()
        dialog.show()
    }

    fun dismiss() = dialog.dismiss()

    private fun render() {
        val documents = OpenDocuments.all(activity)
        if (documents.isEmpty()) {
            dialog.dismiss()
            return
        }

        adapter.submitList(
            documents
                .sortedWith(
                    compareByDescending<OpenDocument> { it.id in activity.halves.shownIds }
                        .thenByDescending { it.seen }
                )
                .map { itemOf(activity, it, closable = true, time = timeOf(it)) }
        )
    }

    private fun timeOf(document: OpenDocument): String =
        if (document.id in activity.halves.shownIds) activity.getString(R.string.open_documents_now)
        else
            DateUtils.getRelativeTimeSpanString(
                    document.seen,
                    System.currentTimeMillis(),
                    DateUtils.MINUTE_IN_MILLIS,
                )
                .toString()

    override fun onDocumentClicked(document: LandingItem.Document) {
        dialog.dismiss()
        document.open?.let { activity.switcher.show(it) }
    }

    override fun onDocumentClosed(document: LandingItem.Document) {
        document.open?.let { activity.switcher.close(it) }
    }

    override fun onDocumentHeld(document: LandingItem.Document, anchor: View) = Unit

    override fun onNewClicked() = Unit

    override fun onActionClicked(action: Int) = Unit

    override fun onOpenClicked() = Unit

    companion object {

        fun itemOf(
            activity: MainActivity,
            document: OpenDocument,
            closable: Boolean,
            time: String,
            favorite: Boolean = false,
        ): LandingItem.Document =
            LandingItem.Document(
                document.file.filename,
                document.uri,
                time,
                null,
                favorite = favorite,
                // the time it was taken tells a new picture from the one the screen holds
                picture =
                    DocumentThumbnails.fileFor(activity, document.uri)?.let {
                        it.path + "?" + it.lastModified()
                    },
                open = document.id,
                unsaved = document.hasUnsavedEdits,
                closable = closable,
            )
    }
}
