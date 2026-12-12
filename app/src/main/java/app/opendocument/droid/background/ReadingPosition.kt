package app.opendocument.droid.background

/**
 * Where the reader was: a tab, and in it a page or how far down.
 *
 * [page] is the 0-based page the core's script keeps in the url as `#page=N`. Past the first it is
 * restored instead of [scrollFraction]: a page is still where it was once the pages around it are
 * laid out, and a fraction of a height that is still growing is not.
 */
data class ReadingPosition(val tab: Int, val page: Int?, val scrollFraction: Float) {

    /** The page to open at, or null to scroll to [scrollFraction] instead. */
    val pageToOpen: Int?
        get() = page?.takeIf { it > 0 }

    companion object {

        private val PAGE = Regex("(?:^|&)page=(\\d+)(?:&|$)")

        /** The 0-based page a url's [fragment] names, as the core's `viewport.js` writes it. */
        fun pageOf(fragment: String?): Int? {
            val number = fragment?.let { PAGE.find(it) }?.groupValues?.get(1)?.toIntOrNull()

            return number?.takeIf { it >= 1 }?.minus(1)
        }

        /** [url] opening at [page], in the core's own `#page=N`. */
        fun urlAt(url: String, page: Int?): String =
            if (page == null) url else url.substringBefore('#') + "#page=" + (page + 1)
    }
}
