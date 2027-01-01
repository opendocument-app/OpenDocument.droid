package app.opendocument.droid.document

import android.util.Log
import app.opendocument.core.Document
import app.opendocument.core.Odr
import java.io.File
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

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
                    checkNotNull(CoreFiles.documentOf(file)) { "not a document: $inputPath" }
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
     * Applies the operations of [payload], and answers whether all went in. The core takes a
     * payload whole or not at all, so after a refusal they go in one by one. A refused operation
     * that only sets a property or a cell is left out alone. After any other, the rest could land
     * in the wrong place, so it is left out too.
     */
    fun applyEdits(document: Document, payload: String): Boolean {
        val operations = JSONObject(payload).getJSONArray("ops")
        val names = List(operations.length()) { operations.getJSONObject(it).getString("op") }

        if (names.none { it in LASTING_OPERATIONS }) {
            try {
                document.edit(payload)

                return true
            } catch (e: Exception) {
                // half of it is in, and must not go in a second time
                val isHalfDone = e.message.orEmpty().contains("could not be taken back")
                if (names.isEmpty() || isHalfDone) {
                    throw e
                }
                Log.w(TAG, "edits refused", e)
            }
        }

        var complete = true
        for ((index, name) in names.withIndex()) {
            val single =
                JSONObject().put("version", 3).put("ops", JSONArray().put(operations.get(index)))
            try {
                document.edit(single.toString())
            } catch (e: Exception) {
                Log.w(TAG, "edit refused: $name", e)
                complete = false
                if (!name.startsWith("set") || name == "setText") {
                    break
                }
            }
        }

        return complete
    }

    private const val TAG = "EditWriter"

    /**
     * What the core cannot take back. A payload it refuses after one of them would leave the
     * document half changed.
     */
    private val LASTING_OPERATIONS = setOf("deleteRows", "deleteColumns", "setListStart")
}
