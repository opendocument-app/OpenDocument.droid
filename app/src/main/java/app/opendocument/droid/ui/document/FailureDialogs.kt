package app.opendocument.droid.ui.document

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.net.toUri
import app.opendocument.droid.R
import app.opendocument.droid.ui.activity.MainActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Why a document did not open, over the landing screen it leaves behind. Its fragment is detached
 * by then, so everything here is the activity's.
 */
class FailureDialogs(private val activity: MainActivity) {

    private val analyticsManager = activity.analyticsManager
    private val crashManager = activity.crashManager

    /**
     * Explains that the app is denied a socket, as GrapheneOS does without the Network permission,
     * and offers the app's settings to grant it.
     */
    fun offerNetworkPermission() {
        analyticsManager.report("network_permission_offer")

        val dialog =
            AlertDialog.Builder(activity)
                .setTitle(R.string.dialog_network_denied_title)
                .setMessage(R.string.dialog_network_denied)
                .setPositiveButton(R.string.dialog_network_denied_settings) { _, _ ->
                    val intent =
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", activity.packageName, null),
                        )

                    activity.startActivity(intent)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        activity.prompts.waitFor(dialog)
    }

    fun offerContact() {
        analyticsManager.report("contact_offer")

        // its own content view rather than setMessage plus the builder's buttons - see
        // dialog_broken_file.xml
        val builder = MaterialAlertDialogBuilder(activity)
        val view = LayoutInflater.from(builder.context).inflate(R.layout.dialog_broken_file, null)

        val dialog = builder.setTitle(R.string.dialog_broken_file_title).setView(view).show()
        activity.prompts.waitFor(dialog)

        view.findViewById<View>(R.id.dialog_broken_file_contact).setOnClickListener {
            contactSupport()

            dialog.dismiss()
        }
        view.findViewById<View>(R.id.dialog_broken_file_ok).setOnClickListener {
            dialog.dismiss()
        }

        // the address is clickable too, through the same guarded launch as the button rather
        // than autoLink - TextView's own mailto handler throws where there is no mail app.
        // a translation that dropped the address just leaves the message as plain text
        val message = view.findViewById<TextView>(R.id.dialog_broken_file_message)
        val address = activity.getString(R.string.support_email)
        val text = SpannableString(message.text)
        val start = text.indexOf(address)
        if (start >= 0) {
            text.setSpan(
                object : ClickableSpan() {
                    override fun onClick(widget: View) {
                        contactSupport()

                        dialog.dismiss()
                    }
                },
                start,
                start + address.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )

            message.text = text
            message.movementMethod = LinkMovementMethod.getInstance()
        }
    }

    private fun contactSupport() {
        val intent =
            Intent(
                Intent.ACTION_SENDTO,
                "mailto:${activity.getString(R.string.support_email)}".toUri(),
            )
        intent.putExtra(Intent.EXTRA_SUBJECT, activity.getString(R.string.app_title))

        try {
            activity.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            // no mail app - the address is in the dialog either way, so say nothing more
            crashManager.log(e)
        }
    }
}
