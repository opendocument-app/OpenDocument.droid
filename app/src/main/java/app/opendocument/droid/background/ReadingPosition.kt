package app.opendocument.droid.background

/**
 * Where the reader was: a tab, and in it the [place] `odr.getPosition()` answered, as json. Null is
 * the top. A text names its place by its text, so it survives another layout or text size.
 */
data class ReadingPosition(val tab: Int, val place: String?) {

    /** The 0-based page of [place], or null in a text. */
    val page: Int?
        get() = place?.let { PAGE.find(it) }?.groupValues?.get(1)?.toIntOrNull()

    companion object {

        private val PAGE = Regex("\"page\"\\s*:\\s*(\\d+)")

        /** The top of the 0-based [page]. */
        fun atPage(tab: Int, page: Int?): ReadingPosition =
            ReadingPosition(tab, page?.let { "{\"page\":$it}" })

        /** [url] opening at the 0-based [page], in the core's own `#page=N`. */
        fun urlAt(url: String, page: Int?): String =
            if (page == null) url else url.substringBefore('#') + "#page=" + (page + 1)
    }
}
