package app.opendocument.droid.document

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.droid.library.OpenDocument
import app.opendocument.droid.library.OpenDocuments
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class FileCacheTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val files = mutableListOf<File>()

    private fun cachedFile() = FileCache.createCacheFile(context).also { files += it }

    @After
    fun cleanUp() {
        files.forEach { FileCache.deleteCacheFile(it) }
    }

    @Test
    fun allocationsNeverShareADirectory() {
        val allocated = List(100) { cachedFile() }
        assertEquals(allocated.size, allocated.map { it.parentFile }.toSet().size)
    }

    @Test
    fun reopeningAnOlderCachedFilePreservesItsContent() {
        val first = cachedFile().apply { writeText("original") }
        cachedFile().writeText("newer")

        val reopened = FileCache.store(context, FileCache.getCacheFileUri(context, first))

        assertEquals(first.canonicalFile, reopened.canonicalFile)
        assertEquals("original", reopened.readText())
    }

    @Test
    fun aCopyForAnotherAppHasItsNameAndReplacesNothing() {
        val cached = cachedFile().apply { writeText("original") }

        val copy = FileCache.handoverFile(cached, cached.name, null).apply { writeText("copy") }

        assertEquals(cached.name, copy.name)
        assertEquals("original", cached.readText())
        val reopened = FileCache.store(context, FileCache.getCacheFileUri(context, copy))
        assertEquals(
            copy.canonicalFile,
            FileCache.handoverFile(reopened, copy.name, null).canonicalFile,
        )
        copy.parentFile?.deleteRecursively()
    }

    @Test
    fun anOpenDocumentKeepsItsCopyAndAnOriginalOfOurs() {
        fun old(name: String): File {
            val directory = File(context.cacheDir, "cache/cache.1000.$name").apply { mkdirs() }
            return File(directory, "$name.odt").apply { writeText(name) }
        }
        val original = old("original")
        val copy = old("copy")
        val left = old("left")
        val open =
            OpenDocument(
                FileCache.getCacheFileUri(context, original),
                false,
                IdentifiedFile(
                    FileCache.getCacheFileUri(context, copy),
                    "original.odt",
                    null,
                    "odt",
                ),
            )
        OpenDocuments.add(context, open)
        try {
            files += FileCache.storeCopy(context, copy)

            assertEquals(
                listOf(true, true, false),
                listOf(original, copy, left).map { it.exists() },
            )
        } finally {
            OpenDocuments.remove(context, open.id)
            listOf(original, copy, left).forEach { it.parentFile?.deleteRecursively() }
        }
    }

    @Test
    fun aDocumentThatWaitsForItsPasswordKeepsItsCopy() {
        val created = System.currentTimeMillis() - 10 * 60_000
        val directory = File(context.cacheDir, "cache/cache.$created.waiting")
        val waiting = File(directory, "cached-file.tmp").also { files += it }
        directory.mkdirs()
        waiting.writeText("encrypted")

        repeat(2) { files += FileCache.storeCopy(context, waiting) }

        assertTrue(waiting.exists())
    }

    @Test
    fun encodedNamesRoundTripThroughTheProvider() {
        val parent = cachedFile()
        val file = File(parent.parentFile, "a space # and %.txt").also { files += it }
        file.writeText("document")

        assertEquals(
            file.canonicalFile,
            FileCache.getCacheFile(context, FileCache.getCacheFileUri(context, file)),
        )
    }

    @Test
    fun cacheUrisCannotEscapeTheirDirectory() {
        val uri = FileCache.getCacheFileUri(context, cachedFile())
        val directory = uri.toString().substringBeforeLast('/')

        assertNull(FileCache.getCacheFile(context, Uri.parse("$directory/../outside")))
        assertNull(FileCache.getCacheFile(context, Uri.parse("$directory/%2e%2e%2foutside")))
        assertNull(FileCache.getCacheFile(context, uri.buildUpon().scheme("https").build()))
    }

    @Test
    fun privateFilesCannotBeSharedByTheProvider() {
        assertThrows(IllegalArgumentException::class.java) {
            FileCache.getCacheFileUri(context, File(context.filesDir, "private.json"))
        }
    }
}
