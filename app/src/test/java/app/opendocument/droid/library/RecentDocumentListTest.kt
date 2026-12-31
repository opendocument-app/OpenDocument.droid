package app.opendocument.droid.library

import app.opendocument.core.FileType
import app.opendocument.droid.document.ReadingPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentDocumentListTest {

    @Test
    fun addPutsTheDocumentFirst() {
        val update = RecentDocumentList.add(listOf(entry("older")), entry("newer"))

        assertEquals(listOf("newer", "older"), update.entries.map { it.uri })
        assertTrue(update.evicted.isEmpty())
    }

    @Test
    fun addToAnEmptyListYieldsTheOneDocument() {
        val update = RecentDocumentList.add(emptyList(), entry("only"))

        assertEquals(listOf("only"), update.entries.map { it.uri })
    }

    @Test
    fun addMovesAKnownDocumentBackToTheFrontInsteadOfDuplicatingIt() {
        val current = listOf(entry("c"), entry("b"), entry("a"))

        val update = RecentDocumentList.add(current, entry("a"))

        assertEquals(listOf("a", "c", "b"), update.entries.map { it.uri })
        assertTrue(update.evicted.isEmpty())
    }

    @Test
    fun addKeepsTheNewestMetadataOfAKnownDocument() {
        val current = listOf(RecentDocumentList.Entry("old name", "a", 1))

        val update = RecentDocumentList.add(current, RecentDocumentList.Entry("new name", "a", 2))

        assertEquals(1, update.entries.size)
        assertEquals("new name", update.entries[0].filename)
        assertEquals(2, update.entries[0].lastOpenedAt)
    }

    @Test
    fun addDropsTheOldestDocumentOnceTheListIsFull() {
        // newest first, so uri3 is the one that has been sitting there longest
        val current = (1..3).map { entry("uri$it") }

        val update = RecentDocumentList.add(current, entry("newest"), max = 3)

        assertEquals(listOf("newest", "uri1", "uri2"), update.entries.map { it.uri })
        assertEquals(listOf("uri3"), update.evicted.map { it.uri })
    }

    @Test
    fun addEvictsEverythingPastTheCap() {
        val current = (1..10).map { entry("uri$it") }

        val update = RecentDocumentList.add(current, entry("newest"), max = 4)

        assertEquals(4, update.entries.size)
        assertEquals(7, update.evicted.size)
        assertEquals(
            listOf("uri4", "uri5", "uri6", "uri7", "uri8", "uri9", "uri10"),
            update.evicted.map { it.uri },
        )
    }

    @Test
    fun reAddingAKnownDocumentToAFullListEvictsNothing() {
        val current = (1..3).map { entry("uri$it") }

        val update = RecentDocumentList.add(current, entry("uri3"), max = 3)

        assertEquals(listOf("uri3", "uri1", "uri2"), update.entries.map { it.uri })
        assertTrue(update.evicted.isEmpty())
    }

    @Test
    fun aFavoriteIsNeverEvicted() {
        val current = listOf(entry("b"), entry("a").copy(favorite = true))

        val update = RecentDocumentList.add(current, entry("c"), max = 2)

        assertEquals(listOf("c", "a"), update.entries.map { it.uri })
        assertEquals(listOf("b"), update.evicted.map { it.uri })
    }

    @Test
    fun aListFullOfFavoritesStillTakesTheNewDocument() {
        val current = listOf(entry("b").copy(favorite = true), entry("a").copy(favorite = true))

        val update = RecentDocumentList.add(current, entry("c"), max = 2)

        assertEquals(listOf("c", "b", "a"), update.entries.map { it.uri })
        assertTrue(update.evicted.isEmpty())
    }

    @Test
    fun reopeningAFavoriteKeepsTheListAtItsLimit() {
        val current =
            listOf(entry("c"), entry("b").copy(favorite = true), entry("a").copy(favorite = true))

        val update = RecentDocumentList.add(current, entry("a").copy(favorite = true), max = 2)

        assertEquals(listOf("a", "b"), update.entries.map { it.uri })
        assertEquals(listOf("c"), update.evicted.map { it.uri })
    }

    @Test
    fun removeDropsEveryEntryForTheUri() {
        val current = listOf(entry("a"), entry("b"), entry("a"))

        assertEquals(listOf("b"), RecentDocumentList.remove(current, "a").map { it.uri })
    }

    @Test
    fun removeLeavesAnUnknownUriAlone() {
        val current = listOf(entry("a"), entry("b"))

        assertEquals(listOf("a", "b"), RecentDocumentList.remove(current, "c").map { it.uri })
    }

    @Test
    fun removeFromAnEmptyListYieldsAnEmptyList() {
        assertTrue(RecentDocumentList.remove(emptyList(), "a").isEmpty())
    }

    @Test
    fun insertPutsADocumentBackWhereItWas() {
        val current = listOf(entry("a"), entry("c"))

        val update = RecentDocumentList.insert(current, entry("b"), 1)

        assertEquals(listOf("a", "b", "c"), update.entries.map { it.uri })
        assertTrue(update.evicted.isEmpty())
    }

    @Test
    fun insertAtTheFrontAndAtTheEndBothWork() {
        val current = listOf(entry("a"), entry("b"))

        assertEquals(
            listOf("x", "a", "b"),
            RecentDocumentList.insert(current, entry("x"), 0).entries.map { it.uri },
        )
        assertEquals(
            listOf("a", "b", "x"),
            RecentDocumentList.insert(current, entry("x"), 2).entries.map { it.uri },
        )
    }

    @Test
    fun insertClampsAnIndexPastTheEnd() {
        val current = listOf(entry("a"))

        assertEquals(
            listOf("a", "x"),
            RecentDocumentList.insert(current, entry("x"), 99).entries.map { it.uri },
        )
        assertEquals(
            listOf("x", "a"),
            RecentDocumentList.insert(current, entry("x"), -5).entries.map { it.uri },
        )
    }

    @Test
    fun insertDoesNotDuplicateAKnownUri() {
        val current = listOf(entry("a"), entry("b"))

        assertEquals(
            listOf("b", "a"),
            RecentDocumentList.insert(current, entry("a"), 1).entries.map { it.uri },
        )
    }

    @Test
    fun insertIntoAListThatFilledUpAgainStillEvictsTheOldest() {
        // the swipe left room, then another document was opened over the top of the snackbar
        val current = (1..3).map { entry("uri$it") }

        val update = RecentDocumentList.insert(current, entry("restored"), 1, max = 3)

        assertEquals(listOf("uri1", "restored", "uri2"), update.entries.map { it.uri })
        assertEquals(listOf("uri3"), update.evicted.map { it.uri })
    }

    @Test
    fun insertingPastAFullListEvictsTheEntryItself() {
        val current = (1..3).map { entry("uri$it") }

        val update = RecentDocumentList.insert(current, entry("restored"), 3, max = 3)

        assertEquals(listOf("uri1", "uri2", "uri3"), update.entries.map { it.uri })
        assertEquals(listOf("restored"), update.evicted.map { it.uri })
    }

    @Test
    fun insertNeverGrowsPastTheDefaultCap() {
        val current = (1..RecentDocumentList.MAX_ENTRIES).map { entry("uri$it") }

        val update = RecentDocumentList.insert(current, entry("restored"), 0)

        assertEquals(RecentDocumentList.MAX_ENTRIES, update.entries.size)
        assertEquals(1, update.evicted.size)
    }

    @Test
    fun openKeepsWhatWasKnownAboutTheDocument() {
        val position = ReadingPosition.atPage(1, 4)
        val current =
            listOf(
                entry("b"),
                RecentDocumentList.Entry("a", "a", 1, FileType.OPENDOCUMENT_TEXT, true, position),
            )

        val update = RecentDocumentList.open(current, "a renamed", "a", 2)

        val opened = update.entries[0]
        assertEquals("a", opened.uri)
        assertEquals("a renamed", opened.filename)
        assertEquals(2, opened.lastOpenedAt)
        assertEquals(FileType.OPENDOCUMENT_TEXT, opened.fileType)
        assertTrue(opened.favorite)
        assertEquals(position, opened.position)
    }

    @Test
    fun openStartsANewDocumentWithoutAPosition() {
        val update = RecentDocumentList.open(listOf(entry("a")), "b", "b", 1)

        assertNull(update.entries[0].position)
    }

    @Test
    fun withPositionChangesOnlyThatDocumentAndKeepsTheOrder() {
        val position = ReadingPosition(0, "{\"text\":12,\"y\":0}")
        val current = listOf(entry("a"), entry("b"))

        val updated = RecentDocumentList.withPosition(current, "b", position)

        assertEquals(listOf("a", "b"), updated.map { it.uri })
        assertNull(updated[0].position)
        assertEquals(position, updated[1].position)
    }

    @Test
    fun withPositionDoesNotReviveARemovedDocument() {
        val current = listOf(entry("a"))

        assertEquals(
            current,
            RecentDocumentList.withPosition(current, "gone", ReadingPosition.atPage(0, 2)),
        )
    }

    private fun entry(uri: String) = RecentDocumentList.Entry("name of $uri", uri, 0)
}
