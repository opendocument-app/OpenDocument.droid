package app.opendocument.droid.background

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserFontsTest {

    @Test
    fun takesWhatTheCoreReads() {
        assertTrue(UserFonts.isFont("Carlito-Regular.ttf"))
        assertTrue(UserFonts.isFont("SHOUTING.OTF"))
        assertTrue(UserFonts.isFont("collection.ttc"))
    }

    @Test
    fun leavesTheRest() {
        assertFalse(UserFonts.isFont("web.woff2"))
        assertFalse(UserFonts.isFont("OFL.txt"))
        assertFalse(UserFonts.isFont("ttf"))
        // what macOS leaves next to a file it copied
        assertFalse(UserFonts.isFont("._Carlito-Regular.ttf"))
    }
}
