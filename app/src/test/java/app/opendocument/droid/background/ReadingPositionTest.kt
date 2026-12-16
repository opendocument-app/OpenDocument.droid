package app.opendocument.droid.background

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReadingPositionTest {

    @Test
    fun aPlaceOnAPageNamesThePage() {
        assertEquals(11, ReadingPosition(0, "{\"page\":11,\"x\":0,\"y\":-0.02}").page)
        assertEquals(3, ReadingPosition.atPage(1, 3).page)
    }

    @Test
    fun aPlaceInATextAndTheTopNameNone() {
        assertNull(ReadingPosition(0, "{\"text\":1200,\"y\":0.5}").page)
        assertNull(ReadingPosition(0, null).page)
        assertNull(ReadingPosition.atPage(0, null).place)
    }

    @Test
    fun theUrlOpensAtThePage() {
        assertEquals(
            "http://h/file/a.html#page=3",
            ReadingPosition.urlAt("http://h/file/a.html", 2),
        )
        assertEquals(
            "http://h/file/a.html#page=1",
            ReadingPosition.urlAt("http://h/file/a.html#page=5", 0),
        )
        assertEquals("http://h/file/a.html", ReadingPosition.urlAt("http://h/file/a.html", null))
    }
}
