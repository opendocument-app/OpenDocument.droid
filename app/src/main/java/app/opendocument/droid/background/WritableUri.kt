package app.opendocument.droid.background

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.DocumentsContract

/** Whether edits can be saved back to the document they were made in. */
object WritableUri {

    fun canWrite(context: Context, uri: Uri): Boolean {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) {
            return false
        }

        // our own cache copies stand in for a document that is somewhere else
        val authority = uri.authority ?: return false
        val owner = context.packageManager.resolveContentProvider(authority, 0)?.packageName
        if (owner == context.packageName) {
            return false
        }

        val granted =
            context.checkUriPermission(
                uri,
                Process.myPid(),
                Process.myUid(),
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        if (granted != PackageManager.PERMISSION_GRANTED) {
            return false
        }

        // a picker grants write for every document, also those the provider keeps read-only
        if (DocumentsContract.isDocumentUri(context, uri)) {
            return supportsWrite(context, uri)
        }

        return true
    }

    private fun supportsWrite(context: Context, uri: Uri): Boolean =
        try {
            context.contentResolver
                .query(uri, arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)
                ?.use { cursor ->
                    cursor.moveToFirst() &&
                        cursor.getInt(0) and DocumentsContract.Document.FLAG_SUPPORTS_WRITE != 0
                } ?: false
        } catch (e: Exception) {
            false
        }
}
