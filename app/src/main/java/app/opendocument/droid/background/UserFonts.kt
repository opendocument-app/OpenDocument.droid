package app.opendocument.droid.background

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.IOException

/**
 * The fonts the user gave the app, for documents that name a font neither they nor the device
 * bring. Copies, since the core reads files and not content uris.
 */
object UserFonts {

    /** What the core reads from a directory of fonts. */
    private val EXTENSIONS = setOf("ttf", "otf", "ttc")

    /** How deep below the chosen folder fonts are looked for. */
    private const val MAX_DEPTH = 5

    /** Where the core finds them; it may not exist. Never backed up, as fonts are large. */
    fun directory(context: Context): File = File(context.noBackupFilesDir, "fonts")

    fun count(context: Context): Int = directory(context).list()?.size ?: 0

    fun clear(context: Context) {
        directory(context).deleteRecursively()
    }

    /**
     * Replaces the fonts by those in the folder [tree] and returns how many there are. A folder
     * without any, or one that cannot be read, leaves the fonts as they were. Off the main thread.
     */
    @Synchronized
    fun import(context: Context, tree: Uri): Int {
        val incoming = File(context.noBackupFilesDir, "fonts-incoming")
        incoming.deleteRecursively()
        if (!incoming.mkdirs()) {
            throw IOException("cannot create $incoming")
        }

        try {
            val fonts = fontsIn(context, tree, DocumentsContract.getTreeDocumentId(tree), MAX_DEPTH)
            fonts.forEachIndexed { index, (uri, name) ->
                val input =
                    context.contentResolver.openInputStream(uri)
                        ?: throw IOException("cannot read a font")
                // numbered, as two folders may have fonts of one name
                val extension = name.substringAfterLast('.').lowercase()
                StreamUtil.copy(input, File(incoming, "$index.$extension"))
            }

            if (fonts.isNotEmpty()) {
                clear(context)
                if (!incoming.renameTo(directory(context))) {
                    throw IOException("cannot move the fonts into place")
                }
            }

            return fonts.size
        } finally {
            incoming.deleteRecursively()
        }
    }

    internal fun isFont(name: String): Boolean =
        !name.startsWith(".") && name.substringAfterLast('.', "").lowercase() in EXTENSIONS

    private fun fontsIn(
        context: Context,
        tree: Uri,
        folder: String,
        depth: Int,
    ): List<Pair<Uri, String>> {
        val fonts = mutableListOf<Pair<Uri, String>>()
        val folders = mutableListOf<String>()

        val cursor =
            context.contentResolver.query(
                DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder),
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                ),
                null,
                null,
                null,
            ) ?: throw IOException("cannot list the folder")
        cursor.use {
            while (it.moveToNext()) {
                val id = it.getString(0)
                val name = it.getString(1).orEmpty()
                if (it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    folders += id
                } else if (isFont(name)) {
                    fonts += DocumentsContract.buildDocumentUriUsingTree(tree, id) to name
                }
            }
        }

        if (depth > 0) {
            folders.forEach { fonts += fontsIn(context, tree, it, depth - 1) }
        }

        return fonts
    }
}
