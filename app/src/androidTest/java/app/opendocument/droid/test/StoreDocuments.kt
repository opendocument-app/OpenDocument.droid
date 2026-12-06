package app.opendocument.droid.test

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.droid.background.RecentDocumentList
import app.opendocument.droid.background.RecentDocumentsUtil
import java.io.File
import java.io.FileOutputStream
import org.json.JSONObject

/**
 * The folder the store pictures and the promo video open: the samples from
 * `scripts/make-screenshot-documents.py`, laid out on the device and listed as recently opened.
 */
internal object StoreDocuments {

    /**
     * Copies this language's samples out of the test apk and onto the device, under the names the
     * folder should read as.
     *
     * Into the app's own cache directory, so they are reachable through the app's own
     * `FileProvider` and need no storage access grant - which is also why the recently opened list
     * below is one the app can really open. Seeding it with uris nobody holds a grant for would
     * photograph a list that does nothing when tapped.
     */
    fun layOut(language: String, titles: JSONObject): Map<String, Uri> {
        val folder = File(context.cacheDir, "screenshots")
        folder.deleteRecursively()
        folder.mkdirs()

        val laid = LinkedHashMap<String, Uri>()
        for ((name, source) in SAMPLES) {
            val extension = EXTENSIONS.getValue(source)
            val title = titles.optString(name).ifEmpty { name }

            val file = File(folder, "$title.$extension")
            FileOutputStream(file).use { out ->
                out.write(asset("screenshots/sample-$source-$language.$extension"))
            }

            laid[name] =
                FileProvider.getUriForFile(context, context.packageName + ".provider", file)
        }

        return laid
    }

    /**
     * Writes the recently opened list, newest first and spread over the last few days.
     *
     * `restoreRecentDocument` rather than `addRecentDocument`, because only the former takes the
     * time the entry was opened at: added, all of them would carry this second and the column
     * beside them would read "0 minutes ago" twenty-seven times over.
     */
    fun fill(folder: Map<String, Uri>) {
        File(context.filesDir, "recent_documents.json").delete()

        val now = System.currentTimeMillis()
        folder.values.forEachIndexed { index, uri ->
            // from one step back rather than from now: the newest entry would otherwise be
            // "0 minutes ago", which is the app being opened for the picture rather than a list
            // somebody has been using
            val opened = now - OPENED_APART_MS * (index + 1)
            val name = File(uri.path.orEmpty()).name

            RecentDocumentsUtil.restoreRecentDocument(
                context,
                RecentDocumentList.Entry(name, uri.toString(), opened),
                index,
            )
        }
    }

    private fun asset(name: String): ByteArray =
        InstrumentationRegistry.getInstrumentation().context.assets.open(name).use {
            it.readBytes()
        }

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    /**
     * The folder, in the order the landing screen should list it: the nine documents the
     * screenshots open, and then the rest, so it reads as a folder somebody keeps things in rather
     * than as a set of samples. Each of the rest is a copy of one of the nine under a name of its
     * own, and none of them is ever opened.
     */
    private val SAMPLES =
        linkedMapOf(
            "text" to "text",
            "sheet" to "sheet",
            "slides" to "slides",
            "word" to "word",
            "cells" to "cells",
            "deck" to "deck",
            "paper" to "paper",
            "rows" to "rows",
            "notes" to "notes",
            "meeting" to "text",
            "letter" to "text",
            "travel" to "text",
            "reading" to "text",
            "household" to "sheet",
            "hours" to "sheet",
            "stocktake" to "sheet",
            "kickoff" to "slides",
            "course" to "slides",
            "lease" to "word",
            "resume" to "word",
            "application" to "word",
            "expenses" to "cells",
            "inventory" to "cells",
            "review" to "deck",
            "ticket" to "paper",
            "warranty" to "paper",
            "manual" to "paper",
        )

    private val EXTENSIONS =
        mapOf(
            "text" to "odt",
            "sheet" to "ods",
            "slides" to "odp",
            "word" to "docx",
            "cells" to "xlsx",
            "deck" to "pptx",
            "paper" to "pdf",
            "rows" to "csv",
            "notes" to "txt",
        )

    // spread over the last few days, newest first, so the times beside the rows read like a
    // list somebody has been using
    private const val OPENED_APART_MS = 2 * 60 * 60 * 1000L
}
