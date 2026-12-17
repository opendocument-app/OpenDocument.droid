package app.opendocument.droid.ui.widget

import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDialog
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.opendocument.droid.R
import app.opendocument.droid.background.SignatureStore
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import org.json.JSONArray

/**
 * Draw your signature: the pad as a sheet, and under it where the signature is kept. On a phone the
 * pad takes the whole screen while the phone is turned sideways, or with the button in its corner;
 * the drawing goes along. [done] gets the strokes and the choice of where to keep them.
 */
class SignatureDialog(
    private val context: Context,
    @param:StringRes private val title: Int,
    private val done: (strokes: JSONArray, keep: SignatureStore.Keep) -> Unit,
) {

    private val content: View =
        LayoutInflater.from(context).inflate(R.layout.dialog_signature, null, false)
    private val pad: SignaturePad = content.findViewById(R.id.signature_pad)
    private val fullScreenButton: ImageButton = content.findViewById(R.id.signature_full_screen)
    private val keepButton: MaterialButton = content.findViewById(R.id.signature_keep)
    private val doneButton: View = content.findViewById(R.id.signature_done)

    private var keep = SignatureStore.keep(context)
    private var dialog: Dialog? = null
    private var fullScreen = false

    /** A tablet's sheet is wide enough. */
    private val isPhone = context.resources.configuration.smallestScreenWidthDp < 600

    /** The pad's own padding, which full screen adds the system bars to. */
    private val padding =
        intArrayOf(
            content.paddingLeft,
            content.paddingTop,
            content.paddingRight,
            content.paddingBottom,
        )

    fun show() {
        ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
            val bars =
                if (fullScreen)
                    insets.getInsets(
                        WindowInsetsCompat.Type.systemBars() or
                            WindowInsetsCompat.Type.displayCutout()
                    )
                else Insets.NONE
            view.setPadding(
                padding[0] + bars.left,
                padding[1] + bars.top,
                padding[2] + bars.right,
                padding[3] + bars.bottom,
            )
            insets
        }
        content.findViewById<TextView>(R.id.signature_title).setText(title)
        content.findViewById<View>(R.id.signature_clear).setOnClickListener { pad.clear() }
        content.findViewById<View>(R.id.signature_cancel).setOnClickListener { dismiss() }
        doneButton.setOnClickListener {
            if (!pad.isEmpty) {
                val strokes = pad.strokes()
                dismiss()
                done(strokes, keep)
            }
        }
        doneButton.isEnabled = false
        pad.onChange = { empty -> doneButton.isEnabled = !empty }

        keepButton.setOnClickListener { pickKeep() }
        showKeep()

        fullScreenButton.visibility = if (isPhone) View.VISIBLE else View.GONE
        fullScreenButton.setOnClickListener { present(!fullScreen) }
        pad.onConfigurationChange = { configuration ->
            // after the change is dispatched, which the pad is still part of
            pad.post {
                if (isPhone && dialog != null) {
                    present(configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
                }
            }
        }

        present(
            isPhone &&
                context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE,
            force = true,
        )
    }

    fun dismiss() {
        pad.onConfigurationChange = null
        val shown = dialog
        dialog = null
        shown?.dismiss()
    }

    /** Moves the pad into a sheet, or a dialog over the whole screen, with what is drawn on it. */
    private fun present(fullScreen: Boolean, force: Boolean = false) {
        if (!force && fullScreen == this.fullScreen) {
            return
        }
        this.fullScreen = fullScreen

        // the old window goes without the pad, which is not a cancel
        val old = dialog
        dialog = null
        old?.setOnDismissListener(null)
        old?.dismiss()
        (content.parent as? ViewGroup)?.removeView(content)

        val padParams = pad.layoutParams as LinearLayout.LayoutParams
        if (fullScreen) {
            padParams.height = 0
            padParams.weight = 1f
        } else {
            padParams.height = (PAD_HEIGHT_DP * context.resources.displayMetrics.density).toInt()
            padParams.weight = 0f
        }
        pad.layoutParams = padParams
        fullScreenButton.setImageResource(
            if (fullScreen) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen
        )

        val next =
            if (fullScreen) {
                AppCompatDialog(context, R.style.FullScreenDialog).apply {
                    content.layoutParams =
                        ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                    setContentView(content)
                }
            } else {
                BottomSheetDialog(context).apply {
                    setContentView(content)
                    // a stroke downwards draws, rather than closing the sheet
                    behavior.isDraggable = false
                    behavior.skipCollapsed = true
                    behavior.state = BottomSheetBehavior.STATE_EXPANDED
                }
            }
        next.setOnDismissListener { if (dialog === next) dismiss() }
        dialog = next
        next.show()
    }

    private fun pickKeep() {
        pickKeep(context, keepButton, keep) { picked ->
            keep = picked
            showKeep()
        }
    }

    private fun showKeep() {
        keepButton.text = context.getString(labelOf(keep))
        keepButton.contentDescription =
            context.getString(R.string.signature_keep) + ", " + keepButton.text
    }

    companion object {
        private const val PAD_HEIGHT_DP = 200

        /** The three places a signature can be kept, as a menu at [anchor]. */
        fun pickKeep(
            context: Context,
            anchor: View,
            current: SignatureStore.Keep,
            picked: (SignatureStore.Keep) -> Unit,
        ) {
            val menu = PopupMenu(context, anchor)
            for (choice in SignatureStore.Keep.entries) {
                menu.menu.add(0, choice.ordinal, choice.ordinal, labelOf(choice))
            }
            menu.menu.setGroupCheckable(0, true, true)
            menu.menu.findItem(current.ordinal).isChecked = true
            menu.setOnMenuItemClickListener { item ->
                picked(SignatureStore.Keep.entries[item.itemId])
                true
            }
            menu.show()
        }

        @StringRes
        fun labelOf(keep: SignatureStore.Keep): Int =
            when (keep) {
                SignatureStore.Keep.DOCUMENT -> R.string.signature_keep_document
                SignatureStore.Keep.DEVICE -> R.string.signature_keep_device
                SignatureStore.Keep.BACKUP -> R.string.signature_keep_backup
            }
    }
}
