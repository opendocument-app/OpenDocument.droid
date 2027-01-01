package app.opendocument.droid.document

import android.net.Uri
import app.opendocument.core.DocumentType
import app.opendocument.core.FileType
import app.opendocument.core.Odr

/**
 * A document that [CoreLoader] serves, and what the core says about it.
 *
 * [sheets] are set where one page holds all of them: in an editable workbook, so that sheets can be
 * added, moved and deleted. Elsewhere each of [views] is a page of its own. [locale] is the
 * language the document states, as a BCP 47 tag, and [thumbnail] the picture it carries, unless it
 * was locked. An image has no text to read aloud: [hasText].
 */
class HostedDocument(
    val views: List<HostedView>,
    val sheets: List<HostedView>?,
    val fileType: FileType,
    val editing: EditingKind,
    val hasText: Boolean,
    val pageSize: PageSize?,
    val locale: String?,
    val singlePage: Boolean,
    val thumbnail: ByteArray?,
) {
    /**
     * Whether the core reads it as a document rather than only showing it - true of csv and
     * markdown as well as the document formats, false of an image or an archive.
     */
    private val readsAsDocument: Boolean
        get() =
            (Odr.documentTypeByFileType(fileType) ?: DocumentType.UNKNOWN) != DocumentType.UNKNOWN

    fun loaded(request: DocumentRequest, file: IdentifiedFile): LoadedDocument {
        val parts = sheets ?: views

        return LoadedDocument(
            request,
            file,
            parts.map { it.name },
            views.map { Uri.parse(it.url) },
            parts.map { it.sheetCut },
            editing,
            readsAsDocument,
            hasText,
            pageSize,
            locale,
            singlePage,
            wholeWorkbook = sheets != null,
        )
    }
}

/**
 * A translated view of a document, ready to be opened in the WebView. [sheetCut] is set only where
 * the budget cut this view's sheet.
 */
data class HostedView(val name: String, val url: String, val sheetCut: SheetCut?)
