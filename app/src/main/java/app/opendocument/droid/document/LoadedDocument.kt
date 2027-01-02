package app.opendocument.droid.document

import android.net.Uri
import android.os.Parcelable
import app.opendocument.core.DocumentType
import app.opendocument.core.Odr
import kotlinx.parcelize.Parcelize

/**
 * A rendered document with one URI per part. [partCuts] identifies truncated sheets; [editing],
 * [readsAsDocument], [hasText], [pageSize] and [locale] come from the core. [singlePage] is the
 * layout it was rendered with: one page at a time. With [wholeWorkbook] there is one URI for all
 * the sheets [partTitles] names, and the page shows one of them.
 */
@Parcelize
data class LoadedDocument(
    val request: DocumentRequest,
    val file: IdentifiedFile,
    val partTitles: List<String?>,
    val partUris: List<Uri>,
    val partCuts: List<SheetCut?>,
    val editing: EditingKind,
    val readsAsDocument: Boolean,
    val hasText: Boolean,
    val pageSize: PageSize?,
    val locale: String?,
    val singlePage: Boolean,
    val wholeWorkbook: Boolean = false,
) : Parcelable {
    /** A drawing or a template of one, which takes a picture without a caret. */
    val isDrawing: Boolean
        get() = file.mimeType?.startsWith("application/vnd.oasis.opendocument.graphics") == true

    val isPresentation: Boolean
        get() {
            val type = file.mimeType?.let { Odr.fileTypeByMimetype(it) } ?: return false
            return Odr.documentTypeByFileType(type) == DocumentType.PRESENTATION
        }
}
