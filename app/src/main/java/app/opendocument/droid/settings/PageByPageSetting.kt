package app.opendocument.droid.settings

import android.content.Context
import androidx.core.content.edit
import app.opendocument.core.FileType
import app.opendocument.core.Odr

/**
 * Whether a pdf or a text document shows one page at a time, turned sideways like a book: odrcore's
 * single-page layout. Kept apart for the two, as a book reads well this way and a form does not.
 * Changes require re-rendering.
 */
object PageByPageSetting {

    private const val PREF_PDF = "pdf_page_by_page"
    private const val PREF_TEXT = "text_page_by_page"

    /**
     * Whether [mimeType] is a pdf or a text document, the kinds a page at a time is offered for.
     */
    fun affects(mimeType: String?): Boolean = keyOf(mimeType) != null

    /** Whether [mimeType] and [other] follow the same switch. */
    fun isShared(mimeType: String?, other: String?): Boolean =
        affects(mimeType) && keyOf(mimeType) == keyOf(other)

    fun isEnabled(context: Context, mimeType: String?): Boolean {
        val key = keyOf(mimeType) ?: return false

        return AppPreferences.of(context).getBoolean(key, false)
    }

    fun setEnabled(context: Context, mimeType: String?, enabled: Boolean) {
        val key = keyOf(mimeType) ?: return

        AppPreferences.of(context).edit { putBoolean(key, enabled) }
    }

    private fun keyOf(mimeType: String?): String? =
        when {
            isPdf(mimeType) -> PREF_PDF
            PaginationSetting.affects(mimeType) -> PREF_TEXT
            else -> null
        }

    private fun isPdf(mimeType: String?): Boolean =
        mimeType?.let { Odr.fileTypeByMimetype(it) } == FileType.PORTABLE_DOCUMENT_FORMAT
}
