package app.opendocument.droid.nonfree

import android.app.Activity
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.edit
import app.opendocument.droid.R
import app.opendocument.droid.settings.AppPreferences

/**
 * The app's own ad for Pro, in the slot of a banner. It carries one of three texts; which one comes
 * next is on disk, as this object is rebuilt on every cold start - as OpenDocument.ios keeps it in
 * its own defaults.
 */
class HouseAd(
    private val activity: Activity,
    container: ViewGroup,
    private val analyticsManager: AnalyticsManager,
    private val crashManager: CrashManager,
    onTapped: () -> Unit,
) {

    val view: View = activity.layoutInflater.inflate(R.layout.house_ad, container, false)

    private val variant = AppPreferences.of(activity).getInt(PREF_INDEX, 0) % TEXTS.size

    /** The slot's width, for the breadcrumb left when shown. */
    private var width = 0

    init {
        view.setOnClickListener {
            analyticsManager.report("house_ad_tapped")

            onTapped()
        }
    }

    /**
     * Fits the ad to the slot the banner comes in: parts drop out as it narrows, the subline first
     * and then the icon. Neither line wraps, so a translation cannot break the height. Runs again
     * on every width change, on the one view - the text it carries does not change under a reader
     * who is already looking at it.
     */
    fun layOut(width: Int, heightPixels: Int) {
        val text = TEXTS[variant]

        this.width = width

        view.layoutParams =
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, heightPixels)

        // the 90dp slot, which only tablets get
        val wide = width >= WIDE_WIDTH

        val icon = view.findViewById<ImageView>(R.id.house_ad_icon)
        if (width < ICON_WIDTH) {
            icon.visibility = View.GONE
        } else {
            icon.visibility = View.VISIBLE

            val size = dp(if (wide) 58 else 34)
            icon.layoutParams.width = size
            icon.layoutParams.height = size
        }

        val headline = view.findViewById<TextView>(R.id.house_ad_headline)
        headline.setText(if (width < SUBLINE_WIDTH) text.shortHeadline else text.headline)
        headline.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (wide) 17f else 13f)

        val subline = view.findViewById<TextView>(R.id.house_ad_subline)
        if (width < SUBLINE_WIDTH) {
            subline.visibility = View.GONE
        } else {
            subline.visibility = View.VISIBLE

            subline.setText(if (wide) text.wideSubline else text.subline)
            subline.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (wide) 13f else 11f)
        }

        val cta = view.findViewById<TextView>(R.id.house_ad_cta)
        cta.setText(text.cta)
        if (wide) {
            cta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            cta.setPadding(dp(16), dp(8), dp(16), dp(8))
        }
    }

    /**
     * Counts one showing. The rotation only moves here, so a session that never needs the ad does
     * not walk through all three texts.
     */
    fun onShown() {
        crashManager.log("house ad $variant at ${width}dp")

        AppPreferences.of(activity).edit { putInt(PREF_INDEX, (variant + 1) % TEXTS.size) }

        analyticsManager.report("house_ad_shown")
    }

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()

    private class Text(
        val headline: Int,
        val shortHeadline: Int,
        val subline: Int,
        val wideSubline: Int,
        val cta: Int,
    )

    private companion object {
        const val PREF_INDEX = "house_ad_index"

        // the slot widths, in dp, at which the house ad loses a part
        const val WIDE_WIDTH = 700
        const val SUBLINE_WIDTH = 360
        const val ICON_WIDTH = 300

        // three angles at the same offer, one per banner that did not fill
        val TEXTS =
            listOf(
                Text(
                    R.string.house_ad_support_headline,
                    R.string.house_ad_support_headline_short,
                    R.string.house_ad_support_subline,
                    R.string.house_ad_support_subline_wide,
                    R.string.house_ad_cta_go_pro,
                ),
                Text(
                    R.string.house_ad_ad_free_headline,
                    R.string.house_ad_ad_free_headline,
                    R.string.house_ad_ad_free_subline,
                    R.string.house_ad_ad_free_subline_wide,
                    R.string.house_ad_cta_get_pro,
                ),
                Text(
                    R.string.house_ad_open_source_headline,
                    R.string.house_ad_open_source_headline_short,
                    R.string.house_ad_open_source_subline,
                    R.string.house_ad_open_source_subline_wide,
                    R.string.house_ad_cta_go_pro,
                ),
            )
    }
}
