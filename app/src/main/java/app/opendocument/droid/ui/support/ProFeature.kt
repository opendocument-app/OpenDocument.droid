package app.opendocument.droid.ui.support

import androidx.annotation.StringRes
import app.opendocument.droid.R

/** What pro adds, as the reader runs into it. */
enum class ProFeature(@param:StringRes val message: Int) {
    /** Formatting text past the highlighter, and starting or joining a paragraph. */
    FORMATTING(R.string.pro_offer_formatting),

    /** Formatting cells past the fill. */
    SHEET(R.string.pro_offer_sheet),

    /** Marking up a pdf past the highlighter. */
    PDF(R.string.pro_offer_markup),

    /** Formatting a presentation, and adding, deleting or moving its slides. */
    SLIDES(R.string.pro_offer_slides),

    /** A document of one's own from New. */
    NEW_DOCUMENT(R.string.pro_offer_new_document),
}
