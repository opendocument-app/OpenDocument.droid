package app.opendocument.droid.background

import android.content.Context
import androidx.core.content.edit
import app.opendocument.core.FileType
import app.opendocument.core.Odr

/**
 * Whether a pdf shows one page at a time, turned sideways like a book: odrcore's single-page
 * layout. Changes require re-rendering.
 */
object PageByPageSetting {

    private const val PREF_PAGE_BY_PAGE = "pdf_page_by_page"

    fun isEnabled(context: Context): Boolean =
        AppPreferences.of(context).getBoolean(PREF_PAGE_BY_PAGE, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        AppPreferences.of(context).edit { putBoolean(PREF_PAGE_BY_PAGE, enabled) }
    }

    fun affects(mimeType: String?): Boolean =
        mimeType?.let { Odr.fileTypeByMimetype(it) } == FileType.PORTABLE_DOCUMENT_FORMAT
}
