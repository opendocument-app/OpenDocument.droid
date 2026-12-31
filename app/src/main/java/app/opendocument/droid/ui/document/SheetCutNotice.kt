package app.opendocument.droid.ui.document

import android.app.Activity
import app.opendocument.droid.R
import app.opendocument.droid.document.LoadedDocument
import app.opendocument.droid.document.SheetCut
import app.opendocument.droid.ui.SnackbarHelper
import java.text.NumberFormat

/** Says what a sheet leaves out, where the WebView could not hold all of it. */
class SheetCutNotice(private val activity: Activity) {

    /**
     * Whether the bar on show is this one, so moving to a whole sheet takes it down and leaves any
     * other alone.
     */
    private var isReported = false

    /**
     * Names what the sheet on screen leaves out. Nothing is offered beyond the numbers: the budget
     * is what the WebView can hold, not a preference.
     */
    fun report(document: LoadedDocument, part: Int) {
        val cut = document.partCuts.getOrNull(part)

        if (cut == null) {
            if (isReported) {
                isReported = false

                SnackbarHelper.dismiss(activity)
            }

            return
        }

        SnackbarHelper.show(
            activity,
            describe(cut),
        )

        isReported = true
    }

    private fun describe(cut: SheetCut): String {
        val numbers = NumberFormat.getIntegerInstance()

        return when {
            cut.rowsWereCut && cut.columnsWereCut ->
                activity.getString(
                    R.string.toast_hint_sheet_cut_rows_and_columns,
                    numbers.format(cut.renderedRows),
                    numbers.format(cut.contentRows),
                    numbers.format(cut.renderedColumns),
                    numbers.format(cut.contentColumns),
                )
            cut.columnsWereCut ->
                activity.getString(
                    R.string.toast_hint_sheet_cut_columns,
                    numbers.format(cut.renderedColumns),
                    numbers.format(cut.contentColumns),
                )
            else ->
                activity.getString(
                    R.string.toast_hint_sheet_cut_rows,
                    numbers.format(cut.renderedRows),
                    numbers.format(cut.contentRows),
                )
        }
    }
}
