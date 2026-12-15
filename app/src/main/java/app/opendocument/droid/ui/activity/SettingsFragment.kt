package app.opendocument.droid.ui.activity

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.fragment.app.Fragment
import app.opendocument.droid.R
import app.opendocument.droid.background.CatchAllSetting
import app.opendocument.droid.background.PaginationSetting
import app.opendocument.droid.background.UserFonts
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.ui.SnackbarHelper
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch

/** The app's settings, behind the home screen's gear: the same groups and rows as on iOS. */
class SettingsFragment : Fragment() {

    private lateinit var rows: LinearLayout

    private val fontFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
            if (tree != null) {
                importFonts(tree)
            }
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.fragment_settings, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        view.findViewById<MaterialToolbar>(R.id.settings_toolbar).setNavigationOnClickListener {
            parentFragmentManager.popBackStack()
        }

        rows = view.findViewById(R.id.settings_rows)
    }

    override fun onResume() {
        super.onResume()

        // the trial's days and the privacy row change behind this screen
        render()
    }

    /** Re-renders the rows the activity knows about: the trial, support and privacy. */
    fun refresh() {
        if (view != null) {
            render()
        }
    }

    private fun render() {
        val context = requireContext()
        rows.removeAllViews()

        addHeader(R.string.settings_documents)
        addSwitch(
            R.string.landing_pagination_title,
            R.string.landing_pagination_body,
            PaginationSetting.isEnabled(context),
        ) { enabled ->
            PaginationSetting.setEnabled(context, enabled)
            report(if (enabled) "pagination_enabled" else "pagination_disabled")
        }
        addSwitch(
            R.string.landing_catch_all_title,
            R.string.landing_intro_open_all,
            CatchAllSetting.isEnabled(context),
        ) { enabled ->
            CatchAllSetting.setEnabled(context, enabled)
            report(if (enabled) "catch_all_enabled" else "catch_all_disabled")
        }

        val fonts = UserFonts.count(context)
        addRow(
            getString(R.string.settings_fonts),
            body = getString(R.string.settings_fonts_body),
            value = if (fonts > 0) fonts.toString() else null,
        ) {
            if (fonts > 0) offerFontChoices() else chooseFontFolder()
        }

        // the way back into the consent form, which the ump sdk requires while a decision can be
        // withdrawn; shown in the app with ads at all times, as on ios
        if (mainActivity.offersPrivacyOptions()) {
            addHeader(R.string.settings_privacy)
            addRow(getString(R.string.menu_privacy_options)) {
                report("settings_privacy_options")
                mainActivity.showPrivacyOptions()
            }
        }

        addHeader(R.string.settings_about)
        addRow(getString(R.string.whats_new)) {
            report("settings_whats_new")
            mainActivity.showWhatsNew(onRequest = true)
        }
        val trialDays = mainActivity.trialDaysLeft()
        when {
            trialDays != null ->
                addRow(
                    getString(R.string.trial_row),
                    value =
                        resources.getQuantityString(
                            R.plurals.trial_days_left,
                            trialDays,
                            trialDays,
                        ),
                ) {
                    report("settings_support")
                    mainActivity.offerSupport()
                }
            mainActivity.offersSupport() ->
                addRow(getString(R.string.menu_support)) {
                    report("settings_support")
                    mainActivity.offerSupport()
                }
            // pro's way to give something back, kept out of the way: its users have paid already
            !Features.promotesSupport ->
                addRow(getString(R.string.landing_sponsor)) {
                    report("settings_sponsor")
                    mainActivity.openSponsorPage()
                }
        }
        addRow(getString(R.string.settings_help)) {
            report("settings_help")
            open(Intent(Intent.ACTION_VIEW, Uri.parse(WEBSITE)))
        }
        val contact = getString(R.string.support_email)
        addRow(getString(R.string.action_contact), value = contact) {
            report("settings_contact")
            open(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$contact")))
        }
        addRow(getString(R.string.settings_version, versionName()), onClick = null)
    }

    private fun offerFontChoices() {
        val choices =
            arrayOf(
                getString(R.string.settings_fonts_change),
                getString(R.string.settings_fonts_remove),
            )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.settings_fonts)
            .setItems(choices) { _, choice ->
                if (choice == 0) {
                    chooseFontFolder()
                } else {
                    UserFonts.clear(requireContext())
                    report("fonts_removed")
                    refresh()
                }
            }
            .show()
    }

    private fun chooseFontFolder() {
        try {
            fontFolderLauncher.launch(null)
        } catch (e: ActivityNotFoundException) {
            mainActivity.crashManager.log(e)
        }
    }

    private fun importFonts(tree: Uri) {
        val activity = mainActivity
        val context = activity.applicationContext
        Thread {
            val message =
                try {
                    if (UserFonts.import(context, tree) > 0) null else R.string.settings_fonts_none
                } catch (e: Exception) {
                    activity.crashManager.log(e)
                    R.string.settings_fonts_failed
                }
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                activity.analyticsManager.report(
                    if (message == null) "fonts_added" else "fonts_failed"
                )
                message?.let {
                    SnackbarHelper.show(activity, it, null, isIndefinite = false, isError = false)
                }
                refresh()
            }
        }
            .start()
    }

    private fun addHeader(@StringRes title: Int) {
        val header = layoutInflater.inflate(R.layout.item_settings_header, rows, false) as TextView
        header.setText(title)
        rows.addView(header)
    }

    private fun addSwitch(
        @StringRes title: Int,
        @StringRes body: Int,
        checked: Boolean,
        changed: (Boolean) -> Unit,
    ) {
        val row = addRow(getString(title), body = getString(body), onClick = null)
        val switch = row.findViewById<MaterialSwitch>(R.id.settings_row_switch)
        switch.visibility = View.VISIBLE
        switch.isChecked = checked
        switch.setOnCheckedChangeListener { _, isChecked -> changed(isChecked) }
        row.setOnClickListener { switch.toggle() }
        // the row is what a screen reader focuses, so it says on or off
        ViewCompat.setAccessibilityDelegate(
            row,
            object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View,
                    info: AccessibilityNodeInfoCompat,
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Switch::class.java.name
                    info.isCheckable = true
                    info.isChecked = switch.isChecked
                }
            },
        )
    }

    private fun addRow(
        title: String,
        body: String? = null,
        value: String? = null,
        onClick: (() -> Unit)?,
    ): View {
        val row = layoutInflater.inflate(R.layout.item_settings_row, rows, false)
        row.findViewById<TextView>(R.id.settings_row_title).text = title
        row.findViewById<TextView>(R.id.settings_row_body).show(body)
        row.findViewById<TextView>(R.id.settings_row_value).show(value)
        if (onClick != null) {
            row.setOnClickListener { onClick() }
        } else {
            row.isClickable = false
            row.background = null
        }
        rows.addView(row)

        return row
    }

    private fun TextView.show(value: String?) {
        text = value
        visibility = if (value == null) View.GONE else View.VISIBLE
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            mainActivity.crashManager.log(e)
        }
    }

    private fun versionName(): String =
        requireContext().run { packageManager.getPackageInfo(packageName, 0).versionName }.orEmpty()

    private fun report(event: String) {
        mainActivity.analyticsManager.report(event)
    }

    private val mainActivity: MainActivity
        get() = requireActivity() as MainActivity

    companion object {
        const val FRAGMENT_TAG: String = "settings_fragment"

        private const val WEBSITE = "https://opendocument.app"
    }
}
