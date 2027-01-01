package app.opendocument.droid.document

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.IOException

/** A picked picture as `odr.editing.insertImage` takes it, which sizes it. */
class InsertedPicture(val data: ByteArray, val type: String) {

    companion object {

        /** The most the page takes. */
        private const val MAX_BYTES = 10 * 1024 * 1024

        /** The longer side a picture is written with where it has to be written anew. */
        private const val MAX_PIXELS = 3000

        private val TYPES = setOf("image/png", "image/jpeg", "image/gif")

        /**
         * Reads the picture at [uri]. One of a type the page does not take, too large for it, or
         * turned by its camera is written anew. Throws where there is no picture.
         */
        fun read(context: Context, uri: Uri): InsertedPicture {
            val bytes =
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IOException("cannot open $uri")

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                throw IOException("no picture: $uri")
            }

            val degrees = degreesOf(bytes)
            if (degrees == 0 && bytes.size <= MAX_BYTES && bounds.outMimeType in TYPES) {
                return InsertedPicture(bytes, bounds.outMimeType)
            }

            return rewrite(bytes, bounds, degrees)
        }

        private fun rewrite(
            bytes: ByteArray,
            bounds: BitmapFactory.Options,
            degrees: Int,
        ): InsertedPicture {
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_PIXELS) sample *= 2

            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded =
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    ?: throw IOException("the picture cannot be decoded")
            val turn = Matrix().apply { postRotate(degrees.toFloat()) }
            val bitmap =
                Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, turn, true)

            val png = bitmap.hasAlpha()
            val written = ByteArrayOutputStream()
            bitmap.compress(
                if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG,
                90,
                written,
            )
            if (written.size() > MAX_BYTES) {
                throw IOException("the picture is too large")
            }

            return InsertedPicture(
                written.toByteArray(),
                if (png) "image/png" else "image/jpeg",
            )
        }

        private fun degreesOf(bytes: ByteArray): Int =
            try {
                when (
                    ExifInterface(bytes.inputStream())
                        .getAttributeInt(ExifInterface.TAG_ORIENTATION, 0)
                ) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } catch (e: IOException) {
                0
            }
    }
}
