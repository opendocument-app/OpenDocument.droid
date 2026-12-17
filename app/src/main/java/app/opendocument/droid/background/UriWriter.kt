package app.opendocument.droid.background

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/** Writes a whole file over a content uri. */
object UriWriter {

    /**
     * Copies [source] over [uri]. False if the provider would not truncate and the descriptor did
     * not let us cut the tail off ourselves.
     *
     * @param onFallback told when the provider refused "wt" and plain "w" is used instead
     */
    fun write(
        context: Context,
        uri: Uri,
        source: File,
        onFallback: (Exception) -> Unit = {},
    ): Boolean {
        // "wt", not the default "w": not every provider truncates for "w", and the tail of a
        // longer previous document left behind is what stops an odt or docx opening
        var truncated = true

        val descriptor =
            try {
                context.contentResolver.openFileDescriptor(uri, "wt")
            } catch (e: Exception) {
                onFallback(e)
                truncated = false

                context.contentResolver.openFileDescriptor(uri, "w")
            }

        checkNotNull(descriptor) { "cannot write $uri" }

        try {
            // not closed: the descriptor owns the fd, and closing it twice aborts the process
            val output = FileOutputStream(descriptor.fileDescriptor)
            FileInputStream(source).use { it.copyTo(output) }
            output.flush()

            // -1 for a pipe, whose reader sees nothing but what was written
            val size = descriptor.statSize
            if (size >= 0) {
                if (size > source.length()) {
                    output.channel.truncate(source.length())
                }

                truncated = true
            }

            sync(descriptor)
        } catch (e: Throwable) {
            // a provider that uploads on close, as Nextcloud does, keeps the server copy when told
            // the write failed - a plain close would send the half written file
            try {
                descriptor.closeWithError(e.toString())
            } catch (ignored: IOException) {}

            throw e
        }

        descriptor.close()

        return truncated
    }

    private fun sync(descriptor: ParcelFileDescriptor) {
        try {
            Os.fsync(descriptor.fileDescriptor)
        } catch (e: ErrnoException) {
            // pipes and sockets cannot be synced, and have nothing to sync
        }
    }
}
