package app.opendocument.droid.document

import android.util.Log
import app.opendocument.core.Document
import app.opendocument.core.Odr
import java.io.File
import java.io.IOException

/** Applies the edits of a page to a document, and writes the result to a file of ours. */
object EditWriter {

    /**
     * Opens [inputPath] again, applies [payload] with the call [kind] takes and writes the result
     * to [outputPathPrefix] plus the file type's extension. Never a document held open since the
     * render: a failed edit can leave it half changed. What [password] opened is encrypted with it.
     * [onDropped] runs where the core refused edits and the file is written without them.
     */
    fun write(
        inputPath: String,
        password: String?,
        filename: String?,
        kind: EditingKind,
        payload: String,
        outputPathPrefix: String,
        onDropped: () -> Unit = {},
    ): File {
        CoreFiles.openDecrypted(inputPath, password, filename).use { file ->
            // not Odr.fileTypeToString, which gives names like "ooxml_encrypted"
            val extension = Odr.fileExtensionByFileType(file.fileType())
            val outputFile = File("$outputPathPrefix.$extension")

            when (kind) {
                EditingKind.NONE,
                EditingKind.ENCRYPTED -> throw IOException("cannot be written back: $inputPath")
                EditingKind.ANNOTATION -> outputFile.writeBytes(file.asPdfFile().annotate(payload))
                EditingKind.TEXT ->
                    file.asTextFile().let { textFile ->
                        textFile.edit(payload)
                        textFile.save(outputFile.path)
                    }
                EditingKind.DOCUMENT,
                EditingKind.SHEET,
                EditingKind.PRESENTATION ->
                    checkNotNull(file.findDocument()) { "not a document: $inputPath" }
                        .use { document ->
                            if (!applyEdits(document, payload)) {
                                onDropped()
                            }
                            if (CoreFiles.isDecrypted(file)) {
                                document.save(outputFile.path, checkNotNull(password))
                            } else {
                                document.save(outputFile.path)
                            }
                        }
            }

            return outputFile
        }
    }

    /**
     * Applies what the core takes of the operations of [payload], and answers whether all went in.
     */
    fun applyEdits(document: Document, payload: String): Boolean {
        val refused = document.editFitting(payload)
        refused.forEach { Log.w(TAG, "edit ${it.index()} refused: ${it.op()}, ${it.message()}") }

        return refused.isEmpty()
    }

    private const val TAG = "EditWriter"
}
