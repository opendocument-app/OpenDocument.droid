package app.opendocument.droid.background

import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.core.File as CoreFile
import app.opendocument.core.Odr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every document New offers, in either format, is one the core opens again and can edit. */
class NewDocumentTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun newOffersAllThreeKinds() {
        assertEquals(3, NewDocument.KINDS.size)
    }

    @Test
    fun theFormatIsKept() {
        val before = NewDocument.office(context)
        try {
            NewDocument.setOffice(context, true)
            assertTrue(NewDocument.office(context))
            assertEquals(".docx", NewDocument.endingOf(NewDocument.KINDS[0].type(true)))
            NewDocument.setOffice(context, false)
            assertEquals(".odt", NewDocument.endingOf(NewDocument.KINDS[0].type(false)))
        } finally {
            NewDocument.setOffice(context, before)
        }
    }

    @Test
    fun everyNewDocumentOpensAgainEditable() {
        val types = NewDocument.KINDS.flatMap { listOf(it.openDocument, it.office) }
        for (type in types) {
            val name = Odr.fileTypeToString(type)
            val file = FileCache.getCacheFile(context, NewDocument.create(context, type, "New"))!!

            CoreFile(file.path, file.name)
                .use { Odr.open(it) }
                .use { decoded ->
                    assertEquals(name, type, decoded.fileType())
                    decoded.asDocumentFile().use { documentFile ->
                        documentFile.document().use { document ->
                            assertTrue(name, document.isEditable)
                            assertTrue(name, document.isSavable)
                        }
                    }
                }

            FileCache.deleteCacheFile(file)
        }
    }
}
