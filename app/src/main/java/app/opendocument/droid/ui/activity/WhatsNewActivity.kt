package app.opendocument.droid.ui.activity

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.annotation.LayoutRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import app.opendocument.droid.R
import app.opendocument.droid.background.NightModeSetting
import app.opendocument.droid.background.ReviewInvitation
import app.opendocument.droid.background.WhatsNew
import app.opendocument.droid.nonfree.Features
import com.google.android.material.R as MaterialR
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors

/**
 * The pages after an update: one change each, Next in the same place on every page, and Done on the
 * last. No close and no skip; back goes a page back, and on the first page leaves the app. Foss
 * ends on a tip page. Asked for, from Settings or the hint over a document, the same pages come
 * with a back arrow.
 */
class WhatsNewActivity : AppCompatActivity() {

    private class Page(
        @param:StringRes val title: Int,
        @param:StringRes val body: Int,
        @param:LayoutRes val art: Int,
    )

    private val onRequest by lazy { intent.getBooleanExtra(EXTRA_ON_REQUEST, false) }

    // foss has no store billing, and its support row already opens the sponsors
    private val pageCount = CHANGES.size + if (Features.onPlay) 0 else 1

    private var page = 0

    private lateinit var art: FrameLayout
    private lateinit var title: TextView
    private lateinit var body: TextView
    private lateinit var tips: View
    private lateinit var dots: LinearLayout
    private lateinit var next: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        delegate.localNightMode = NightModeSetting.mode(this)

        super.onCreate(savedInstanceState)

        setContentView(R.layout.activity_whats_new)

        // the page's own surface is under the status bar, below Android 15 too
        WindowCompat.getInsetsController(window, window.decorView).apply {
            val light = resources.getBoolean(R.bool.window_light_system_bars)
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }

        val root = findViewById<View>(R.id.whats_new_root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        if (onRequest) {
            findViewById<View>(R.id.whats_new_label).visibility = View.GONE
            findViewById<MaterialToolbar>(R.id.whats_new_toolbar).apply {
                visibility = View.VISIBLE
                setNavigationOnClickListener { finish() }
            }
        }

        art = findViewById(R.id.whats_new_art)
        title = findViewById(R.id.whats_new_title)
        body = findViewById(R.id.whats_new_body)
        tips = findViewById(R.id.whats_new_tips)
        dots = findViewById(R.id.whats_new_dots)
        next = findViewById(R.id.whats_new_next)

        addAmounts()
        // the free way to help, beside the tip
        findViewById<View>(R.id.whats_new_star).setOnClickListener {
            ReviewInvitation.stopAsking(this)
            open(Uri.parse(REPOSITORY))
            done()
        }
        repeat(pageCount) {
            dots.addView(
                ImageView(this).apply {
                    setImageResource(R.drawable.bg_whats_new_dot)
                    setPadding(0, 0, dp(8), 0)
                }
            )
        }

        next.setOnClickListener {
            if (page < pageCount - 1) {
                show(page + 1)
            } else {
                done()
            }
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    when {
                        page > 0 -> show(page - 1)
                        onRequest -> finish()
                        // not seen: the pages come back at the next launch from the icon
                        else -> finishAffinity()
                    }
                }
            },
        )

        show(savedInstanceState?.getInt(STATE_PAGE) ?: 0)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_PAGE, page)
    }

    private fun show(index: Int) {
        page = index.coerceIn(0, pageCount - 1)
        val change = CHANGES.getOrNull(page)

        art.removeAllViews()
        if (change != null) {
            layoutInflater.inflate(change.art, art, true)
            title.setText(change.title)
            body.setText(change.body)
        } else {
            art.addView(
                ImageView(this).apply {
                    setImageResource(R.drawable.whats_new_art_tip)
                    setPadding(dp(16), dp(16), dp(16), dp(16))
                }
            )
            title.setText(R.string.whats_new_tip_title)
            body.setText(R.string.whats_new_tip_body)
        }
        tips.visibility = if (change == null) View.VISIBLE else View.GONE

        val on = MaterialColors.getColor(dots, androidx.appcompat.R.attr.colorPrimary)
        val off = MaterialColors.getColor(dots, MaterialR.attr.colorOutlineVariant)
        for (i in 0 until dots.childCount) {
            (dots.getChildAt(i) as ImageView).imageTintList =
                ColorStateList.valueOf(if (i == page) on else off)
        }
        dots.contentDescription = getString(R.string.whats_new_page, page + 1, pageCount)

        next.setText(
            if (page == pageCount - 1) R.string.whats_new_done else R.string.whats_new_next
        )

        // a screen reader starts the new page at its title
        title.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
    }

    /** One button per one-time tier; any of them counts as seen, as Done does. */
    private fun addAmounts() {
        val amounts = findViewById<LinearLayout>(R.id.whats_new_amounts)
        TIERS.forEachIndexed { index, (amount, tier) ->
            val button =
                MaterialButton(this, null, MaterialR.attr.materialButtonTonalStyle).apply {
                    text = amount
                    setOnClickListener {
                        open(Uri.parse("$SPONSOR_TIER$tier"))
                        done()
                    }
                }
            amounts.addView(
                button,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (index > 0) marginStart = dp(8)
                },
            )
        }
    }

    private fun done() {
        WhatsNew.markSeen(this)
        finish()
    }

    private fun open(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
            // no browser: the pages close all the same
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val EXTRA_ON_REQUEST = "on_request"
        private const val STATE_PAGE = "page"

        private const val REPOSITORY = "https://github.com/opendocument-app/OpenDocument.droid"

        private const val SPONSOR_TIER =
            "https://github.com/sponsors/opendocument-app/sponsorships?tier_id="

        /** The one-time tiers on GitHub Sponsors, smallest first. */
        private val TIERS = listOf("$5" to 649364, "$15" to 649365, "$50" to 649366)

        /** This release's changes, one page each. Written per release, with [WhatsNew.NUMBER]. */
        private val CHANGES =
            listOf(
                Page(
                    R.string.whats_new_tools_title,
                    R.string.whats_new_tools_body,
                    R.layout.whats_new_art_tools,
                ),
                Page(
                    R.string.whats_new_new_title,
                    R.string.whats_new_new_body,
                    R.layout.whats_new_art_new,
                ),
                Page(
                    R.string.whats_new_home_title,
                    R.string.whats_new_home_body,
                    R.layout.whats_new_art_home,
                ),
            )

        fun intent(context: Context, onRequest: Boolean): Intent =
            Intent(context, WhatsNewActivity::class.java).putExtra(EXTRA_ON_REQUEST, onRequest)
    }
}
