package app.opendocument.droid.ui.document

import android.graphics.Bitmap
import android.graphics.Rect
import android.view.PixelCopy
import android.view.View
import android.view.Window
import app.opendocument.droid.document.DocumentLoader
import app.opendocument.droid.document.DocumentThumbnails
import app.opendocument.droid.document.LoadedDocument

/** A page's shape, and how long the page has to settle. */
private const val WIDTH = 3
private const val HEIGHT = 4
private const val DELAY_MILLIS = 1500L

/**
 * The home screen's picture of [document], where the file carries none: its first screen, a moment
 * after it is up. None of a password-protected one.
 */
fun takeThumbnail(
    window: Window,
    page: View,
    document: LoadedDocument,
    isOnScreen: () -> Boolean,
) {
    val request = document.request
    if (!request.persistentUri || request.password != null || !document.readsAsDocument) {
        return
    }

    val context = page.context.applicationContext
    page.postDelayed(
        {
            if (!isOnScreen() || !page.isAttachedToWindow || page.width == 0 || page.height == 0) {
                return@postDelayed
            }

            // a page's shape, from the top of the screen, copied from what the window shows
            val height = minOf(page.height, page.width * HEIGHT / WIDTH)
            val corner = IntArray(2).also { page.getLocationInWindow(it) }
            val bitmap = Bitmap.createBitmap(page.width, height, Bitmap.Config.ARGB_8888)
            // the window can lose its surface between the check and the copy
            try {
                PixelCopy.request(
                    window,
                    Rect(corner[0], corner[1], corner[0] + page.width, corner[1] + height),
                    bitmap,
                    { result ->
                        if (result != PixelCopy.SUCCESS) {
                            return@request
                        }

                        Thread {
                            DocumentThumbnails.storeTaken(
                                context,
                                DocumentLoader.readableUri(request.uri),
                                bitmap,
                            )
                        }
                            .start()
                    },
                    page.handler,
                )
            } catch (e: IllegalArgumentException) {
                // no picture this time; the next open takes one
            }
        },
        DELAY_MILLIS,
    )
}
