package app.opendocument.droid.ui.document

import android.app.Activity
import android.content.Intent
import android.net.Uri
import app.opendocument.droid.R
import app.opendocument.droid.document.DocumentLoader
import app.opendocument.droid.document.DocumentRequest
import app.opendocument.droid.document.IdentifiedFile
import app.opendocument.droid.nonfree.AnalyticsConstants
import app.opendocument.droid.nonfree.AnalyticsManager
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.ui.SnackbarHelper

/** Hands a document to another app, to open it there or to send it on. */
class DocumentHandover(
    private val documentLoader: DocumentLoader,
    private val analyticsManager: AnalyticsManager,
    private val crashManager: CrashManager,
) {

    fun openWith(activity: Activity, request: DocumentRequest, file: IdentifiedFile?) =
        open(activity, request, file, share = false)

    fun share(activity: Activity, request: DocumentRequest, file: IdentifiedFile?) =
        open(activity, request, file, share = true)

    /** A bar with the offer to open [request] elsewhere. It outlives the fragment. */
    fun offer(
        activity: Activity,
        request: DocumentRequest,
        file: IdentifiedFile?,
        description: Int,
        isIndefinite: Boolean,
    ) {
        analyticsManager.report(
            "reopen_offer",
            AnalyticsConstants.PARAM_CONTENT_TYPE,
            file?.mimeType,
            AnalyticsConstants.PARAM_CONTENT,
            request.uri,
        )

        SnackbarHelper.show(
            activity,
            description,
            SnackbarHelper.Action { open(activity, request, file, share = false) },
            isIndefinite = isIndefinite,
        )
    }

    private fun open(
        activity: Activity,
        request: DocumentRequest,
        file: IdentifiedFile?,
        share: Boolean,
    ) {
        // nothing was read whole, so there is no copy of ours to hand on
        if (file == null) {
            start(activity, request.uri, null, true, share)

            return
        }

        // having a file is having read it whole: what is handed on is our copy, under a name the
        // receiving app can make sense of
        documentLoader.copyForHandover(file) { handoverUri ->
            // the reopen bar outlives the fragment, and the copy outlives the tap
            if (activity.isFinishing || activity.isDestroyed) {
                return@copyForHandover
            }

            start(activity, handoverUri ?: request.uri, file.mimeType, true, share)
        }
    }

    private fun start(
        activity: Activity,
        reopenUri: Uri,
        fileType: String?,
        grantPermission: Boolean,
        share: Boolean,
    ) {
        val intent = Intent()

        intent.action = if (share) Intent.ACTION_SEND else Intent.ACTION_VIEW

        if (fileType != null) {
            intent.setDataAndType(reopenUri, fileType)
        } else {
            intent.data = reopenUri
        }

        if (share) {
            intent.putExtra(Intent.EXTRA_STREAM, reopenUri)
        }

        if (grantPermission) {
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        val logPrefix = if (share) "share" else "reopen"

        val chooserIntent =
            Intent.createChooser(intent, activity.getString(R.string.reopen_chooser_title))

        try {
            activity.startActivity(chooserIntent)

            analyticsManager.report(
                logPrefix + "_success",
                AnalyticsConstants.PARAM_CONTENT_TYPE,
                fileType,
            )
        } catch (e: Throwable) {
            crashManager.log(e)

            analyticsManager.report(
                logPrefix + "_failed",
                AnalyticsConstants.PARAM_CONTENT_TYPE,
                fileType,
            )

            if (grantPermission) {
                // if we're trying to reopen the originalUri, the provider might decline the request
                start(activity, reopenUri, fileType, false, share)
            }
        }
    }
}
