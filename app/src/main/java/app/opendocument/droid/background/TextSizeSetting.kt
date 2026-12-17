package app.opendocument.droid.background

import android.content.Context
import androidx.core.content.edit
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The size text documents are read at, 1 being the size the file states: odrcore's text scale. One
 * size for every text document. Until the reader picks one it follows the phone's font size, at the
 * nearest step. The file keeps its own sizes.
 */
object TextSizeSetting {

    private const val PREF_TEXT_SCALE = "text_scale"

    /** The same ten steps on every platform. */
    val STEPS: List<Float> = listOf(0.75f, 0.85f, 1f, 1.15f, 1.3f, 1.5f, 1.75f, 2f, 2.5f, 3f)

    fun scale(context: Context): Float {
        val preferences = AppPreferences.of(context)
        if (preferences.contains(PREF_TEXT_SCALE)) {
            return nearest(preferences.getFloat(PREF_TEXT_SCALE, 1f))
        }

        return nearest(context.resources.configuration.fontScale)
    }

    fun setScale(context: Context, scale: Float) {
        AppPreferences.of(context).edit { putFloat(PREF_TEXT_SCALE, nearest(scale)) }
    }

    /** The step [by] steps from [scale], held at either end. */
    fun step(scale: Float, by: Int): Float =
        STEPS[(STEPS.indexOf(nearest(scale)) + by).coerceIn(0, STEPS.size - 1)]

    fun nearest(scale: Float): Float = STEPS.minBy { abs(it - scale) }

    fun percent(scale: Float): Int = (scale * 100).roundToInt()
}
