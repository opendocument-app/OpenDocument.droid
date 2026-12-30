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
import androidx.annotation.StringRes
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.fragment.app.Fragment
import app.opendocument.droid.R
import app.opendocument.droid.background.CatchAllSetting
import app.opendocument.droid.background.PaginationSetting
import app.opendocument.droid.background.SignatureStore
import app.opendocument.droid.background.TextSizeSetting
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.ui.widget.SignatureDialog
import app.opendocument.droid.ui.widget.SignaturePad
import app.opendocument.droid.ui.widget.TextSizeStepper
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch

/** The app's settings, behind the home screen's gear: the same groups and rows as on iOS. */
class SettingsFragment : Fragment() {

    private lateinit var rows: LinearLayout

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
        addTextSize()
        addRow(getString(R.string.settings_signature), value = getString(signatureState())) {
            report("settings_signature")
            showSignature()
        }
        addSwitch(
            R.string.landing_catch_all_title,
            R.string.landing_intro_open_all,
            CatchAllSetting.isEnabled(context),
        ) { enabled ->
            CatchAllSetting.setEnabled(context, enabled)
            report(if (enabled) "catch_all_enabled" else "catch_all_disabled")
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
        val trialDays = mainActivity.support.trialDaysLeft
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
                    mainActivity.support.offerSupport()
                }
            mainActivity.support.isOffered ->
                addRow(getString(R.string.menu_support)) {
                    report("settings_support")
                    mainActivity.support.offerSupport()
                }
            // pro's way to give something back, kept out of the way: its users have paid already
            !Features.promotesSupport ->
                addRow(getString(R.string.landing_sponsor)) {
                    report("settings_sponsor")
                    mainActivity.support.openSponsorPage()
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

    /** The reading size, with the reader menu's stepper; the next document opens at it. */
    private fun addTextSize() {
        val context = requireContext()
        val row =
            addRow(
                getString(R.string.settings_text_size),
                body = getString(R.string.settings_text_size_body),
                onClick = null,
            )
                as ViewGroup
        val stepper = layoutInflater.inflate(R.layout.view_text_size_stepper, row, false)
        (stepper.layoutParams as ViewGroup.MarginLayoutParams).marginStart =
            (16 * resources.displayMetrics.density).toInt()
        row.addView(stepper)
        TextSizeStepper.bind(stepper, TextSizeSetting.scale(context)) { scale ->
            report("settings_text_size_" + TextSizeSetting.percent(scale))
            TextSizeSetting.setScale(context, scale)
        }
    }

    @StringRes
    private fun signatureState(): Int {
        val context = requireContext()
        return when {
            SignatureStore.load(context) == null -> R.string.signature_none
            SignatureStore.keep(context) == SignatureStore.Keep.BACKUP ->
                R.string.signature_kept_backup
            else -> R.string.signature_kept_device
        }
    }

    /** The kept signature, where it is kept, and the ways to draw it anew or delete it. */
    private fun showSignature() {
        val context = requireContext()
        val kept = SignatureStore.load(context)
        val density = resources.displayMetrics.density

        val content =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                val padding = (24 * density).toInt()
                setPadding(padding, (8 * density).toInt(), padding, 0)
            }
        val preview =
            SignaturePad(context, null).apply {
                preview = true
                setStrokes(kept)
                if (kept == null) {
                    visibility = View.GONE
                }
            }
        content.addView(
            preview,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (120 * density).toInt(),
            ),
        )
        val keep =
            MaterialButton(
                context,
                null,
                androidx.appcompat.R.attr.borderlessButtonStyle,
            )
        keep.setIconResource(R.drawable.ic_arrow_drop_down)
        keep.iconGravity = MaterialButton.ICON_GRAVITY_END
        fun showKeep() {
            keep.text = getString(SignatureDialog.labelOf(SignatureStore.keep(context)))
            keep.contentDescription = getString(R.string.signature_keep) + ", " + keep.text
        }
        showKeep()
        content.addView(keep)

        val builder =
            MaterialAlertDialogBuilder(context)
                .setTitle(R.string.settings_signature)
                .setView(content)
                .setPositiveButton(R.string.signature_draw_new) { _, _ -> drawSignature() }
                .setNegativeButton(R.string.signature_done, null)
        if (kept == null) {
            builder.setMessage(R.string.signature_none)
        } else {
            builder.setNeutralButton(R.string.signature_delete) { _, _ -> deleteSignature() }
        }
        val dialog = builder.show()

        keep.setOnClickListener {
            SignatureDialog.pickKeep(context, keep, SignatureStore.keep(context)) { picked ->
                val change = {
                    report("settings_signature_keep_" + picked.name.lowercase())
                    SignatureStore.setKeep(context, picked)
                    showKeep()
                    render()
                }
                // keeping it in no file deletes the one kept, so it asks as Delete does
                if (picked == SignatureStore.Keep.DOCUMENT && kept != null) {
                    MaterialAlertDialogBuilder(context)
                        .setMessage(R.string.signature_delete_question)
                        .setPositiveButton(R.string.signature_delete_confirm) { _, _ ->
                            change()
                            dialog.dismiss()
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                } else {
                    change()
                }
            }
        }
    }

    private fun drawSignature() {
        SignatureDialog(requireContext(), R.string.signature_draw_new) { strokes, keep ->
                if (!isAdded) return@SignatureDialog
                report("settings_signature_drawn")
                // only a document can use one that is not kept
                if (keep == SignatureStore.Keep.DOCUMENT) {
                    SignatureStore.setKeep(requireContext(), keep)
                } else {
                    SignatureStore.save(requireContext(), strokes, keep)
                }
                render()
            }
            .show()
    }

    private fun deleteSignature() {
        MaterialAlertDialogBuilder(requireContext())
            .setMessage(R.string.signature_delete_question)
            .setPositiveButton(R.string.signature_delete_confirm) { _, _ ->
                if (!isAdded) return@setPositiveButton
                report("settings_signature_deleted")
                SignatureStore.delete(requireContext())
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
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
                    info.setChecked(
                        if (switch.isChecked) AccessibilityNodeInfoCompat.CHECKED_STATE_TRUE
                        else AccessibilityNodeInfoCompat.CHECKED_STATE_FALSE
                    )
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
