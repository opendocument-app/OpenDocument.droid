package app.opendocument.droid.ui

import android.app.Activity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import app.opendocument.core.FileType
import app.opendocument.droid.R
import app.opendocument.droid.background.NewDocument
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup

/** The kinds New makes, in the format its switch is set to, which it keeps. */
class NewDocumentSheet(
    private val activity: Activity,
    private val onChosen: (FileType, Int) -> Unit,
) {

    fun show() {
        val sheet = BottomSheetDialog(activity)
        val content =
            activity.layoutInflater.inflate(R.layout.dialog_new_document, null) as ViewGroup

        var office = NewDocument.office(activity)
        val endings = mutableListOf<Pair<TextView, NewDocument.Kind>>()

        for (kind in NewDocument.KINDS) {
            val row = activity.layoutInflater.inflate(R.layout.item_new_document, content, false)
            row.findViewById<ImageView>(R.id.new_document_icon).setImageResource(kind.icon)
            row.findViewById<TextView>(R.id.new_document_label).setText(kind.label)
            endings += row.findViewById<TextView>(R.id.new_document_ending) to kind
            row.setOnClickListener {
                sheet.dismiss()
                onChosen(kind.type(office), kind.label)
            }

            content.addView(row)
        }

        fun showEndings() {
            for ((ending, kind) in endings) ending.text = NewDocument.endingOf(kind.type(office))
        }
        showEndings()

        val format = content.findViewById<MaterialButtonToggleGroup>(R.id.new_document_format)
        format.addOnButtonCheckedListener { _, id, checked ->
            // the tick says which one is set, not only the shade
            format
                .findViewById<MaterialButton>(id)
                .setIconResource(if (checked) R.drawable.ic_check else 0)
            if (!checked) return@addOnButtonCheckedListener
            office = id == R.id.new_document_office
            NewDocument.setOffice(activity, office)
            showEndings()
        }
        format.check(if (office) R.id.new_document_office else R.id.new_document_opendocument)

        sheet.setContentView(content)
        sheet.show()
    }
}
