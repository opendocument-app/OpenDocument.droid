package app.opendocument.droid.ui.widget

import android.view.View
import android.view.View.MeasureSpec
import androidx.annotation.StringRes
import androidx.appcompat.view.ContextThemeWrapper
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.droid.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The strip on a phone, where the groups are swapped in, with Pro's marks of the free app. */
class EditingToolsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = ContextThemeWrapper(instrumentation.targetContext, R.style.MainTheme)

    @Test
    fun textGroupOpensInTheTrial() = textGroupOpens(locked = false, trialDays = 7, marked = true)

    @Test
    fun textGroupOpensAfterTheTrial() =
        textGroupOpens(locked = true, trialDays = null, marked = true)

    @Test
    fun textGroupOpensWithPro() = textGroupOpens(locked = false, trialDays = null, marked = false)

    /** The stepper of a wide strip is spoken part by part. */
    @Test
    fun wideStripMarksTheStepper() = onMain {
        val tools = tools(widthDp = 1200)
        tools.showFormatting(sheet = false, locked = true, trialDays = null)

        for (label in
            listOf(
                R.string.tool_size_smaller,
                R.string.tool_font_size,
                R.string.tool_size_larger,
            )) {
            assertNotNull(tools.find(proLabel(label)))
        }
    }

    /** As after a save, which loads the page anew. */
    @Test
    fun theTableGroupClosesWithTheTable() = onMain {
        val tools = tools(widthDp = 360)
        tools.showFormatting(sheet = false, locked = false, trialDays = null)
        val leave = listOf({ tools.setInTable(false) }, { tools.onNewPage() })
        for (leaveTable in leave) {
            tools.setInTable(true)
            tools.find(context.getString(R.string.tool_group_table))!!.performClick()
            assertNotNull(tools.find(context.getString(R.string.tool_insert_rows_above)))

            leaveTable()

            assertNull(tools.find(context.getString(R.string.tool_insert_rows_above)))
            assertNotNull(tools.find(context.getString(R.string.tool_group_text)))
        }
    }

    private fun textGroupOpens(locked: Boolean, trialDays: Int?, marked: Boolean) = onMain {
        for ((sheet, presentation) in listOf(false to false, true to false, false to true)) {
            val tools = tools(widthDp = 360)
            tools.showFormatting(sheet, locked, trialDays, presentation)

            tools.find(context.getString(R.string.tool_group_text))!!.performClick()

            val size = context.getString(R.string.tool_font_size)
            assertEquals(!marked, tools.find(size) != null)
            assertEquals(marked, tools.find(proLabel(R.string.tool_font_size)) != null)
        }
    }

    private fun tools(widthDp: Int): EditingTools {
        val width = (widthDp * context.resources.displayMetrics.density).toInt()
        return EditingTools(context, null).apply {
            measure(
                MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
            )
            layout(0, 0, width, measuredHeight)
        }
    }

    private fun proLabel(@StringRes label: Int) =
        context.getString(R.string.tool_pro_label, context.getString(label))

    private fun EditingTools.find(description: String): View? {
        val found = ArrayList<View>()
        findViewsWithText(found, description, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)

        // it also finds a description that only contains the text
        return found.firstOrNull { it.contentDescription.toString() == description }
    }

    private fun onMain(block: () -> Unit) {
        // rethrown here: thrown on the main thread it would take the whole run down
        var failure: Throwable? = null
        instrumentation.runOnMainSync { failure = runCatching(block).exceptionOrNull() }
        failure?.let { throw it }
    }
}
