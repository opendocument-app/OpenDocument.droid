package app.opendocument.droid.settings

import android.content.Context
import androidx.core.content.edit
import app.opendocument.droid.files.JsonFileStore
import java.io.File
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

/**
 * The one signature the reader draws, as strokes `[[x0, y0, x1, y1, ...], ...]`, and where it is
 * kept. Android's backup rules are fixed in the app, so the choice is made by the folder: the
 * no-backup folder for this device only, the normal one for its backups too.
 */
object SignatureStore {

    enum class Keep {
        /** Placed, then forgotten: nothing is written. */
        DOCUMENT,
        /** Never copied off the device, nor to a new one. */
        DEVICE,
        /** Taken by Android's backup and by a transfer to a new phone. */
        BACKUP,
    }

    private const val PREF_KEEP = "signature_keep"
    private const val FILENAME = "signature.json"

    fun keep(context: Context): Keep =
        AppPreferences.of(context).getString(PREF_KEEP, null)?.let { name ->
            Keep.entries.firstOrNull { it.name == name }
        } ?: Keep.DEVICE

    /** The kept signature, or null where none is. */
    fun load(context: Context): JSONArray? =
        try {
            fileOf(context, keep(context))
                ?.takeIf { it.isFile }
                ?.readText()
                ?.let {
                    JSONObject(it).getJSONArray("strokes").takeIf { strokes ->
                        strokes.length() > 0
                    }
                }
        } catch (_: Exception) {
            null
        }

    /**
     * Keeps [strokes] as [keep] says, and forgets any copy elsewhere. False where they cannot be
     * written, and all stays as it was.
     */
    fun save(context: Context, strokes: JSONArray, keep: Keep): Boolean {
        val file = fileOf(context, keep)
        if (file != null) {
            try {
                JsonFileStore.write(file, JSONObject().put("strokes", strokes).toString())
            } catch (_: IOException) {
                return false
            }
        }
        forgetElsewhere(context, keep)

        return true
    }

    /** Moves a kept signature to where [keep] keeps it, or deletes it. False as for [save]. */
    fun setKeep(context: Context, keep: Keep): Boolean {
        val kept = load(context)
        if (kept != null) {
            return save(context, kept, keep)
        }
        forgetElsewhere(context, keep)

        return true
    }

    private fun forgetElsewhere(context: Context, keep: Keep) {
        AppPreferences.of(context).edit { putString(PREF_KEEP, keep.name) }
        for (other in Keep.entries) {
            if (other != keep) {
                fileOf(context, other)?.delete()
            }
        }
    }

    /** Forgets the kept signature. Signatures placed in PDFs stay, as part of their files. */
    fun delete(context: Context) {
        for (keep in Keep.entries) {
            fileOf(context, keep)?.delete()
        }
    }

    private fun fileOf(context: Context, keep: Keep): File? =
        when (keep) {
            Keep.DOCUMENT -> null
            Keep.DEVICE -> File(context.noBackupFilesDir, FILENAME)
            Keep.BACKUP -> File(context.filesDir, FILENAME)
        }
}
