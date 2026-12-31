package app.opendocument.droid.test

import android.graphics.Bitmap
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.core.FileType
import app.opendocument.core.Odr
import app.opendocument.core.OdrException
import app.opendocument.droid.document.CoreLoader
import app.opendocument.droid.document.EditingKind
import app.opendocument.droid.document.FileIdentifier
import app.opendocument.droid.document.SpreadsheetBudget
import app.opendocument.droid.nonfree.CrashManager
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.net.URL
import kotlin.random.Random
import org.junit.AfterClass
import org.junit.Assert
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith

@LargeTest
@RunWith(AndroidJUnit4::class)
class CoreTest {

    private val coreLoader: CoreLoader
        get() = checkNotNull(sharedLoader) { "the core loader was not started" }

    @Test
    fun testOdtEdit() {
        assertEditRoundTrips("odt-edit", testFile)
    }

    @Test
    fun testDocxEdit() {
        assertEditRoundTrips("docx-edit", docxTestFile)
    }

    /** What a password opened is written with it again, and never in the clear. */
    @Test
    fun testPasswordProtectedOdtEdit() {
        assertEditRoundTrips("password-odt-edit", passwordTestFile, "passwort")
    }

    @Test
    fun testPptxEdit() {
        assertEditRoundTrips("pptx-edit", pptxTestFile)
    }

    /** Writes one run of [file] as the page's editor does, and reads the saved file back. */
    private fun assertEditRoundTrips(prefix: String, file: File, password: String? = null) {
        val html =
            URL(coreLoader.host(prefix, file.absolutePath, password, askEditing = true)[0].url)
                .readText()

        val id =
            checkNotNull(RUN_ID.find(html)) { "the editable render of ${file.name} names no run" }
                .groupValues[1]

        val payload =
            """{"version":3,"ops":[{"op":"insertText","id":$id,"offset":0,"text":"$EDITED"}]}"""

        val result =
            coreLoader.writeEdits(
                file.absolutePath,
                password,
                null,
                coreLoader.editing,
                payload,
                File(cacheDir(), "$prefix-result").path,
            )
        Assert.assertTrue("the edited document should have been saved", result.isFile)

        Odr.open(result.absolutePath).use {
            Assert.assertEquals(
                "the saved file's password",
                password != null,
                it.passwordEncrypted(),
            )
        }

        val saved =
            URL(coreLoader.host("$prefix-saved", result.absolutePath, password)[0].url).readText()
        Assert.assertTrue("the saved ${file.name} should carry the edit", saved.contains(EDITED))

        result.delete()
    }

    /** A refused style is left out alone, and what follows any other refused edit goes with it. */
    @Test
    fun testARefusedEditDoesNotBlockTheOthers() {
        val html =
            URL(coreLoader.host("refused", testFile.absolutePath, askEditing = true)[0].url)
                .readText()
        val id = checkNotNull(RUN_ID.find(html)).groupValues[1]
        val insert = { run: String, text: String ->
            """{"op":"insertText","id":$run,"offset":0,"text":"$text"}"""
        }
        val style =
            """{"op":"setTextStyle","id":$NO_ID,"from":{"bold":false},"style":{"bold":true}}"""

        var dropped = 0
        val result =
            coreLoader.writeEdits(
                testFile.absolutePath,
                null,
                null,
                coreLoader.editing,
                listOf(style, insert(id, EDITED), insert(NO_ID, "Refused"), insert(id, "Later"))
                    .joinToString(",", """{"version":3,"ops":[""", "]}"),
                File(cacheDir(), "refused-result").path,
            ) {
                dropped++
            }

        val saved = URL(coreLoader.host("refused-saved", result.absolutePath)[0].url).readText()
        Assert.assertEquals(1, dropped)
        Assert.assertTrue("the edit after the style should be kept", saved.contains(EDITED))
        Assert.assertFalse("the last edit should be left out", saved.contains("Later$EDITED"))

        result.delete()
    }

    /** The slide tools' removal and move replay on save, and come back in the new order. */
    @Test
    fun testPptxSlidesRoundTrip() {
        val before =
            slidesOf(coreLoader.host("pptx-slides", pptxTestFile.absolutePath, askEditing = true))
        Assert.assertTrue("the test presentation needs three slides", before.ids.size >= 3)

        val payload =
            """{"version":3,"ops":[""" +
                """{"op":"removeSlide","page":${before.ids[0]}},""" +
                """{"op":"moveSlide","page":${before.ids[2]},"from":1,"index":0}]}"""

        val result =
            coreLoader.writeEdits(
                pptxTestFile.absolutePath,
                null,
                null,
                EditingKind.PRESENTATION,
                payload,
                File(cacheDir(), "pptx-slides-result").path,
            )

        val after =
            slidesOf(coreLoader.host("pptx-slides-saved", result.absolutePath, askEditing = true))
        Assert.assertEquals("one slide should be gone", before.ids.size - 1, after.ids.size)

        // the ids are counted afresh in the saved file, so the text tells the slides apart; less
        // the digits, which a slide number field counts afresh too
        Assert.assertEquals(
            "the third slide should now lead",
            before.texts[2],
            after.texts[0],
        )

        result.delete()
    }

    private class Slides(val ids: List<String>, val texts: List<String>)

    /** The slides of an editable render: their ids, and their text without tags or digits. */
    private fun slidesOf(views: List<CoreLoader.HostedView>): Slides {
        val html = URL(views[0].url).readText()

        return Slides(
            SLIDE_ID.findAll(html).map { it.groupValues[1] }.toList(),
            html.split(SLIDE_START).drop(1).map { it.replace(TAG, "").replace(DIGITS, "").trim() },
        )
    }

    /** A pdf takes marks, which the core appends to a copy of it as annotations. */
    @Test
    fun testPdfAnnotation() {
        val payload =
            """{"version":1,"annotations":[{"page":0,"type":"highlight",""" +
                """"quads":[[72,720,200,720,72,700,200,700]],"color":[1,0.9,0.2]}]}"""

        val result =
            coreLoader.writeEdits(
                pdfTestFile.absolutePath,
                null,
                null,
                EditingKind.ANNOTATION,
                payload,
                File(cacheDir(), "pdf-annotate-result").path,
            )

        Assert.assertTrue(
            "the annotated pdf should hold more than the original",
            result.length() > pdfTestFile.length(),
        )
        Assert.assertTrue(
            "the annotation should have been appended",
            String(result.readBytes(), Charsets.ISO_8859_1).contains("/Highlight"),
        )

        result.delete()
    }

    /** A plain text file is edited whole, and saved as utf-8. */
    @Test
    fun testTextEdit() {
        val text = File(cacheDir(), "plain.txt")
        text.writeText("before\n")
        extracted += text

        coreLoader.host("text-edit", text.absolutePath, askEditing = true)
        Assert.assertEquals(EditingKind.TEXT, coreLoader.editing)

        val result =
            coreLoader.writeEdits(
                text.absolutePath,
                null,
                null,
                EditingKind.TEXT,
                """{"version":3,"ops":[{"op":"setContent","from":"before\n","text":"$EDITED"}]}""",
                File(cacheDir(), "text-edit-result").path,
            )

        Assert.assertEquals(EDITED, result.readText())

        result.delete()
    }

    /** A csv is edited as a one-sheet spreadsheet, rows included, and saved as a csv. */
    @Test
    fun testCsvEdit() {
        val csv = File(cacheDir(), "rows.csv")
        csv.writeText("a,b\nc,d\n")
        extracted += csv

        coreLoader.host("csv-edit", csv.absolutePath, askEditing = true)
        Assert.assertEquals(EditingKind.SHEET, coreLoader.editing)

        val result =
            coreLoader.writeEdits(
                csv.absolutePath,
                null,
                null,
                EditingKind.SHEET,
                """{"version":3,"ops":[{"op":"insertRows","sheet":0,"row":0,"count":1},""" +
                    """{"op":"setCell","sheet":0,"column":0,"row":0,""" +
                    """"from":{"type":"empty"},"value":{"type":"string","text":"$EDITED"}}]}""",
                File(cacheDir(), "csv-edit-result").path,
            )

        // the core may write a byte order mark
        Assert.assertEquals(
            listOf("$EDITED,", "a,b", "c,d"),
            result.readText().removePrefix("\uFEFF").lines().filter { it.isNotEmpty() },
        )

        result.delete()
    }

    /** Markdown is edited as a text document, and what was not edited keeps its spelling. */
    @Test
    fun testMarkdownEdit() {
        val markdown = File(cacheDir(), "notes.md")
        markdown.writeText("Title\n=====\n\nSome *text*.\n")
        extracted += markdown

        val views =
            coreLoader.host(
                "markdown-edit",
                markdown.absolutePath,
                askEditing = true,
                filename = markdown.name,
            )
        Assert.assertEquals(EditingKind.DOCUMENT, coreLoader.editing)

        val id = RUN_ID.findAll(URL(views[0].url).readText()).last().groupValues[1]
        val result =
            coreLoader.writeEdits(
                markdown.absolutePath,
                null,
                markdown.name,
                coreLoader.editing,
                """{"version":3,"ops":[{"op":"insertText","id":$id,"offset":0,"text":"$EDITED"}]}""",
                File(cacheDir(), "markdown-edit-result").path,
            )

        Assert.assertEquals("md", result.extension)
        val saved = result.readText()
        Assert.assertTrue(saved, saved.startsWith("Title\n=====\n\n"))
        Assert.assertTrue(saved, saved.contains(EDITED))

        result.delete()
    }

    /**
     * The formats that used to be sent off for conversion instead: presentations, and the legacy
     * binary microsoft ones. The core renders all four, so the app hands them to it.
     */
    @Test
    fun testPptx() {
        val views =
            coreLoader.host(
                prefix = "pptx-test",
                inputPath = pptxTestFile.absolutePath,
            )
        Assert.assertFalse("hosting the PPTX file should produce a view", views.isEmpty())
        Assert.assertEquals(true, coreLoader.pageSize?.isLandscape)
    }

    @Test
    fun testDoc() {
        val views =
            coreLoader.host(
                prefix = "doc-test",
                inputPath = docTestFile.absolutePath,
            )
        Assert.assertFalse("hosting the DOC file should produce a view", views.isEmpty())
    }

    @Test
    fun testPpt() {
        val views =
            coreLoader.host(
                prefix = "ppt-test",
                inputPath = pptTestFile.absolutePath,
            )
        Assert.assertFalse("hosting the PPT file should produce a view", views.isEmpty())
    }

    @Test
    fun testXls() {
        val views =
            coreLoader.host(
                prefix = "xls-test",
                inputPath = xlsTestFile.absolutePath,
            )
        Assert.assertFalse("hosting the XLS file should produce a view", views.isEmpty())
    }

    /** A gzipped tar lists its files, as a zip does. */
    @Test
    fun testTarball() {
        val views =
            coreLoader.host(prefix = "tgz-test", inputPath = extract("test.tgz").absolutePath)
        val listing = URL(views.single().url).readText()

        for (name in listOf("notes.txt", "holiday/photo.jpg", "holiday/second.jpg")) {
            Assert.assertTrue("the listing should name $name", listing.contains(name))
        }
    }

    /**
     * What the core lets the user change in each of the formats it renders - the answer
     * `DocumentFragment` puts the Edit button up by, and picks the tools with.
     */
    @Test
    fun testEditableFormats() {
        assertEditing("odt-editable", testFile, EditingKind.DOCUMENT)
        assertEditing("docx-editable", docxTestFile, EditingKind.DOCUMENT)
        assertEditing("pptx-editable", pptxTestFile, EditingKind.PRESENTATION)
        assertEditing("ods-editable", spreadsheetTestFile, EditingKind.SHEET)
        assertEditing("pdf-editable", pdfTestFile, EditingKind.ANNOTATION)

        // the core declares the three legacy binary formats read only
        assertEditing("doc-editable", docTestFile, EditingKind.NONE)
        assertEditing("ppt-editable", pptTestFile, EditingKind.NONE)
        assertEditing("xls-editable", xlsTestFile, EditingKind.NONE)
    }

    /** Text-to-speech is offered by this answer. */
    @Test
    fun testOnlyFilesWithTextAreReadAloud() {
        for (file in listOf(testFile, spreadsheetTestFile, pdfTestFile)) {
            coreLoader.host("has-text", file.absolutePath)
            Assert.assertTrue(file.name, coreLoader.hasText)
        }

        val image = File(cacheDir(), "pixel.png")
        val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        extracted += image

        coreLoader.host("has-no-text", image.absolutePath)
        Assert.assertFalse(coreLoader.hasText)
    }

    private fun assertEditing(prefix: String, file: File, expected: EditingKind) {
        coreLoader.host(prefix = prefix, inputPath = file.absolutePath, askEditing = true)

        Assert.assertEquals(
            "what the core lets the user change in ${file.name}",
            expected,
            coreLoader.editing,
        )
    }

    @Test
    fun testPasswordProtectedDocumentWithoutPassword() {
        Assert.assertThrows(OdrException.FileEncrypted::class.java) {
            coreLoader.host(
                prefix = "password-test-no-pw",
                inputPath = passwordTestFile.absolutePath,
            )
        }
    }

    @Test
    fun testPasswordProtectedDocumentWithWrongPassword() {
        Assert.assertThrows(OdrException::class.java) {
            coreLoader.host(
                prefix = "password-test-wrong-pw",
                inputPath = passwordTestFile.absolutePath,
                password = "wrongpassword",
            )
        }
    }

    @Test
    fun testPasswordProtectedDocumentWithCorrectPassword() {
        val views =
            coreLoader.host(
                prefix = "password-test-correct-pw",
                inputPath = passwordTestFile.absolutePath,
                password = "passwort",
            )
        Assert.assertFalse("the decrypted document should produce a view", views.isEmpty())
    }

    @Test
    fun testDecryptedDocumentIsEditable() {
        coreLoader.host(
            prefix = "password-test-editable",
            inputPath = passwordTestFile.absolutePath,
            password = "passwort",
            askEditing = true,
        )

        Assert.assertEquals(EditingKind.DOCUMENT, coreLoader.editing)
    }

    @Test
    fun testDecryptedWorkbookIsSavedWithItsPassword() {
        coreLoader.host(
            prefix = "password-xlsx",
            inputPath = encryptedXlsxTestFile.absolutePath,
            password = "password",
            askEditing = true,
        )

        Assert.assertEquals(EditingKind.SHEET, coreLoader.editing)

        val result =
            coreLoader.writeEdits(
                encryptedXlsxTestFile.absolutePath,
                "password",
                null,
                EditingKind.SHEET,
                """{"version":3,"ops":[{"op":"insertRows","sheet":0,"row":0,"count":1}]}""",
                File(cacheDir(), "password-xlsx-result").path,
            )
        Odr.open(result.absolutePath).use { Assert.assertTrue(it.passwordEncrypted()) }

        result.delete()
    }

    /**
     * An encrypted `.doc` says so rather than failing as a parse error, and odrcore has no way into
     * it, so [CoreLoader.host] refuses it instead of raising a prompt no password can close.
     */
    @Test
    fun testEncryptedLegacyDocument() {
        Assert.assertThrows(CoreLoader.UndecryptableFile::class.java) {
            coreLoader.host(
                prefix = "encrypted-doc",
                inputPath = encryptedDocTestFile.absolutePath,
            )
        }

        // and a password does not get it any further
        Assert.assertThrows(CoreLoader.UndecryptableFile::class.java) {
            coreLoader.host(
                prefix = "encrypted-doc-pw",
                inputPath = encryptedDocTestFile.absolutePath,
                password = "passwort",
            )
        }
    }

    /** The refusal is per format, so an odf document odrcore can decrypt still prompts. */
    @Test
    fun testEncryptedOdfDocumentStillPrompts() {
        Assert.assertThrows(OdrException.FileEncrypted::class.java) {
            coreLoader.host(
                prefix = "encrypted-odt-prompts",
                inputPath = passwordTestFile.absolutePath,
            )
        }
    }

    /** A pdf saved along with the http response that delivered it. */
    @Test
    fun testPdfBehindOtherData() {
        val prefixed = File(cacheDir(), "http-prefixed.pdf")
        prefixed.writeBytes(HTTP_PREAMBLE.toByteArray() + pdfTestFile.readBytes())

        coreLoader.host(prefix = "http-prefixed", inputPath = prefixed.path)

        Assert.assertEquals(FileType.PORTABLE_DOCUMENT_FORMAT, coreLoader.fileType)
    }

    /** A long http response header. */
    @Test
    fun testPdfFarBehindOtherData() {
        val prefixed = File(cacheDir(), "far-prefixed.tmp")
        prefixed.writeBytes(HTTP_PREAMBLE.repeat(20).toByteArray() + pdfTestFile.readBytes())

        coreLoader.host(prefix = "far", inputPath = prefixed.path)

        Assert.assertEquals(FileType.PORTABLE_DOCUMENT_FORMAT, coreLoader.fileType)
    }

    @Test
    fun testJpegWithColourProfileFirst() {
        val jpeg = ByteArrayOutputStream()
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            .compress(Bitmap.CompressFormat.JPEG, 100, jpeg)
        val start = byteArrayOf(0xFF.toByte(), 0xD8.toByte())
        val profile =
            byteArrayOf(0xFF.toByte(), 0xE2.toByte(), 0, 14) + "ICC_PROFILE\u0000".toByteArray()
        val photo = File(cacheDir(), "photo.tmp")
        photo.writeBytes(start + profile + jpeg.toByteArray().drop(2))

        coreLoader.host(prefix = "photo", inputPath = photo.path)

        Assert.assertEquals(FileType.JPEG, coreLoader.fileType)
    }

    /** A provider may cut a long name inside an emoji. */
    @Test
    fun testNameWithHalfAnEmoji() {
        val cached = File(cacheDir(), "half-emoji.tmp")
        cached.writeText("# Title\n")

        coreLoader.host(prefix = "emoji", inputPath = cached.path, filename = "notes\uD83D.md")

        Assert.assertEquals(FileType.MARKDOWN, coreLoader.fileType)
    }

    /** A cached copy has lost its name, and nothing else tells Markdown from text. */
    @Test
    fun testMarkdownIsToldByItsName() {
        val cached = File(cacheDir(), "cached-file.tmp")
        cached.writeText("# Title\n\nSome *text*.\n")

        coreLoader.host(prefix = "unnamed", inputPath = cached.path)
        Assert.assertEquals(FileType.TEXT_FILE, coreLoader.fileType)

        coreLoader.host(prefix = "named", inputPath = cached.path, filename = "notes.MD")
        Assert.assertEquals(FileType.MARKDOWN, coreLoader.fileType)
    }

    /** Nothing else keeps binary data out of the text view. */
    @Test
    fun testBinaryDataIsNotText() {
        val withNul = ByteArray(4096) { (it * 31 % 256).toByte() }
        val withoutNul = Random(1).nextBytes(4096).filter { it != 0.toByte() }.toByteArray()

        for (bytes in listOf(withNul, withoutNul)) {
            val binary = File(cacheDir(), "data.bin")
            binary.writeBytes(bytes)

            Assert.assertThrows(OdrException.UnknownFileType::class.java) {
                Odr.mimetype(binary.path)
            }
            Assert.assertThrows(OdrException.UnknownFileType::class.java) {
                coreLoader.host(prefix = "binary", inputPath = binary.path)
            }
            Assert.assertThrows(OdrException::class.java) {
                coreLoader.host("binary", inputPath = binary.path, filename = "data.txt")
            }
        }
    }

    /** The core would read it as text, and show a blank page for an empty odt. */
    @Test
    fun testEmptyFileIsRejected() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val empty = File(cacheDir(), "empty.odt")
        empty.writeBytes(ByteArray(0))

        Assert.assertThrows(FileNotFoundException::class.java) {
            FileIdentifier(CrashManager()).identify(context, Uri.fromFile(empty), empty)
        }
    }

    /** A name never overrides what the bytes say. */
    @Test
    fun testWhatTheFileIsCalledDoesNotOverrideARealFormat() {
        coreLoader.host(
            prefix = "odt-called-markdown",
            inputPath = testFile.absolutePath,
            filename = "letter.md",
        )

        Assert.assertEquals(FileType.OPENDOCUMENT_TEXT, coreLoader.fileType)
    }

    /**
     * A cut sheet says how much of it was written. Generated rather than shipped, since
     * `SpreadsheetBudget` answers per device.
     */
    @Test
    fun aSheetPastTheBudgetSaysWhatItLeftOut() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val budget = SpreadsheetBudget.cells(context)

        val columns = 10
        val expectedRows = (budget / columns).toInt()
        val rows = expectedRows + 500

        val views =
            coreLoader.host(
                prefix = "big-sheet",
                inputPath = generateCsv(rows, columns).absolutePath,
            )

        val cut =
            checkNotNull(views.first().sheetCut) { "a sheet past the budget should report a cut" }

        Assert.assertEquals("every row written should be counted", rows, cut.contentRows)
        Assert.assertEquals(columns, cut.contentColumns)
        Assert.assertEquals("the budget decides the rows", expectedRows, cut.renderedRows)
        Assert.assertEquals("a narrow sheet loses no columns", columns, cut.renderedColumns)
    }

    /** The other side of it: a sheet written whole reports nothing to say. */
    @Test
    fun aSheetInsideTheBudgetReportsNoCut() {
        val views =
            coreLoader.host(
                prefix = "whole-sheet",
                inputPath = spreadsheetTestFile.absolutePath,
            )

        views.forEach { Assert.assertNull("nothing was cut from " + it.name, it.sheetCut) }
    }

    @Test
    fun testSpreadsheetSheetNames() {
        val views =
            coreLoader.host(
                prefix = "spreadsheet-test",
                inputPath = spreadsheetTestFile.absolutePath,
            )

        Assert.assertEquals("ODS file should contain 3 sheets", 3, views.size)

        Assert.assertEquals("First sheet should be named 'hey'", "hey", views[0].name)
        Assert.assertEquals("Second sheet should be named 'ho'", "ho", views[1].name)
        Assert.assertEquals("Third sheet should be named 'Sheet3'", "Sheet3", views[2].name)
    }

    /** The core names the view of the whole workbook the same. */
    @Test
    fun testASheetCalledDocumentKeepsItsTab() {
        val workbook = File(cacheDir(), "sheet-called-document.ods")
        extracted += workbook
        Odr.open(spreadsheetTestFile.absolutePath).use { file ->
            file.asDocumentFile().document().use {
                it.edit(
                    """{"version":3,"ops":[{"op":"insertSheet","index":1,"name":"document"}]}"""
                )
                it.save(workbook.path)
            }
        }
        val names = listOf("hey", "document", "ho", "Sheet3")

        val views = coreLoader.host("called-document", workbook.path)
        Assert.assertEquals(names, views.map { it.name })

        val whole = coreLoader.host("called-document-whole", workbook.path, askEditing = true)
        Assert.assertEquals(1, whole.size)
        Assert.assertEquals(names, coreLoader.workbook?.map { it.name })
    }

    companion object {

        private var sharedLoader: CoreLoader? = null

        // extracted once for the whole class: nothing here writes to a fixture
        private val extracted = mutableListOf<File>()

        private lateinit var testFile: File
        private lateinit var passwordTestFile: File
        private lateinit var spreadsheetTestFile: File
        private lateinit var docxTestFile: File
        private lateinit var pptxTestFile: File
        private lateinit var docTestFile: File
        private lateinit var pptTestFile: File
        private lateinit var xlsTestFile: File
        private lateinit var encryptedDocTestFile: File
        private lateinit var encryptedXlsxTestFile: File
        private lateinit var pdfTestFile: File

        private val SLIDE_ID = Regex("""data-odr-page="(\d+)"""")
        private val SLIDE_START = Regex("""<[^>]*data-odr-page=""")
        private val TAG = Regex("<[^>]*>")
        private val DIGITS = Regex("\\d")

        /** The address the editable render puts on a run of text. */
        private val RUN_ID = Regex("""<x-s[^>]*data-odr-id="(\d+)"""")

        private const val EDITED = "Edited by CoreTest"

        /** The address of nothing. */
        private const val NO_ID = "99999999"

        /** What a document saved straight out of a browser carries in front of itself. */
        private const val HTTP_PREAMBLE =
            "HTTP/1.0 200 OK\r\n" +
                "Cache-Control:       no-cache, private\r\n" +
                "Content-Disposition: inline\r\n" +
                "Content-Type:        application/pdf\r\n\r\n"

        // @JvmStatic because junit requires @BeforeClass / @AfterClass to be static
        @JvmStatic
        @BeforeClass
        fun extractTestFiles() {
            testFile = extract("test.odt")
            passwordTestFile = extract("password-test.odt")
            spreadsheetTestFile = extract("spreadsheet-test.ods")
            docxTestFile = extract("style-various-1.docx")
            pptxTestFile = extract("style-various-1.pptx")
            docTestFile = extract("11KB.doc")
            pptTestFile = extract("style-various-1.ppt")
            xlsTestFile = extract("file_example_XLS_10.xls")
            encryptedDocTestFile = extract("encrypted.doc")
            encryptedXlsxTestFile = extract("encrypted.xlsx")
            pdfTestFile = extract("dummy.pdf")
        }

        @JvmStatic
        @AfterClass
        fun cleanupTestFiles() {
            extracted.forEach { it.delete() }
            extracted.clear()
        }

        @JvmStatic
        @BeforeClass
        fun startServer() {
            val appCtx = InstrumentationRegistry.getInstrumentation().targetContext

            // every test here calls host() straight, so all initialize has to do is start the
            // core and its server
            val loader = CoreLoader(appCtx)
            sharedLoader = loader
            loader.initialize(CrashManager())
        }

        @JvmStatic
        @AfterClass
        fun stopServer() {
            sharedLoader?.close()
            sharedLoader = null
        }

        private fun cacheDir(): File =
            InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

        /** A csv of [rows] x [columns] cells, each one a short string. */
        private fun generateCsv(rows: Int, columns: Int): File {
            val target = File(cacheDir(), "generated-sheet.csv")

            target.bufferedWriter().use { writer ->
                for (row in 1..rows) {
                    for (column in 1..columns) {
                        if (column > 1) {
                            writer.write(",")
                        }

                        writer.write("r")
                        writer.write(row.toString())
                        writer.write("c")
                        writer.write(column.toString())
                    }

                    writer.write("\n")
                }
            }
            extracted += target

            return target
        }

        private fun extract(name: String): File {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val target = File(instrumentation.targetContext.cacheDir, name)

            instrumentation.context.assets.open(name).use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output) }
            }
            extracted += target

            return target
        }
    }
}
