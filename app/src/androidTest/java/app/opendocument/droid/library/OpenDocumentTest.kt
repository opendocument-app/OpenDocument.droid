package app.opendocument.droid.library

import android.net.Uri
import app.opendocument.droid.document.IdentifiedFile
import app.opendocument.droid.document.ReadingPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenDocumentTest {

    private val window =
        object : OpenDocuments.Window {
            override fun handOver(id: String, discard: Boolean, onLeft: (Boolean) -> Unit) = Unit
        }
    private var changes = 0

    private fun document() =
        OpenDocument(
                Uri.parse("content://a/1"),
                false,
                IdentifiedFile(Uri.parse("content://b/1"), "a.odt", null, "odt"),
            )
            .apply { onChanged = { changes++ } }

    /** On screen, with its edits going to `session`. */
    private fun shown(isDirty: Boolean) =
        document().apply {
            attach(this@OpenDocumentTest.window)
            followSession("session")
            setDirty(isDirty)
        }

    @Test
    fun whatIsLeftLivesAsItsCheckpoint() {
        val document = shown(isDirty = true)

        document.leave(ReadingPosition(2, null), "session", wasEditing = true)

        assertEquals("session", document.checkpoint)
        assertEquals(2, document.position?.tab)
        assertTrue(document.hasUnsavedEdits)
        assertTrue(document.wasEditing)
        assertFalse(document.isDirty)
        assertFalse(document.isSettling)
        assertNull(document.window)
    }

    @Test
    fun aLostWindowSettlesOnceItsEditsAreKept() {
        val document = shown(isDirty = true)

        assertEquals("session", document.loseWindow(wasEditing = false))
        assertTrue(document.isSettling)

        document.settle("session", isKept = true)
        assertEquals("session", document.checkpoint)
        assertTrue(document.isLost)
        assertFalse(document.hasLostEdits)
        assertFalse(document.isSettling)
    }

    @Test
    fun editsThatWereNotKeptAreToldOnlyWhereThereWereSome() {
        val edited = shown(isDirty = true)
        edited.loseWindow(wasEditing = true)
        edited.settle("session", isKept = false)
        assertTrue(edited.hasLostEdits)
        assertFalse(edited.hasUnsavedEdits)

        val opened = shown(isDirty = false)
        assertEquals("session", opened.loseWindow(wasEditing = true))
        opened.settle("session", isKept = false)
        assertFalse(opened.hasLostEdits)
    }

    @Test
    fun aLostWindowWithoutEditsOwesNothing() {
        val document = shown(isDirty = false)

        assertNull(document.loseWindow(wasEditing = false))
        assertFalse(document.isSettling)
    }

    @Test
    fun anAnswerThatComesLateChangesNothing() {
        val document = shown(isDirty = true)
        document.loseWindow(wasEditing = true)
        document.attach(window)

        document.settle("session", isKept = true)

        assertNull(document.checkpoint)
        assertFalse(document.isLost)
    }

    @Test
    fun aNewStartFindsTheEditsItEndedWith() {
        val stored = shown(isDirty = true).toJson()

        val kept = requireNotNull(OpenDocument.fromJson(stored)).apply { recover { true } }
        assertEquals("session", kept.checkpoint)
        assertTrue(kept.isLost)
        assertNull(kept.session)

        val gone = requireNotNull(OpenDocument.fromJson(stored)).apply { recover { false } }
        assertFalse(gone.hasUnsavedEdits)
        assertFalse(gone.isLost)
    }

    @Test
    fun aSaveFollowsTheTarget() {
        val document = shown(isDirty = true)
        document.markOriginChanged()

        document.saveTo(Uri.parse("content://a/2"), true, "later")

        assertEquals(Uri.parse("content://a/2"), document.uri)
        assertTrue(document.persistentUri)
        assertEquals("later", document.checkpoint)
        assertFalse(document.originChanged)
        assertNotNull(document.window)
    }

    @Test
    fun everyChangeIsToldOnce() {
        val document = document()

        document.attach(window)
        document.leave(null, null, wasEditing = false)
        document.forgetEdits()

        assertEquals(3, changes)
    }
}
