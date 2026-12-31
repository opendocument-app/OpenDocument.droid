package app.opendocument.droid.document

import android.util.Log
import app.opendocument.core.DecodedFile
import app.opendocument.core.Document
import app.opendocument.core.EncryptionState
import app.opendocument.core.File as CoreFile
import app.opendocument.core.Odr
import app.opendocument.core.OdrException
import java.io.IOException

/** Opens files with the core. */
object CoreFiles {

    /**
     * [inputPath], decrypted with [password] where it is encrypted. [filename] is the document's
     * own, which a cached copy has lost and Markdown is only told by.
     */
    fun openDecrypted(
        inputPath: String,
        password: String?,
        filename: String?,
    ): DecodedFile {
        val file = CoreFile(inputPath, filename).use { Odr.open(it) }

        if (!file.passwordEncrypted()) {
            return file
        }

        // the core's answer, not a list of ours: a legacy .doc, .ppt or .xls has no way in
        // whatever the password, so the prompt would be a dialog that can never close
        if (!file.capabilities().decrypt) {
            throw UndecryptableFile(inputPath)
        }

        if (password == null) {
            throw OdrException.FileEncrypted(inputPath)
        }

        return file.decrypt(password)
    }

    /** The document [file] holds: a document file's, the one sheet of a csv, or a markdown text. */
    fun documentOf(file: DecodedFile): Document? =
        when {
            file.isDocumentFile -> file.asDocumentFile().document()
            file.isCsvFile -> documentOfText { file.asCsvFile().document() }
            file.isMarkdownFile -> documentOfText { file.asMarkdownFile().document() }
            else -> null
        }

    /** Null in an encoding the core cannot decode, which is still shown as plain text. */
    private fun documentOfText(open: () -> Document): Document? =
        try {
            open()
        } catch (e: OdrException) {
            Log.w(TAG, "no document in this text", e)
            null
        }

    fun isDecrypted(file: DecodedFile): Boolean =
        file.encryptionState() == EncryptionState.DECRYPTED

    /** An encrypted file whose format odrcore cannot decrypt, whatever the password. */
    class UndecryptableFile(path: String) : IOException("cannot be decrypted: $path")

    private const val TAG = "CoreFiles"
}
