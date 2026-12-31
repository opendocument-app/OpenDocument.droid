package app.opendocument.droid.ui.widget

import org.json.JSONObject

/**
 * The style of the selection as the page reported it. A key it left out is one the runs under the
 * selection disagree on, and a null one is a style none of them has.
 */
internal class SelectionStyle(private val json: JSONObject = JSONObject()) {

    /** In points. */
    val size: String?
        get() = json.optString("size").removeSuffix("pt").takeIf { it.isNotEmpty() && has("size") }

    val font: String?
        get() = string("font")

    val align: String?
        get() = string("align")

    /** `super` or `sub`. */
    val position: String?
        get() = string("position")

    /** `ordered` or `unordered`, where the selection is in a list. */
    val list: String?
        get() = string("list")

    /** Whether the list can start over at the selection, and whether it does. */
    val canRestartList: Boolean
        get() = json.has("listStart")

    val restartsList: Boolean
        get() = has("listStart")

    /** The label of the list's items, of those under [key]. */
    fun listLabel(key: String): String? = json.optJSONObject("listLabel")?.optString(key)

    /** The text colour, empty where there are several. */
    val color: String
        get() = json.optString(EditingToolSpecs.TEXT_COLOR)

    fun isOn(property: String): Boolean = json.optBoolean(property, false)

    fun has(key: String): Boolean = !json.isNull(key)

    private fun string(key: String): String? =
        json.optString(key).takeIf { it.isNotEmpty() && has(key) }
}
