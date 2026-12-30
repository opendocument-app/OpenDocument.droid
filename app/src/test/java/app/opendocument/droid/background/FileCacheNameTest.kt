package app.opendocument.droid.background

import org.junit.Assert.assertEquals
import org.junit.Test

class FileCacheNameTest {

    @Test
    fun aNameIsKeptWhereItsEndingIsRight() {
        assertEquals("My report.odt", FileCache.handoverName("My report.odt", "odt"))
        assertEquals("REPORT.ODT", FileCache.handoverName("REPORT.ODT", "odt"))
        assertEquals("notes", FileCache.handoverName("notes", null))
    }

    @Test
    fun anEndingThatIsMissingOrWrongIsAdded() {
        assertEquals("report.odt", FileCache.handoverName("report", "odt"))
        assertEquals("report.bin.odt", FileCache.handoverName("report.bin", "odt"))
    }

    @Test
    fun aNameIsNeverAPath() {
        assertEquals("secret.odt", FileCache.handoverName("../../secret.odt", "odt"))
        assertEquals("document.odt", FileCache.handoverName("..", "odt"))
        assertEquals("document.pdf", FileCache.handoverName("a/", "pdf"))
    }
}
