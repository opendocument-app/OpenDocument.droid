package app.opendocument.droid.document

import android.net.Uri
import android.os.Parcel
import android.os.Parcelable
import app.opendocument.core.DocumentType
import app.opendocument.core.Odr
import app.opendocument.droid.files.ParcelUtil

/**
 * A rendered document with one URI per part. [partCuts] identifies truncated sheets; [editing],
 * [readsAsDocument], [hasText], [pageSize] and [locale] come from the core. [singlePage] is the
 * layout it was rendered with: one page at a time. With [wholeWorkbook] there is one URI for all
 * the sheets [partTitles] names, and the page shows one of them.
 */
class LoadedDocument(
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

    /** This document as [request] asks for it: what it was rendered from stays the same. */
    fun with(request: DocumentRequest): LoadedDocument =
        LoadedDocument(
            request,
            file,
            partTitles,
            partUris,
            partCuts,
            editing,
            readsAsDocument,
            hasText,
            pageSize,
            locale,
            singlePage,
            wholeWorkbook,
        )

    override fun describeContents(): Int = 0

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeParcelable(request, 0)
        parcel.writeParcelable(file, 0)
        parcel.writeList(partTitles)
        parcel.writeList(partUris)
        parcel.writeList(partCuts)
        parcel.writeInt(editing.ordinal)
        ParcelUtil.writeBoolean(parcel, readsAsDocument)
        ParcelUtil.writeBoolean(parcel, hasText)
        // 0 for none, which no page measures
        parcel.writeInt(pageSize?.widthMils ?: 0)
        parcel.writeInt(pageSize?.heightMils ?: 0)
        parcel.writeString(locale)
        ParcelUtil.writeBoolean(parcel, singlePage)
        ParcelUtil.writeBoolean(parcel, wholeWorkbook)
    }

    companion object {
        // @JvmField because the framework looks CREATOR up as a static field
        @JvmField
        val CREATOR: Parcelable.Creator<LoadedDocument> =
            object : Parcelable.Creator<LoadedDocument> {

                @Suppress("DEPRECATION") // typed readParcelable needs API 33
                override fun createFromParcel(parcel: Parcel): LoadedDocument {
                    // in the order writeToParcel wrote them
                    val classLoader = LoadedDocument::class.java.classLoader
                    val request = checkNotNull(parcel.readParcelable<DocumentRequest>(classLoader))
                    val file = checkNotNull(parcel.readParcelable<IdentifiedFile>(classLoader))

                    val partTitles = ArrayList<String?>()
                    parcel.readList(partTitles, classLoader)

                    val partUris = ArrayList<Uri>()
                    parcel.readList(partUris, classLoader)

                    val partCuts = ArrayList<SheetCut?>()
                    parcel.readList(partCuts, classLoader)

                    val editing = EditingKind.entries[parcel.readInt()]
                    val readsAsDocument = ParcelUtil.readBoolean(parcel)
                    val hasText = ParcelUtil.readBoolean(parcel)
                    val widthMils = parcel.readInt()
                    val heightMils = parcel.readInt()
                    val locale = parcel.readString()
                    val singlePage = ParcelUtil.readBoolean(parcel)
                    val wholeWorkbook = ParcelUtil.readBoolean(parcel)

                    return LoadedDocument(
                        request,
                        file,
                        partTitles,
                        partUris,
                        partCuts,
                        editing,
                        readsAsDocument,
                        hasText,
                        if (widthMils > 0 && heightMils > 0) PageSize(widthMils, heightMils)
                        else null,
                        locale,
                        singlePage,
                        wholeWorkbook,
                    )
                }

                override fun newArray(size: Int): Array<LoadedDocument?> = arrayOfNulls(size)
            }
    }
}
