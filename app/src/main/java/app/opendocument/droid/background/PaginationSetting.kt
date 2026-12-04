package app.opendocument.droid.background

import android.content.Context
import app.opendocument.core.DocumentType
import app.opendocument.core.FileType
import app.opendocument.core.Odr

/**
 * Whether a text document shows as pages: odrcore's textDocumentMargin and textDocumentPagination.
 * Changes require re-rendering.
 */
object PaginationSetting {

    private const val PREF_PAGINATION_ENABLED = "pagination_enabled"

    /** On unless the user says otherwise: the pages are the document as it was written. */
    const val DEFAULT_ENABLED: Boolean = true

    fun isEnabled(context: Context): Boolean =
        AppPreferences.of(context).getBoolean(PREF_PAGINATION_ENABLED, DEFAULT_ENABLED)

    /** Whether [mimeType] is a text document whose layout supports side margins. */
    fun affects(mimeType: String?): Boolean {
        val fileType = mimeType?.let { Odr.fileTypeByMimetype(it) } ?: return false

        // pdf calls itself text too, but is fixed pages laid out by a frontend of its own that the
        // margin never reaches
        if (fileType == FileType.PORTABLE_DOCUMENT_FORMAT) {
            return false
        }

        return Odr.documentTypeByFileType(fileType) == DocumentType.TEXT
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        AppPreferences.of(context).edit().putBoolean(PREF_PAGINATION_ENABLED, enabled).apply()
    }
}
