package app.opendocument.droid.document

import android.os.Parcelable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.parcelize.Parcelize

/** A page in thousandths of an inch, what [android.print.PrintAttributes.MediaSize] measures in. */
@Parcelize
class PageSize(val widthMils: Int, val heightMils: Int) : Parcelable {

    val isLandscape: Boolean
        get() = widthMils > heightMils

    /** The standard paper this page is cut for, or null for a size of its own. */
    fun paper(): Paper? {
        val short = min(widthMils, heightMils)
        val long = max(widthMils, heightMils)
        return Paper.entries.firstOrNull {
            abs(short - it.shortMils) <= it.shortMils * TOLERANCE &&
                abs(long - it.longMils) <= it.longMils * TOLERANCE
        }
    }

    companion object {
        /** Close enough for a rounded A4, too far apart for A4 and Letter. */
        private const val TOLERANCE = 0.02

        /** Null where a side measures nothing. */
        fun ofPoints(width: Double, height: Double): PageSize? {
            val size = PageSize(mils(width), mils(height))
            return size.takeIf { it.widthMils > 0 && it.heightMils > 0 }
        }

        private fun mils(points: Double): Int = (points * 1000 / 72).roundToInt()
    }
}

/** The papers a print service offers by name, portrait. */
enum class Paper(val shortMils: Int, val longMils: Int) {
    ISO_A3(11693, 16535),
    ISO_A4(8268, 11693),
    ISO_A5(5827, 8268),
    NA_LETTER(8500, 11000),
    NA_LEGAL(8500, 14000),
    NA_TABLOID(11000, 17000),
}
