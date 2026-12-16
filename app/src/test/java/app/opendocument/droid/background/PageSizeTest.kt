package app.opendocument.droid.background

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageSizeTest {

    @Test
    fun anOdfA4PageIsA4() {
        val page = checkNotNull(PageSize.ofPoints(595.3, 841.9))
        assertEquals(Paper.ISO_A4, page.paper())
        assertFalse(page.isLandscape)
    }

    @Test
    fun aLetterPageIsLetterNotA4() {
        assertEquals(Paper.NA_LETTER, PageSize.ofPoints(612.0, 792.0)?.paper())
    }

    @Test
    fun aLandscapePageKeepsItsPaper() {
        val page = checkNotNull(PageSize.ofPoints(841.9, 595.3))
        assertEquals(Paper.ISO_A4, page.paper())
        assertTrue(page.isLandscape)
    }

    @Test
    fun aSlideHasNoPaperButAnOrientation() {
        val page = checkNotNull(PageSize.ofPoints(793.4, 595.4))
        assertNull(page.paper())
        assertTrue(page.isLandscape)
    }

    @Test
    fun aSideOfNothingHasNoSize() {
        assertNull(PageSize.ofPoints(0.0, 841.9))
    }
}
