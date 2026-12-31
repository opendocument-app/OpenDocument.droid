package app.opendocument.droid.ui.widget

import app.opendocument.droid.ui.widget.EditingToolSpecs.Group
import app.opendocument.droid.ui.widget.EditingToolSpecs.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfferedToolsTest {

    private fun tools(
        kind: Kind,
        gestures: Set<String> = emptySet(),
        formats: Set<String> = emptySet(),
        isLocked: Boolean = false,
        isDrawing: Boolean = false,
        isInTable: Boolean = false,
    ) =
        OfferedTools(
            kind,
            EditingTools.Offers(gestures, formats),
            isLocked,
            isDrawing,
            isInTable,
        )

    @Test
    fun aPageThatWasNotAskedTakesEverything() {
        val tools = OfferedTools(Kind.SHEET, null, false, isDrawing = false, isInTable = false)

        assertTrue(tools.takes("insertRows"))
        assertEquals(listOf(Group.TEXT, Group.TABLE, Group.DRAW), tools.groups)
    }

    @Test
    fun aGroupWithoutAToolThePageTakesIsLeftOut() {
        val tools = tools(Kind.DOCUMENT, gestures = setOf("shiftIndent"))

        assertEquals(listOf(Group.LISTS), tools.groups)
    }

    @Test
    fun theTableToolsOfATextNeedTheCaretInOne() {
        val outside = tools(Kind.DOCUMENT, gestures = setOf("insertTableRow"))

        assertEquals(emptyList<Group>(), outside.groups)
        assertEquals(listOf(Group.TABLE), outside.copy(isInTable = true).groups)
    }

    @Test
    fun aLockedPageOffersItsStructureEditsAsPro() {
        val locked = tools(Kind.DOCUMENT, formats = setOf("color"), isLocked = true)

        assertTrue(locked.takes("insertTable"))
        assertFalse(locked.copy(isDrawing = true).takes("insertTable"))
        assertFalse(locked.copy(isLocked = false).takes("insertTable"))
    }

    @Test
    fun onlyATextRestartsItsLists() {
        val text = tools(Kind.DOCUMENT, formats = setOf("listStart"))

        assertTrue(text.canRestartLists)
        assertFalse(text.copy(kind = Kind.PRESENTATION).canRestartLists)
    }

    @Test
    fun theGroupsFoldInAFixedOrder() {
        val tools = OfferedTools(Kind.DOCUMENT, null, false, isDrawing = false, isInTable = true)

        assertEquals(
            listOf(Group.INSERT, Group.LISTS, Group.TABLE, Group.TEXT),
            tools.foldOrder,
        )
    }
}
