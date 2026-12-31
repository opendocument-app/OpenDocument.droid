package app.opendocument.droid.document

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.droid.nonfree.CrashManager
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreServerUriTest {
    @Test
    fun onlyDocumentUrlsOnTheCoreServerAreTrusted() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val loader = CoreLoader(context, CrashManager())
        loader.initialize()
        val file = File.createTempFile("origin", ".txt", context.cacheDir)
        val uri =
            try {
                file.writeText("document")
                Uri.parse(loader.host("origin-test", file.path).views.first().url)
            } finally {
                loader.close()
                file.delete()
            }
        val origin = "http://${uri.authority}"
        assertTrue(CoreServer.isHostedUri(uri))
        for (url in
            listOf(
                "$origin@evil.example/file/odr0/document.html",
                "$origin/other",
                "http://localhost:1/file/odr0/document.html",
                "file:///data/local/tmp/document.html",
                "https://example.com/document.html",
            )) {
            assertFalse(url, CoreServer.isHostedUri(Uri.parse(url)))
        }
    }
}
