package app.opendocument.droid.ui.widget

import android.content.Context

/** A window or a document this wide shows what a tablet does: words in the bar, tabs. */
const val WIDE_DP = 600

/** Material's opacity of disabled content. */
const val DISABLED_ALPHA = 0.38f

/** Of what the pass unlocks, which can still be tapped. */
const val LOCKED_ALPHA = 0.45f

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
