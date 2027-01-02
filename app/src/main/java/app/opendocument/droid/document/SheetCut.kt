package app.opendocument.droid.document

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/**
 * How much of a sheet the markup carries against how much was written - odrcore's own
 * `HtmlView.sheetCut()`, and only present where [SpreadsheetBudget] cut the sheet.
 */
@Parcelize
class SheetCut(
    val contentRows: Int,
    val contentColumns: Int,
    val renderedRows: Int,
    val renderedColumns: Int,
) : Parcelable {

    val rowsWereCut: Boolean
        get() = renderedRows < contentRows

    val columnsWereCut: Boolean
        get() = renderedColumns < contentColumns
}
