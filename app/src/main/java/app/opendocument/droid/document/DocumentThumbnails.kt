package app.opendocument.droid.document

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.security.MessageDigest

/**
 * The pictures of the recent documents on the home screen, one file per document uri. A picture the
 * file carries wins over one taken of the screen; none is kept of a password-protected file.
 */
object DocumentThumbnails {

    /** How wide a picture is kept, in pixels: a tile is drawn at about a third of that. */
    private const val WIDTH = 360

    private const val DIRECTORY = "thumbnails"

    /** Marks a picture the file carried, so a picture of the screen does not replace it. */
    private const val CARRIED = ".carried"

    /** The path of the picture of [uri], with the time it was taken: a new one is another key. */
    fun keyFor(context: Context, uri: Uri): String? =
        file(context, uri).takeIf { it.exists() }?.let { it.path + "?" + it.lastModified() }

    /** The picture [bytes] the document carries, in whatever format the core hands over. */
    fun storeCarried(context: Context, uri: Uri, bytes: ByteArray) {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return

        if (write(context, uri, bitmap)) {
            marker(context, uri).createNewFile()
        }
    }

    /** A picture of the document's first screen, unless the file carries one of its own. */
    fun storeTaken(context: Context, uri: Uri, bitmap: Bitmap) {
        if (!marker(context, uri).exists()) {
            write(context, uri, bitmap)
        }
    }

    fun delete(context: Context, uri: Uri) {
        file(context, uri).delete()
        marker(context, uri).delete()
    }

    /** Drops every picture whose document is not in [uris]. */
    fun prune(context: Context, uris: Collection<String>) {
        val keep = uris.map { name(Uri.parse(it)) }.toSet()

        directory(context).listFiles()?.forEach { file ->
            if (file.name.substringBefore('.') !in keep) {
                file.delete()
            }
        }
    }

    private fun write(context: Context, uri: Uri, bitmap: Bitmap): Boolean {
        val scaled =
            if (bitmap.width <= WIDTH) bitmap
            else
                Bitmap.createScaledBitmap(
                    bitmap,
                    WIDTH,
                    (bitmap.height.toLong() * WIDTH / bitmap.width).toInt().coerceAtLeast(1),
                    true,
                )

        // written aside and moved, so the home screen never reads half a picture
        val target = file(context, uri)
        val partial = File(target.path + ".partial")

        return try {
            partial.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            partial.renameTo(target)
        } catch (e: Exception) {
            partial.delete()
            false
        }
    }

    private fun file(context: Context, uri: Uri) = File(directory(context), name(uri) + ".jpg")

    private fun marker(context: Context, uri: Uri) = File(directory(context), name(uri) + CARRIED)

    private fun directory(context: Context) = File(context.filesDir, DIRECTORY).apply { mkdirs() }

    private fun name(uri: Uri): String =
        MessageDigest.getInstance("SHA-256").digest(uri.toString().toByteArray()).joinToString("") {
            "%02x".format(it)
        }
}
