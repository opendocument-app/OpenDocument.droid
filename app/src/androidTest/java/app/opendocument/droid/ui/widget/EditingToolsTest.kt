package app.opendocument.droid.ui.widget

import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.appcompat.view.ContextThemeWrapper
import androidx.core.view.children
import app.opendocument.droid.R
import app.opendocument.droid.test.context as appContext
import app.opendocument.droid.test.onMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the strip shows for what a page takes, and with Pro's marks of the free app. */
class EditingToolsTest {
    private val context = ContextThemeWrapper(appContext, R.style.MainTheme)

    /** What the page of a text takes. */
    private val text =
        EditingTools.Offers(
            gestures = setOf("insertTable", "insertComment", "insertImage", "insertTableRow"),
            formats = setOf("color", "highlight", "position", "size", "font", "list", "listLabel"),
        )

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

    @Test
    fun aLockedDrawingOffersNoTableAndNoComment() = onWideStrip { tools ->
        val drawing = EditingTools.Offers(emptySet(), setOf("color", "highlight"))

        tools.showFormatting(
            sheet = false,
            locked = true,
            trialDays = null,
            drawing = true,
            offers = drawing,
        )
        assertFalse(tools.has(R.string.tool_insert_table))
        assertFalse(tools.has(R.string.tool_insert_comment))
        assertTrue(tools.has(R.string.tool_insert_picture))
        assertTrue(tools.has(R.string.tool_add_text_box))

        tools.showFormatting(sheet = false, locked = true, trialDays = null, offers = drawing)
        assertTrue(tools.has(R.string.tool_insert_table))
    }

    @Test
    fun aNewPageHasNoToolArmed() = onWideStrip { tools ->
        tools.showMarking(locked = false, trialDays = null)
        tools.setArmedTool("highlight")
        assertTrue(tools.tool(R.string.tool_mark_highlight)!!.isSelected)

        tools.onNewPage()
        tools.showMarking(locked = false, trialDays = null)
        assertFalse(tools.tool(R.string.tool_mark_highlight)!!.isSelected)
    }

    @Test
    fun theTableToolsStayWhenThePageAnswersAgain() = onWideStrip { tools ->
        tools.showFormatting(sheet = false, locked = false, trialDays = null, offers = text)
        assertFalse(tools.has(R.string.tool_insert_rows_above))

        tools.setInTable(true)
        assertTrue(tools.has(R.string.tool_insert_rows_above))

        val more = text.copy(formats = text.formats + "align")
        tools.showFormatting(sheet = false, locked = false, trialDays = null, offers = more)
        assertTrue(tools.has(R.string.tool_insert_rows_above))
    }

    @Test
    fun aListWithoutLabelsRestartsFromALongPress() = onWideStrip { tools ->
        val markdown = EditingTools.Offers(emptySet(), setOf("list", "listStart"))

        tools.showFormatting(sheet = false, locked = false, trialDays = null, offers = markdown)
        assertTrue(tools.tool(R.string.tool_numbered_list)!!.isLongClickable)
    }

    @Test
    fun theStripKeepsItsOrder() = onWideStrip { tools ->
        tools.showFormatting(sheet = false, locked = false, trialDays = null, offers = text)
        tools.setInTable(true)
        assertTrue(tools.indexOf(R.string.tool_subscript) < tools.indexOf(R.string.tool_font))
        assertTrue(tools.indexOf(R.string.tool_font) < tools.indexOf(R.string.tool_size_smaller))
        assertTrue(
            tools.indexOf(R.string.tool_delete_table) < tools.indexOf(R.string.tool_insert_picture)
        )

        tools.showFormatting(
            sheet = false,
            locked = false,
            trialDays = null,
            presentation = true,
            offers = EditingTools.Offers(setOf("insertSlide"), emptySet()),
        )
        val slides =
            listOf(
                    R.string.tool_add_slide,
                    R.string.tool_add_text_box,
                    R.string.tool_move_slide_earlier,
                    R.string.tool_move_slide_later,
                    R.string.tool_delete_slide,
                )
                .map { tools.indexOf(it) }
        assertEquals(slides.sorted(), slides)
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

    /** Runs [check] on a strip wide enough for every group. */
    private fun onWideStrip(check: (EditingTools) -> Unit) = onMain { check(tools(widthDp = 5000)) }

    /** By its name, spoken alone or marked as Pro's. */
    private fun EditingTools.tool(@StringRes label: Int): View? =
        find(context.getString(label)) ?: find(proLabel(label))

    private fun EditingTools.has(@StringRes label: Int) = tool(label) != null

    private fun EditingTools.indexOf(@StringRes label: Int) =
        views(this).indexOf(requireNotNull(tool(label)) { context.getString(label) })

    private fun views(view: View): List<View> =
        listOf(view) + (view as? ViewGroup)?.children?.toList().orEmpty().flatMap(::views)

    private fun proLabel(@StringRes label: Int) =
        context.getString(R.string.tool_pro_label, context.getString(label))

    private fun EditingTools.find(description: String): View? {
        val found = ArrayList<View>()
        findViewsWithText(found, description, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)

        // it also finds a description that only contains the text
        return found.firstOrNull { it.contentDescription.toString() == description }
    }
}
