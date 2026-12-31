package app.opendocument.droid.ui.widget

import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import app.opendocument.droid.R

/** The tools of [EditingTools]: which there are, what they are called and what they stand for. */
internal object EditingToolSpecs {

    enum class Kind {
        DOCUMENT,
        SHEET,
        PRESENTATION,
        PDF,
    }

    /** The groups, named by [label] and drawn as [glyph] where they have one. */
    enum class Group(
        @param:StringRes val label: Int,
        @param:DrawableRes val icon: Int,
        val glyph: String? = null,
    ) {
        TEXT(R.string.tool_group_text, R.drawable.ic_format_size, "Aa"),
        LISTS(R.string.tool_group_lists, R.drawable.ic_format_list_bulleted),
        INSERT(R.string.tool_group_insert, R.drawable.ic_add),
        TABLE(R.string.tool_group_table, R.drawable.ic_table_edit),
        DRAW(R.string.tool_mark_draw, R.drawable.ic_draw),
        SLIDES(R.string.tool_group_slides, R.drawable.ic_slides),
        LINES(R.string.tool_group_lines, R.drawable.ic_format_underlined),
    }

    class Toggle(
        val property: String,
        @param:DrawableRes val icon: Int,
        @param:StringRes val label: Int,
        /** The key of `format` a page takes it by. */
        val format: String = property,
        val glyph: String? = null,
    )

    /** A list as `toggle` and `format` name it, and the labels its items can have. */
    class ListTool(
        val property: String,
        val kind: String,
        val labelKey: String,
        val labels: List<Pair<String, String>>,
        @param:DrawableRes val icon: Int,
        @param:StringRes val label: Int,
    )

    class InsertTool(
        val insert: EditingTools.Insert,
        val gesture: String,
        @param:DrawableRes val icon: Int,
        @param:StringRes val label: Int,
    )

    class NamedColor(@param:ColorInt val color: Int, @param:StringRes val name: Int)

    class Alignment(
        val value: String,
        @param:DrawableRes val icon: Int,
        @param:StringRes val label: Int,
    )

    /** A call of `odr.editing` on the rows or columns that the selection spans. */
    class StructureEdit(
        val function: String,
        val where: String?,
        @param:DrawableRes val icon: Int,
        @param:StringRes val label: Int,
    )

    class SlideTool(
        val edit: EditingTools.SlideEdit,
        @param:DrawableRes val icon: Int,
        @param:StringRes val label: Int,
    )

    class Mark(
        val tool: String,
        @param:DrawableRes val icon: Int,
        @param:StringRes val label: Int,
    )

    /** The two formatting tools that carry a colour, named as the strip keeps their colours. */
    const val TEXT_COLOR = "color"
    const val HIGHLIGHT_COLOR = "highlight"

    /** The colour behind a cell, which a sheet takes in place of a highlight. */
    const val FILL_COLOR = "fill"

    /** The tools that carry no colour, and so are only names here. */
    const val SIZE_TOOL = "size"
    const val ALIGN_TOOL = "align"
    const val STRUCTURE_TOOL = "structure"
    const val SLIDE_TOOL = "slide"

    const val FONT_TOOL = "font"
    const val LIST_TOOL = "list"
    const val INSERT_TOOL = "insert"

    /** The annotator's name for the tool that places a signature. */
    const val SIGNATURE_TOOL = "stamp"

    val LOCKED_GESTURES =
        mapOf(
            Kind.DOCUMENT to
                setOf(
                    "insertImage",
                    "insertTable",
                    "insertComment",
                    "insertTableRow",
                    "setTool",
                ),
            Kind.PRESENTATION to
                setOf("insertSlide", "removeSlide", "moveSlide", "insertImage", "setTool"),
            Kind.SHEET to setOf("setTool"),
        )

    val LOCKED_IN_DRAWING = setOf("insertImage", "insertTextBox", "setTool")

    /** Which group folds first where the row does not fit. */
    val FOLD_ORDER =
        listOf(
            Group.DRAW,
            Group.INSERT,
            Group.LISTS,
            Group.SLIDES,
            Group.TABLE,
            Group.TEXT,
            Group.LINES,
        )

    /** The tools a group's button shows as on while the group is folded. */
    val ARMED_IN =
        mapOf(
            Group.INSERT to setOf(EditingTools.PEN_TOOL, EditingTools.ERASER_TOOL),
            Group.DRAW to setOf(EditingTools.PEN_TOOL, EditingTools.ERASER_TOOL),
            Group.LINES to setOf("underline", "strikeOut", "squiggly"),
        )

    val TEXT_FORMATS = listOf("strikethrough", "position", "size", "align", "font")

    /** Families most computers have, or have a stand-in of the same widths for. */
    val FONTS =
        listOf(
            "Arial",
            "Calibri",
            "Cambria",
            "Courier New",
            "Georgia",
            "Liberation Sans",
            "Liberation Serif",
            "Times New Roman",
            "Verdana",
        )

    val LISTS =
        listOf(
            ListTool(
                "unorderedList",
                "unordered",
                "bullet",
                listOf("•", "◦", "▪", "–", "✓").map { it to it },
                R.drawable.ic_format_list_bulleted,
                R.string.tool_bulleted_list,
            ),
            ListTool(
                "orderedList",
                "ordered",
                "format",
                listOf(
                    "decimal" to "1, 2, 3",
                    "decimal_zero" to "01, 02, 03",
                    "letter_lower" to "a, b, c",
                    "letter_upper" to "A, B, C",
                    "roman_lower" to "i, ii, iii",
                    "roman_upper" to "I, II, III",
                ),
                R.drawable.ic_format_list_numbered,
                R.string.tool_numbered_list,
            ),
        )

    val INDENTS =
        listOf(
            Triple(R.drawable.ic_format_indent_decrease, R.string.tool_less_indent, true),
            Triple(R.drawable.ic_format_indent_increase, R.string.tool_more_indent, false),
        )

    val INSERTS =
        listOf(
            InsertTool(
                EditingTools.Insert.PICTURE,
                "insertImage",
                R.drawable.ic_image,
                R.string.tool_insert_picture,
            ),
            InsertTool(
                EditingTools.Insert.TABLE,
                "insertTable",
                R.drawable.ic_table_add,
                R.string.tool_insert_table,
            ),
            InsertTool(
                EditingTools.Insert.COMMENT,
                "insertComment",
                R.drawable.ic_comment,
                R.string.tool_insert_comment,
            ),
        )

    val BASIC_TOGGLES =
        listOf(
            Toggle("bold", R.drawable.ic_format_bold, R.string.tool_bold),
            Toggle("italic", R.drawable.ic_format_italic, R.string.tool_italic),
            Toggle("underline", R.drawable.ic_format_underlined, R.string.tool_underline),
        )

    val MORE_TOGGLES =
        listOf(
            Toggle(
                "strikethrough",
                R.drawable.ic_format_strikethrough,
                R.string.tool_strikethrough,
            ),
            Toggle(
                "superscript",
                R.drawable.ic_format_size,
                R.string.tool_superscript,
                format = "position",
                glyph = "x²",
            ),
            Toggle(
                "subscript",
                R.drawable.ic_format_size,
                R.string.tool_subscript,
                format = "position",
                glyph = "x₂",
            ),
        )

    /**
     * The tools a locked strip still does the work of. The highlighter, under both names it has:
     * `highlight` is the formatting style and the pdf's marking tool alike, so a reader of either
     * kind of document has the same free tool. A sheet's fill stands in for it.
     */
    val FREE_TOOLS = setOf(HIGHLIGHT_COLOR, FILL_COLOR)

    /** `#rrggbb`, the one spelling `odr.editing.format` takes. */
    fun hex(@ColorInt color: Int) = String.format("#%06x", color and 0xffffff)

    /** Point sizes a document commonly uses. */
    val FONT_SIZES = listOf(8, 9, 10, 11, 12, 14, 16, 18, 20, 24, 28, 32, 36, 48)

    /** In the values `odr.editing.format` takes for `align`. */
    val ALIGNMENTS =
        listOf(
            Alignment("left", R.drawable.ic_format_align_left, R.string.tool_align_left),
            Alignment("center", R.drawable.ic_format_align_center, R.string.tool_align_center),
            Alignment("right", R.drawable.ic_format_align_right, R.string.tool_align_right),
            Alignment(
                "justify",
                R.drawable.ic_format_align_justify,
                R.string.tool_align_justify,
            ),
        )

    val STRUCTURE_EDITS =
        listOf(
            StructureEdit(
                "insertRows",
                "above",
                R.drawable.ic_add_row_above,
                R.string.tool_insert_rows_above,
            ),
            StructureEdit(
                "insertRows",
                "below",
                R.drawable.ic_add_row_below,
                R.string.tool_insert_rows_below,
            ),
            StructureEdit(
                "deleteRows",
                null,
                R.drawable.ic_delete_rows,
                R.string.tool_delete_rows,
            ),
            StructureEdit(
                "insertColumns",
                "left",
                R.drawable.ic_add_column_left,
                R.string.tool_insert_columns_left,
            ),
            StructureEdit(
                "insertColumns",
                "right",
                R.drawable.ic_add_column_right,
                R.string.tool_insert_columns_right,
            ),
            StructureEdit(
                "deleteColumns",
                null,
                R.drawable.ic_delete_columns,
                R.string.tool_delete_columns,
            ),
        )

    val SLIDE_EDITS =
        listOf(
            SlideTool(EditingTools.SlideEdit.ADD, R.drawable.ic_add_slide, R.string.tool_add_slide),
            SlideTool(
                EditingTools.SlideEdit.TEXT_BOX,
                R.drawable.ic_add_text_box,
                R.string.tool_add_text_box,
            ),
            SlideTool(
                EditingTools.SlideEdit.EARLIER,
                R.drawable.ic_slide_earlier,
                R.string.tool_move_slide_earlier,
            ),
            SlideTool(
                EditingTools.SlideEdit.LATER,
                R.drawable.ic_slide_later,
                R.string.tool_move_slide_later,
            ),
            SlideTool(
                EditingTools.SlideEdit.DELETE,
                R.drawable.ic_delete_slide,
                R.string.tool_delete_slide,
            ),
        )

    val MARK_COLORS =
        listOf(
            NamedColor(0xffffe633.toInt(), R.string.color_yellow),
            NamedColor(0xffe53935.toInt(), R.string.color_red),
            NamedColor(0xff1e88e5.toInt(), R.string.color_blue),
            NamedColor(0xff43a047.toInt(), R.string.color_green),
        )

    // the marks a pdf takes, in the annotator's names
    val HIGHLIGHT_MARK = Mark("highlight", R.drawable.ic_highlight, R.string.tool_mark_highlight)
    val LINE_MARKS =
        listOf(
            Mark("underline", R.drawable.ic_format_underlined, R.string.tool_mark_underline),
            Mark(
                "strikeOut",
                R.drawable.ic_format_strikethrough,
                R.string.tool_mark_strike_out,
            ),
            Mark("squiggly", R.drawable.ic_format_squiggly, R.string.tool_mark_squiggly),
        )
    val DRAW_MARK = Mark("ink", R.drawable.ic_draw, R.string.tool_mark_draw)

    /** The colour each tool starts with. */
    val STARTING_COLORS =
        mapOf(
            TEXT_COLOR to 0xff191c1e.toInt(),
            FILL_COLOR to 0xfffff59d.toInt(),
            "highlight" to 0xffffe633.toInt(),
            "underline" to 0xffe53935.toInt(),
            "strikeOut" to 0xffe53935.toInt(),
            "squiggly" to 0xffe53935.toInt(),
            "ink" to 0xff1e88e5.toInt(),
            EditingTools.PEN_TOOL to 0xff1e88e5.toInt(),
        )
}
