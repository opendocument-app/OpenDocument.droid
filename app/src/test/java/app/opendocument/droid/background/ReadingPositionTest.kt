package app.opendocument.droid.background

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReadingPositionTest {

    @Test
    fun pageOfReadsTheCoresHashAsAZeroBasedIndex() {
        assertEquals(0, ReadingPosition.pageOf("page=1"))
        assertEquals(11, ReadingPosition.pageOf("page=12"))
        assertEquals(2, ReadingPosition.pageOf("zoom=2&page=3"))
    }

    @Test
    fun pageOfIsNullForAHashNamingNoPage() {
        assertNull(ReadingPosition.pageOf(null))
        assertNull(ReadingPosition.pageOf(""))
        assertNull(ReadingPosition.pageOf("p2"))
        assertNull(ReadingPosition.pageOf("page=0"))
        assertNull(ReadingPosition.pageOf("mypage=3"))
        assertNull(ReadingPosition.pageOf("page=x"))
    }

    @Test
    fun urlAtReplacesAnyHash() {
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

    @Test
    fun onlyAPagePastTheFirstIsOpenedAt() {
        assertNull(ReadingPosition(0, null, 0.5f).pageToOpen)
        assertNull(ReadingPosition(0, 0, 0.5f).pageToOpen)
        assertEquals(3, ReadingPosition(0, 3, 0.5f).pageToOpen)
    }
}
