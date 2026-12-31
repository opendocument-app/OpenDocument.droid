package app.opendocument.droid.ui.widget

import android.content.Context
import android.graphics.Color
import app.opendocument.droid.R
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/** The functions of `res/raw/page.js`, and how values go to a page and come back. */
class PageScript(context: Context) {

    private val functions by lazy {
        context.resources.openRawResource(R.raw.page).bufferedReader().use { it.readText() }
    }

    /** The script that calls [function] and answers what it returns. */
    fun call(function: String, vararg arguments: Any?): String {
        val list = arguments.joinToString { literal(it) }

        return "(function () {\n$functions\nreturn $function($list);\n})()"
    }

    companion object {

        fun literal(value: Any?): String =
            when (value) {
                null -> "null"
                is String -> JSONObject.quote(value)
                else -> value.toString()
            }

        /** A string the page answered with, which arrives as a json literal. */
        fun string(answer: String?): String? = parse(answer) as? String

        fun json(answer: String?): JSONObject? = parse(answer) as? JSONObject

        fun strings(answer: String?): List<String> = strings(parse(answer) as? JSONArray)

        fun strings(array: JSONArray?): List<String> =
            (0 until (array?.length() ?: 0)).map { array!!.optString(it) }

        /** [color] as the page's annotations take one: red, green and blue from 0 to 1. */
        fun rgb(color: Int): JSONArray =
            JSONArray()
                .put(Color.red(color) / 255.0)
                .put(Color.green(color) / 255.0)
                .put(Color.blue(color) / 255.0)

        private fun parse(answer: String?): Any? =
            try {
                JSONTokener(answer ?: "null").nextValue()
            } catch (e: JSONException) {
                null
            }
    }
}
