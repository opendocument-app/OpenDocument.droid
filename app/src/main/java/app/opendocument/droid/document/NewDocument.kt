package app.opendocument.droid.document

import android.content.Context
import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import app.opendocument.core.FileType
import app.opendocument.core.Odr
import app.opendocument.droid.R
import app.opendocument.droid.settings.AppPreferences
import java.io.File

/** The empty documents New offers, made by the core in the open document's cache. */
object NewDocument {

    private const val PREF_OFFICE = "new_document_office"

    /** A kind of document, in the OpenDocument format and in the Office one. */
    class Kind(
        @param:StringRes val label: Int,
        @param:DrawableRes val icon: Int,
        val openDocument: FileType,
        val office: FileType,
    ) {
        fun type(office: Boolean) = if (office) this.office else openDocument
    }

    /** The format New's switch was left at, for all three kinds; OpenDocument until then. */
    fun office(context: Context): Boolean =
        AppPreferences.of(context).getBoolean(PREF_OFFICE, false)

    fun setOffice(context: Context, office: Boolean) {
        AppPreferences.of(context).edit().putBoolean(PREF_OFFICE, office).apply()
    }

    /** Those the core can make in both formats. */
    val KINDS: List<Kind> by lazy {
        listOf(
                Kind(
                    R.string.new_text_document,
                    R.drawable.ic_document_text,
                    FileType.OPENDOCUMENT_TEXT,
                    FileType.OFFICE_OPEN_XML_DOCUMENT,
                ),
                Kind(
                    R.string.new_spreadsheet,
                    R.drawable.ic_document_spreadsheet,
                    FileType.OPENDOCUMENT_SPREADSHEET,
                    FileType.OFFICE_OPEN_XML_WORKBOOK,
                ),
                Kind(
                    R.string.new_presentation,
                    R.drawable.ic_document_presentation,
                    FileType.OPENDOCUMENT_PRESENTATION,
                    FileType.OFFICE_OPEN_XML_PRESENTATION,
                ),
            )
            .filter { creatable(it.openDocument) && creatable(it.office) }
    }

    /** The ending a row shows, such as ".odt". */
    fun endingOf(type: FileType): String = "." + Odr.fileExtensionByFileType(type)

    /**
     * An empty document of [type], named [name] and the type's extension, and the uri it is opened
     * by. Saving it asks where to, as a document from the cache always does.
     */
    fun create(context: Context, type: FileType, name: String): Uri {
        val directory = checkNotNull(FileCache.createCacheFile(context).parentFile)
        val file = File(directory, name + "." + Odr.fileExtensionByFileType(type))

        Odr.createDocument(type).use { it.save(file.path) }

        return FileCache.getCacheFileUri(context, file)
    }

    private fun creatable(type: FileType) = Odr.capabilitiesByFileType(type)?.create == true
}
