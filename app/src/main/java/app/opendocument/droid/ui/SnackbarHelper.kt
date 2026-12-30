package app.opendocument.droid.ui

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.R
import com.google.android.material.color.MaterialColors
import com.google.android.material.snackbar.Snackbar

object SnackbarHelper {

    /**
     * Current snackbar, cleared on dismissal to release its activity. Dismiss when switching
     * documents.
     */
    private var current: Snackbar? = null

    /** Whether a bar is up or about to be. Read on the main thread. */
    fun isShowing(): Boolean = current?.isShownOrQueued == true

    /** Takes down whatever is up, if anything. Safe to call when nothing is. */
    fun dismiss(activity: Activity) {
        activity.runOnUiThread {
            current?.dismiss()
            current = null
        }
    }

    fun show(
        activity: Activity,
        resId: Int,
        callback: Runnable?,
        isIndefinite: Boolean,
        isError: Boolean,
    ) {
        show(
            activity,
            activity.getString(android.R.string.ok),
            activity.getString(resId),
            callback,
            isIndefinite,
            isError,
        )
    }

    /** Same, with a button that says something other than "OK" - "undo", typically. */
    fun show(
        activity: Activity,
        resId: Int,
        buttonResId: Int,
        callback: Runnable?,
        isIndefinite: Boolean,
        isError: Boolean,
    ) {
        show(
            activity,
            activity.getString(buttonResId),
            activity.getString(resId),
            callback,
            isIndefinite,
            isError,
        )
    }

    /** Same, where the message carries numbers and is built rather than looked up. */
    fun show(
        activity: Activity,
        message: String,
        callback: Runnable?,
        isIndefinite: Boolean,
        isError: Boolean,
    ) {
        show(
            activity,
            activity.getString(android.R.string.ok),
            message,
            callback,
            isIndefinite,
            isError,
        )
    }

    /** Same, with a message and a button that are both built. */
    fun show(
        activity: Activity,
        buttonText: String,
        message: String,
        callback: Runnable?,
        isIndefinite: Boolean,
        isError: Boolean,
    ) {
        activity.runOnUiThread {
            val duration = if (isIndefinite) Snackbar.LENGTH_INDEFINITE else 20000

            val content = activity.findViewById<View>(android.R.id.content)
            val snackbar = Snackbar.make(content, message, duration)

            liftAboveBottomBars(snackbar, content)

            // material stops at two lines, which the longer messages overflow once translated
            snackbar.setTextMaxLines(5)

            if (callback != null) {
                snackbar.setAction(buttonText) {
                    callback.run()

                    snackbar.dismiss()
                }
            }

            if (isError) {
                val context = snackbar.view.context
                // not the view's background color, which material tints with its own
                snackbar.setBackgroundTint(
                    MaterialColors.getColor(context, R.attr.colorErrorContainer, 0)
                )
                snackbar.setTextColor(
                    MaterialColors.getColor(context, R.attr.colorOnErrorContainer, 0)
                )
                snackbar.setActionTextColor(
                    MaterialColors.getColor(context, R.attr.colorOnErrorContainer, 0)
                )
            }

            snackbar.view.setOnClickListener { snackbar.dismiss() }

            snackbar.addCallback(
                object : Snackbar.Callback() {
                    override fun onDismissed(dismissed: Snackbar?, event: Int) {
                        // only if it is still the one on show: a bar that replaced this one has
                        // already put itself there, and clearing would drop that instead
                        if (current === dismissed) {
                            current = null
                        }
                    }
                }
            )

            current = snackbar

            snackbar.show()
        }
    }

    /**
     * MainActivity consumes the insets at the decor and leaves the content's bottom unpadded, so
     * Material never sees the navigation bar or the keyboard. Its own gesture inset tops up only
     * what this margin lacks.
     */
    private fun liftAboveBottomBars(snackbar: Snackbar, content: View) {
        val insets = ViewCompat.getRootWindowInsets(content) ?: return
        val bottom =
            insets
                .getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
                .bottom
        val params = snackbar.view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        params.bottomMargin += bottom
        snackbar.view.layoutParams = params
    }
}
