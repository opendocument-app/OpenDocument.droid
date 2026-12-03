package app.opendocument.droid.background

import android.content.Context
import androidx.webkit.WebViewCompat
import app.opendocument.core.DocumentType
import app.opendocument.core.FileType
import app.opendocument.core.Odr

/**
 * Whether a text document shows as pages: odrcore's textDocumentMargin, and textDocumentPagination
 * where [canPaginate]. Changes require re-rendering.
 */
object PaginationSetting {

    /** The first Chromium with `replaceChildren`; the core's pagination shows nothing without. */
    private const val MIN_WEBVIEW_VERSION = 86

    private const val PREF_PAGINATION_ENABLED = "pagination_enabled"

    /** On unless the user says otherwise: the pages are the document as it was written. */
    const val DEFAULT_ENABLED: Boolean = true

    fun isEnabled(context: Context): Boolean =
        AppPreferences.of(context).getBoolean(PREF_PAGINATION_ENABLED, DEFAULT_ENABLED)

    fun canPaginate(context: Context): Boolean {
        val version = WebViewCompat.getCurrentWebViewPackage(context)?.versionName
        return (version?.substringBefore('.')?.toIntOrNull() ?: 0) >= MIN_WEBVIEW_VERSION
    }

    /** Whether [mimeType] is a text document whose layout supports side margins. */
    fun affects(mimeType: String?): Boolean {
        // not lowercased, and for the same reason as DocumentDarkening.fileTypeOf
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
