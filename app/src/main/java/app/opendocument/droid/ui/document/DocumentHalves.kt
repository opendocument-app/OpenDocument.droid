package app.opendocument.droid.ui.document

import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import app.opendocument.droid.R
import app.opendocument.droid.document.DocumentLoader
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.widget.DocumentHalf

/** The fragments that show documents: one, or two side by side in halves of the window. */
class DocumentHalves(private val activity: FragmentActivity) {

    /**
     * The document the bar, the buttons and the keys act on: side by side, the one last touched.
     */
    var focused: DocumentFragment? = null

    val all: List<DocumentFragment>
        get() = VIEWS.keys.mapNotNull { find(it) }

    /** The document in the other half, or null where there is one half. */
    val other: DocumentFragment?
        get() = all.firstOrNull { it !== focused }

    /** The open documents on this screen. */
    val shownIds: List<String>
        get() = all.mapNotNull { it.openId }

    fun isFocused(fragment: DocumentFragment): Boolean = focused == null || focused === fragment

    /** Focuses the half with [tag], or whichever there is. */
    fun findFocused(tag: String?) {
        focused = all.firstOrNull { it.tag == tag } ?: all.firstOrNull()
    }

    /** Each half has a loader, and a server, of its own. */
    fun loaderOf(fragment: DocumentFragment): DocumentLoader {
        val provider = ViewModelProvider(activity)

        return if (fragment.tag == SECOND_TAG) provider[SECOND_TAG, DocumentLoader::class.java]
        else provider[DocumentLoader::class.java]
    }

    fun setTouchListener(onTouched: (DocumentFragment) -> Unit) {
        for (tag in VIEWS.keys) {
            viewOf<DocumentHalf>(tag).onTouched = { find(tag)?.let(onTouched) }
        }
    }

    /** Puts up a half that is free. */
    fun add(): DocumentFragment {
        val tag = VIEWS.keys.first { find(it) == null }
        val fragment = DocumentFragment()
        activity.supportFragmentManager
            .beginTransaction()
            .replace(VIEWS.getValue(tag), fragment, tag)
            // the window may be in the background once another one has handed the document over
            .commitNowAllowingStateLoss()

        return fragment
    }

    fun remove(fragment: DocumentFragment) {
        activity.supportFragmentManager
            .beginTransaction()
            .remove(fragment)
            // the window may be in the background, where another one took the document over
            .commitNowAllowingStateLoss()
        if (focused === fragment) {
            focused = null
        }
    }

    /** Lays them out: a half without a document leaves its room to the other. */
    fun layOut() {
        val isSplit = other != null
        for (tag in VIEWS.keys) {
            val fragment = find(tag)
            val half = viewOf<ViewGroup>(tag)
            half.visibility = if (fragment == null) View.GONE else View.VISIBLE
            half.getChildAt(0).visibility =
                if (isSplit && fragment === focused) View.VISIBLE else View.GONE
        }
        activity.findViewById<View>(R.id.document_halves_divider).visibility =
            if (isSplit) View.VISIBLE else View.GONE
    }

    private fun find(tag: String) =
        activity.supportFragmentManager.findFragmentByTag(tag) as DocumentFragment?

    private fun <T : View> viewOf(tag: String): T = activity.findViewById(VIEWS.getValue(tag))

    private companion object {
        const val FIRST_TAG = "document_fragment"
        const val SECOND_TAG = "second_document_fragment"

        /** The view each is in, from the start side. */
        val VIEWS =
            mapOf(FIRST_TAG to R.id.document_half_first, SECOND_TAG to R.id.document_half_second)
    }
}
