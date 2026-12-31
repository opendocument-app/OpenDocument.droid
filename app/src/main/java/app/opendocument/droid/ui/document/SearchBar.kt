package app.opendocument.droid.ui.document

import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.widget.TooltipCompat
import app.opendocument.droid.R
import app.opendocument.droid.ui.widget.PageView

/**
 * Search in a document, in the bar across the bottom: the field, the count, up, down and close.
 * Drives the page's odr.search rather than the WebView's find, which skips what lazy layout keeps
 * off screen. [onEnded] hears that the bar closed, by its × or by [end].
 */
class SearchBar(private val bar: View, private val onEnded: () -> Unit) : PageView.SearchListener {

    private val field: EditText = bar.findViewById(R.id.search_field)
    private val count: TextView = bar.findViewById(R.id.search_count)
    private val previous: View = bar.findViewById(R.id.search_previous)
    private val next: View = bar.findViewById(R.id.search_next)
    private val input = bar.context.getSystemService(InputMethodManager::class.java)

    private var page: PageView? = null

    /** Whether the page was asked about the field's text, so its reports are the field's. */
    private var searching = false

    /** The page's last report on the field's text: null until it answers. */
    private var report: Report? = null

    private data class Report(val count: Int, val current: Int, val complete: Boolean)

    val isOpen: Boolean
        get() = bar.visibility == View.VISIBLE

    init {
        for (button in listOf(previous, next, bar.findViewById(R.id.search_close))) {
            TooltipCompat.setTooltipText(button, button.contentDescription)
        }
        previous.setOnClickListener { step(forward = false) }
        next.setOnClickListener { step(forward = true) }
        bar.findViewById<View>(R.id.search_close).setOnClickListener { end() }

        field.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

                override fun afterTextChanged(s: Editable?) {
                    if (isOpen) searchAll()
                }
            }
        )
        // enter goes to the next match, and the keyboard stays. A hardware key's release is
        // taken too, or the field would pass it on and move the focus away
        field.setOnEditorActionListener { _, action, event ->
            when {
                action == EditorInfo.IME_ACTION_SEARCH -> step(forward = true)
                event?.keyCode != KeyEvent.KEYCODE_ENTER -> return@setOnEditorActionListener false
                event.action == KeyEvent.ACTION_DOWN -> step(forward = true)
            }
            true
        }
    }

    /** Opens the bar over [page] with the keyboard, the field empty. */
    fun start(page: PageView) {
        this.page = page
        page.searchListener = this

        field.text.clear()
        showCount()
        bar.visibility = View.VISIBLE

        field.requestFocus()
        // once the bar is laid out, or the keyboard has nothing to attach to
        field.post { input.showSoftInput(field, 0) }
    }

    /** Takes the marks off the page and closes the bar and the keyboard. */
    fun end() {
        if (!isOpen) {
            return
        }

        input.hideSoftInputFromWindow(field.windowToken, 0)
        field.clearFocus()
        bar.visibility = View.GONE

        page?.let {
            it.searchListener = null
            it.resetSearch()
        }
        page = null
        searching = false
        report = null

        onEnded()
    }

    // the new page has no marks, and the count would be the old one's
    override fun onPageReplaced() {
        end()
    }

    /** Asked before it had run its scripts, the page did not hear of the search. */
    override fun onPageLoaded() {
        if (searching && report == null) searchAll()
    }

    override fun onSearchChanged(count: Int, current: Int, complete: Boolean) {
        // an empty field resets the search, which reports too
        if (!searching) {
            return
        }

        report = Report(count, current, complete)
        showCount()
    }

    private fun searchAll() {
        val page = this.page ?: return
        val text = field.text.toString()

        report = null
        if (text.isEmpty()) {
            searching = false
            page.resetSearch()
        } else {
            searching = true
            page.search(text)
        }
        showCount()
    }

    private fun step(forward: Boolean) {
        val page = this.page ?: return

        if (!searching) {
            searchAll()
        } else if ((report?.count ?: 0) > 0) {
            page.searchNext(field.text.toString(), forward)
        }
    }

    /** "2 of 3", "No match", or nothing while the field is empty or the page has not answered. */
    private fun showCount() {
        val report = this.report.takeIf { searching }
        count.text =
            when {
                report == null -> ""
                report.count == 0 && report.complete ->
                    bar.context.getString(R.string.search_no_match)
                report.current < 0 -> ""
                else ->
                    bar.context.getString(R.string.search_count, report.current + 1, report.count)
            }

        // the arrows dim with nothing to move through
        val movable = report != null && report.count > 0
        previous.isEnabled = movable
        next.isEnabled = movable
        previous.alpha = if (movable) 1f else DIMMED
        next.alpha = if (movable) 1f else DIMMED
    }

    private companion object {
        const val DIMMED = 0.38f
    }
}
