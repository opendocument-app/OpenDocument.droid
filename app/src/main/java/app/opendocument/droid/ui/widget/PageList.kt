package app.opendocument.droid.ui.widget

import android.view.inputmethod.InputMethodManager
import org.json.JSONArray

/** The pages of a pdf, the slides of a presentation or the sheets of a workbook in [view]. */
class PageList(private val view: PageView, private val script: PageScript) {

    /**
     * A page or slide as it is now. [id] stays with it through edits. [source] is its place in the
     * file, or for a slide in the edited one; null for a blank page. [turn] is not saved yet.
     */
    class Page(val id: Int, val source: Int?, val turn: Int, val ratio: Float)

    /** The pages or slides, the current one, and the unsaved operations of a presentation. */
    fun read(callback: (pages: List<Page>, current: Int, operations: String?) -> Unit) {
        view.ask(script.call("pages")) {
            val answer = PageScript.json(it) ?: return@ask
            val pages = answer.getJSONArray("pages")
            callback(
                (0 until pages.length()).map { index ->
                    val page = pages.getJSONObject(index)
                    Page(
                        page.getInt("id"),
                        page.optInt("source", -1).takeIf { it >= 0 },
                        page.optInt("turn"),
                        page.getDouble("ratio").toFloat(),
                    )
                },
                answer.optInt("current"),
                answer.optString("operations").takeIf { it.isNotEmpty() },
            )
        }
    }

    /** The names of a workbook's sheets, in order, and the one shown. */
    fun readSheets(callback: (names: List<String>, shown: Int) -> Unit) {
        view.ask(script.call("sheets")) {
            val answer = PageScript.json(it)
            val names = PageScript.strings(answer?.optJSONArray("names"))
            if (names.isNotEmpty()) {
                callback(names, answer?.optInt("shown") ?: 0)
            }
        }
    }

    /** Goes to the page or slide at [index], or shows that sheet. */
    fun show(index: Int) {
        view.evaluateJavascript(script.call("showPage", index), null)
    }

    fun insertBlankPage(index: Int) {
        view.evaluateJavascript("odr.annotation.insertPage($index) && odr.setPage($index)", null)
    }

    fun removePage(index: Int) {
        view.evaluateJavascript("odr.annotation.removePage($index)", null)
    }

    /** Turns the page of a pdf by a quarter. */
    fun rotatePage(index: Int) {
        view.evaluateJavascript("odr.annotation.rotatePage($index)", null)
    }

    fun movePage(from: Int, to: Int) {
        view.evaluateJavascript("odr.annotation.movePage($from, $to) && odr.setPage($to)", null)
    }

    /** Adds an empty sheet after the one at [index], and shows it. */
    fun insertSheet(index: Int) {
        view.evaluateJavascript("odr.editing.insertSheet({index: ${index + 1}})", null)
    }

    fun removeSheet(index: Int) {
        view.evaluateJavascript("odr.editing.removeSheet({sheet: $index})", null)
    }

    fun moveSheet(index: Int, to: Int) {
        view.evaluateJavascript("odr.editing.moveSheet({sheet: $index, index: $to})", null)
    }

    fun insertSlide(layout: Int, index: Int) {
        view.evaluateJavascript(
            "odr.editing.insertSlide({layout: $layout, index: $index}) && odr.setPage($index)",
            null,
        )
    }

    fun removeSlide(index: Int) {
        view.evaluateJavascript("odr.editing.removeSlide({page: $index})", null)
    }

    fun moveSlide(from: Int, to: Int) {
        view.evaluateJavascript(
            "odr.editing.moveSlide({page: $from, index: $to}) && odr.setPage($to)",
            null,
        )
    }

    /** The names of the layouts `odr.editing.insertSlide` counts, in its order. */
    fun slideLayouts(callback: (List<String>) -> Unit) {
        view.evaluateJavascript(
            "window.odr && odr.editing && odr.editing.slideLayouts ? odr.editing.slideLayouts() : []"
        ) { result ->
            val names =
                try {
                    val array = JSONArray(result ?: "[]")
                    (0 until array.length()).map { array.optString(it) }
                } catch (_: Exception) {
                    emptyList()
                }
            callback(names)
        }
    }

    /** Inserts a slide of the [layout]-th layout after the current one. */
    fun insertSlide(layout: Int) {
        view.evaluateJavascript(script.call("insertSlideAfterCurrent", layout), null)
    }

    /** Removes the current slide. [callback] gets false where it is the only one, and is left. */
    fun removeSlide(callback: (Boolean) -> Unit) {
        view.evaluateJavascript(script.call("removeCurrentSlide")) {
            callback(PageScript.string(it) != "only")
        }
    }

    /** Moves the current slide [by] places. Nothing past either end. */
    fun moveSlide(by: Int) {
        view.evaluateJavascript(script.call("moveCurrentSlide", by), null)
    }

    /** Puts an empty text box on the current slide, ready to type into. */
    fun insertTextBox() {
        // the caret can be placed before the page has the focus, and then takes no typing
        view.requestFocus()
        view.evaluateJavascript(script.call("insertTextBoxOnCurrentSlide")) {
            if (it == "true") {
                view.context.getSystemService(InputMethodManager::class.java).showSoftInput(view, 0)
            }
        }
    }
}
