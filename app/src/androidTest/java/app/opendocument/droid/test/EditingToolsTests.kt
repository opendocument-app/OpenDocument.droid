package app.opendocument.droid.test

import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.core.view.children
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.droid.R
import app.opendocument.droid.ui.widget.EditingTools
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith

/** What the strip shows for what a page takes, without a page. */
@SmallTest
@RunWith(AndroidJUnit4::class)
class EditingToolsTests {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = ContextThemeWrapper(instrumentation.targetContext, R.style.MainTheme)

    private val text =
        EditingTools.Offers(
            gestures = setOf("insertTable", "insertComment", "insertImage", "insertTableRow"),
            formats = setOf("color", "highlight", "position", "size", "font", "list", "listLabel"),
        )

    @Test
    fun aLockedDrawingOffersNoTableAndNoComment() = strip { tools ->
        val drawing = EditingTools.Offers(emptySet(), setOf("color", "highlight"))

        tools.showFormatting(
            sheet = false,
            locked = true,
            trialDays = null,
            drawing = true,
            offers = drawing,
        )
        Assert.assertFalse(tools.has(R.string.tool_insert_table))
        Assert.assertFalse(tools.has(R.string.tool_insert_comment))
        Assert.assertTrue(tools.has(R.string.tool_insert_picture))
        Assert.assertTrue(tools.has(R.string.tool_add_text_box))

        tools.showFormatting(sheet = false, locked = true, trialDays = null, offers = drawing)
        Assert.assertTrue(tools.has(R.string.tool_insert_table))
    }

    @Test
    fun aNewPageHasNoToolArmed() = strip { tools ->
        tools.showMarking(locked = false, trialDays = null)
        tools.setArmedTool("highlight")
        Assert.assertTrue(tools.tool(R.string.tool_mark_highlight)!!.isSelected)

        tools.onNewPage()
        tools.showMarking(locked = false, trialDays = null)
        Assert.assertFalse(tools.tool(R.string.tool_mark_highlight)!!.isSelected)
    }

    @Test
    fun theTableToolsStayWhenThePageAnswersAgain() = strip { tools ->
        tools.showFormatting(sheet = false, locked = false, trialDays = null, offers = text)
        Assert.assertFalse(tools.has(R.string.tool_insert_rows_above))

        tools.setInTable(true)
        Assert.assertTrue(tools.has(R.string.tool_insert_rows_above))

        val more = text.copy(formats = text.formats + "align")
        tools.showFormatting(sheet = false, locked = false, trialDays = null, offers = more)
        Assert.assertTrue(tools.has(R.string.tool_insert_rows_above))
    }

    @Test
    fun aListWithoutLabelsRestartsFromALongPress() = strip { tools ->
        val markdown = EditingTools.Offers(emptySet(), setOf("list", "listStart"))

        tools.showFormatting(sheet = false, locked = false, trialDays = null, offers = markdown)
        Assert.assertTrue(tools.tool(R.string.tool_numbered_list)!!.isLongClickable)
    }

    @Test
    fun theStripKeepsItsOrder() = strip { tools ->
        tools.showFormatting(sheet = false, locked = false, trialDays = null, offers = text)
        tools.setInTable(true)
        Assert.assertTrue(
            tools.indexOf(R.string.tool_subscript) < tools.indexOf(R.string.tool_font)
        )
        Assert.assertTrue(
            tools.indexOf(R.string.tool_font) < tools.indexOf(R.string.tool_size_smaller)
        )
        Assert.assertTrue(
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
        Assert.assertEquals(slides.sorted(), slides)
        Assert.assertFalse(-1 in slides)
    }

    /** Runs [check] on a strip wide enough for every group. */
    private fun strip(check: (EditingTools) -> Unit) {
        instrumentation.runOnMainSync {
            val tools = EditingTools(context, null)
            val width = View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY)
            tools.measure(width, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            tools.layout(0, 0, WIDTH, 200)

            check(tools)
        }
    }

    private fun EditingTools.names(): List<String> =
        views(this).map { it.contentDescription.toString() }

    private fun views(view: View): List<View> =
        (if (view.contentDescription != null) listOf(view) else emptyList()) +
            ((view as? ViewGroup)?.children?.toList().orEmpty().flatMap { views(it) })

    private fun EditingTools.tool(@StringRes label: Int): View? {
        val name = context.getString(label)
        val names = listOf(name, context.getString(R.string.tool_pro_label, name))
        return views(this).firstOrNull { it.contentDescription.toString() in names }
    }

    private fun EditingTools.has(@StringRes label: Int) = tool(label) != null

    private fun EditingTools.indexOf(@StringRes label: Int) =
        names().indexOf(context.getString(label))

    private companion object {
        const val WIDTH = 20_000
    }
}
