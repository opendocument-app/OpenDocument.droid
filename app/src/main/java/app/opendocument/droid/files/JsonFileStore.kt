package app.opendocument.droid.files

import android.util.AtomicFile
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import org.json.JSONArray
import org.json.JSONObject

internal fun JSONObject.stringOrNull(name: String): String? =
    if (isNull(name)) null else getString(name)

/** Reads and replaces JSON in app-private storage. */
internal object JsonFileStore {

    /** Parses entries in file order. Missing or malformed files return an empty list. */
    fun <T> read(file: File, parse: (JSONObject) -> T?): List<T> {
        val jsonArray =
            try {
                AtomicFile(file).openRead().use { input ->
                    BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8)).use { reader ->
                        JSONArray(reader.readText())
                    }
                }
            } catch (e: Exception) {
                return emptyList()
            }

        val entries = ArrayList<T>(jsonArray.length())
        for (i in 0 until jsonArray.length()) {
            val json = jsonArray.optJSONObject(i) ?: continue

            parse(json)?.let { entries.add(it) }
        }

        return entries
    }

    /** Replaces [file] with [entries], or leaves it as it was where that fails. */
    fun write(file: File, entries: List<JSONObject>) = write(file, JSONArray(entries).toString())

    /** Replaces [file] with [json], or leaves it as it was where that fails. */
    fun write(file: File, json: String) {
        val atomic = AtomicFile(file)
        val output = atomic.startWrite()
        try {
            output.write(json.toByteArray())
            atomic.finishWrite(output)
        } catch (e: Throwable) {
            atomic.failWrite(output)
            throw e
        }
    }
}
