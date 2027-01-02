package app.opendocument.droid.document

import android.net.Uri
import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/**
 * The working copy of a document and what it turned out to be - see [FileIdentifier].
 *
 * Only ever made from a file that was cached whole, so holding one *is* the answer to whether the
 * document could be read. [mimeType] is null when nothing could name the bytes.
 */
@Parcelize
class IdentifiedFile(
    val cacheUri: Uri,
    val filename: String,
    val mimeType: String?,
    val extension: String?,
) : Parcelable
