package app.opendocument.droid.background

import android.content.Context
import android.util.AtomicFile
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import org.json.JSONArray
import org.json.JSONObject

internal fun JSONObject.stringOrNull(name: String): String? =
    if (isNull(name)) null else getString(name)

/** Reads and replaces lists of JSON objects in app-private storage. */
internal object JsonFileStore {

    /** Parses entries in file order. Missing or malformed files return an empty list. */
    fun <T> read(context: Context, filename: String, parse: (JSONObject) -> T?): List<T> {
        val jsonArray =
            try {
                file(context, filename).openRead().use { input ->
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

    /** Replaces [filename] with [entries], or leaves it as it was where that fails. */
    fun <T> write(
        context: Context,
        filename: String,
        entries: List<T>,
        serialize: (T) -> JSONObject,
    ) {
        val jsonArray = JSONArray()
        for (entry in entries) {
            jsonArray.put(serialize(entry))
        }

        val file = file(context, filename)
        val output = file.startWrite()
        try {
            output.write(jsonArray.toString().toByteArray())
            file.finishWrite(output)
        } catch (e: Throwable) {
            file.failWrite(output)
            throw e
        }
    }

    private fun file(context: Context, filename: String) =
        AtomicFile(context.getFileStreamPath(filename))
}
