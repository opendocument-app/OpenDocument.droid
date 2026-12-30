package app.opendocument.droid.files

import android.net.Uri
import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.droid.document.FileCache
import java.io.File
import java.io.FileNotFoundException
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class UriWriterTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val authority =
        InstrumentationRegistry.getInstrumentation().context.packageName + ".uploadonclose"
    private val sources = mutableListOf<File>()

    @After
    fun cleanUp() {
        sources.forEach { FileCache.deleteCacheFile(it) }
    }

    private val control = Uri.parse("content://$authority.control")

    private fun uri(path: String): Uri = Uri.parse("content://$authority/$path")

    private fun provided(path: String, content: String): Uri {
        val uri = uri(path)
        context.contentResolver.call(
            control,
            UploadOnCloseProvider.METHOD_PUT,
            uri.lastPathSegment,
            Bundle().apply {
                putByteArray(UploadOnCloseProvider.EXTRA_BYTES, content.toByteArray())
            },
        )

        context.contentResolver.call(
            control,
            UploadOnCloseProvider.METHOD_GRANT,
            uri.toString(),
            Bundle().apply { putString(UploadOnCloseProvider.EXTRA_PACKAGE, context.packageName) },
        )

        return uri
    }

    private fun source(content: String) =
        FileCache.createCacheFile(context).also {
            it.writeText(content)
            sources += it
        }

    private fun read(uri: Uri) =
        context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }

    private fun closeOf(uri: Uri) =
        context.contentResolver
            .call(control, UploadOnCloseProvider.METHOD_AWAIT_CLOSE, uri.lastPathSegment, null)!!
            .getString(UploadOnCloseProvider.EXTRA_RESULT)

    @Test
    fun aWriteReplacesTheWholeFileAndIsUploaded() {
        val target = provided("files/clean.odt", "the previous, longer document")

        assertTrue(UriWriter.write(context, target, source("saved")))

        assertEquals("saved", read(target))
        assertEquals(UploadOnCloseProvider.UPLOADED, closeOf(target))
    }

    @Test
    fun theTailIsCutWhereTheProviderDoesNotTruncate() {
        val target = provided("ignores-truncate/tail.odt", "the previous, longer document")

        assertTrue(UriWriter.write(context, target, source("saved")))

        assertEquals("saved", read(target))
    }

    @Test
    fun aFailedWriteIsNotUploaded() {
        val target = provided("files/failed.odt", "the previous document")
        val missing = File(context.cacheDir, "does-not-exist")

        assertThrows(FileNotFoundException::class.java) {
            UriWriter.write(context, target, missing)
        }

        assertEquals(UploadOnCloseProvider.DISCARDED, closeOf(target))
    }
}
