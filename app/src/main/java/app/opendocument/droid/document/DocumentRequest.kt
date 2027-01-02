package app.opendocument.droid.document

import android.net.Uri
import android.os.Parcelable
import app.opendocument.droid.library.Origin
import kotlinx.parcelize.IgnoredOnParcel
import kotlinx.parcelize.Parcelize

/**
 * What the user asked for: a document to open, and how.
 *
 * [password] and [editable] are answered after the fact - by the password dialog, by entering edit
 * mode - and the request is re-issued, which is why they are mutable.
 */
@Parcelize
class DocumentRequest(
    val uri: Uri,
    val persistentUri: Boolean,
    /** Whether the edit mode is on. The render does not depend on it. */
    var editable: Boolean = false,
    var password: String? = null,
    /** The checkpoint this opens in place of what is at [uri]: the document starts unsaved. */
    var checkpoint: String? = null,
    /** What is at [uri] is no longer what the edits of [checkpoint] were made in. */
    var originChanged: Boolean = false,
    /** When what is at [uri] had last changed as it was read, or null where unknown. */
    var modified: Long? = null,
    /** What is at [uri] could not be read as the edits of [checkpoint] were opened. */
    var originMissing: Boolean = false,
) : Parcelable {

    /** What our own save left at [uri] since it was read. */
    @IgnoredOnParcel var written: Origin? = null
}
