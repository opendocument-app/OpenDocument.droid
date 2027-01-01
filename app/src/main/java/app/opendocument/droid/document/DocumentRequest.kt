package app.opendocument.droid.document

import android.net.Uri
import android.os.Parcel
import android.os.Parcelable
import app.opendocument.droid.files.ParcelUtil
import app.opendocument.droid.library.Origin

/**
 * What the user asked for: a document to open, and how.
 *
 * [password] and [editable] are answered after the fact - by the password dialog, by entering edit
 * mode - and the request is re-issued, which is why they are mutable.
 */
class DocumentRequest(val uri: Uri, val persistentUri: Boolean) : Parcelable {

    /** Whether the edit mode is on. The render does not depend on it. */
    var editable: Boolean = false

    var password: String? = null

    /** The checkpoint this opens in place of what is at [uri]: the document starts unsaved. */
    var checkpoint: String? = null

    /** What is at [uri] is no longer what the edits of [checkpoint] were made in. */
    var originChanged: Boolean = false

    /** When what is at [uri] had last changed as it was read, or null where unknown. */
    var modified: Long? = null

    /** What our own save left at [uri] since it was read. */
    var written: Origin? = null

    /** What is at [uri] could not be read as the edits of [checkpoint] were opened. */
    var originMissing: Boolean = false

    @Suppress("DEPRECATION") // the typed readParcelable overload only exists since API 33
    private constructor(
        parcel: Parcel
    ) : this(
        checkNotNull(parcel.readParcelable(Uri::class.java.classLoader)),
        ParcelUtil.readBoolean(parcel),
    ) {
        editable = ParcelUtil.readBoolean(parcel)
        password = parcel.readString()
        checkpoint = parcel.readString()
        originChanged = ParcelUtil.readBoolean(parcel)
        modified = parcel.readValue(DocumentRequest::class.java.classLoader) as Long?
        originMissing = ParcelUtil.readBoolean(parcel)
    }

    override fun describeContents(): Int = 0

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeParcelable(uri, 0)
        ParcelUtil.writeBoolean(parcel, persistentUri)
        ParcelUtil.writeBoolean(parcel, editable)
        parcel.writeString(password)
        parcel.writeString(checkpoint)
        ParcelUtil.writeBoolean(parcel, originChanged)
        parcel.writeValue(modified)
        ParcelUtil.writeBoolean(parcel, originMissing)
    }

    companion object {
        // @JvmField because the framework looks CREATOR up as a static field
        @JvmField
        val CREATOR: Parcelable.Creator<DocumentRequest> =
            object : Parcelable.Creator<DocumentRequest> {
                override fun createFromParcel(parcel: Parcel): DocumentRequest =
                    DocumentRequest(parcel)

                override fun newArray(size: Int): Array<DocumentRequest?> = arrayOfNulls(size)
            }
    }
}
