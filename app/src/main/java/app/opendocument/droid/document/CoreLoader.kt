package app.opendocument.droid.document

import android.content.Context
import android.net.Uri
import android.util.Log
import app.opendocument.core.DecodedFile
import app.opendocument.core.Document
import app.opendocument.core.DocumentType
import app.opendocument.core.EncryptionState
import app.opendocument.core.File as CoreFile
import app.opendocument.core.FileType
import app.opendocument.core.Html
import app.opendocument.core.HtmlColorScheme
import app.opendocument.core.HtmlConfig
import app.opendocument.core.HtmlEditingScope
import app.opendocument.core.HtmlPageLayout
import app.opendocument.core.HtmlView
import app.opendocument.core.HtmlViewKind
import app.opendocument.core.HttpServer
import app.opendocument.core.Odr
import app.opendocument.core.OdrException
import app.opendocument.core.TableDimensions
import app.opendocument.droid.R
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.settings.PageByPageSetting
import app.opendocument.droid.settings.PaginationSetting
import app.opendocument.droid.settings.TextSizeSetting
import app.opendocument.droid.ui.widget.PageBridge
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray
import org.json.JSONObject

/**
 * Loads documents through odrcore and publishes them on a local http server.
 *
 * Each has an http server of its own while it lives, so that two documents show side by side.
 */
class CoreLoader(private val context: Context) {

    private lateinit var crashManager: CrashManager

    private var hosted: SharedServer? = null

    /** The file type core actually opened. */
    var fileType: FileType = FileType.UNKNOWN
        private set

    private var lastDocumentType: DocumentType = DocumentType.UNKNOWN

    /** What the user can change in the document [host] last opened with `askEditing`. */
    var editing: EditingKind = EditingKind.NONE
        private set

    /** The page size of the document [host] last opened, where it has one. */
    var pageSize: PageSize? = null
        private set

    /** The language the document [host] last opened states, as a BCP 47 tag. */
    var locale: String? = null
        private set

    /**
     * The sheets of the workbook [host] last opened, where one page holds all of them: an editable
     * one, so that sheets can be added, moved and deleted. Null where each has a page of its own.
     */
    var workbook: List<HostedView>? = null
        private set

    /** Whether what [host] last opened has text to read aloud, which an image has not. */
    var hasText: Boolean = false
        private set

    /** The picture the document [host] last opened carries, unless it was locked. */
    var thumbnail: ByteArray? = null
        private set

    /**
     * Whether the core reads what [host] last opened as a document rather than only showing it -
     * true of csv and markdown as well as the document formats, false of an image or an archive.
     */
    val readsAsDocument: Boolean
        get() = lastDocumentType != DocumentType.UNKNOWN

    fun initialize(crashManager: CrashManager) {
        this.crashManager = crashManager

        Log.i(TAG, "odrcore " + Odr.identify())

        try {
            server()
        } catch (e: NetworkDenied) {
            // the first document asks again, and says so if it is still refused
            Log.w(TAG, "core server denied a socket", e)
        }
    }

    /**
     * Renders [file] under a unique URL prefix, replacing the previous translation. Core exceptions
     * propagate to [DocumentLoader].
     */
    fun render(request: DocumentRequest, file: IdentifiedFile): LoadedDocument {
        val cachedFile =
            checkNotNull(FileCache.getCacheFile(context, file.cacheUri)) {
                "not a cached file: " + file.cacheUri
            }

        val singlePage = PageByPageSetting.isEnabled(context, file.mimeType)

        val views =
            host(
                prefix = "odr" + renderCount.getAndIncrement(),
                inputPath = cachedFile.path,
                password = request.password,
                // a text shown a page at a time needs its pages, whatever the borders say
                paging = PaginationSetting.isEnabled(context) || singlePage,
                singlePage = singlePage,
                askEditing = true,
                filename = file.filename,
                textScale = TextSizeSetting.scale(context),
            )

        val parts = workbook ?: views

        return LoadedDocument(
            request,
            file,
            parts.map { it.name },
            views.map { Uri.parse(it.url) },
            parts.map { it.sheetCut },
            editing,
            readsAsDocument,
            hasText,
            pageSize,
            locale,
            singlePage,
            workbook != null,
        )
    }

    /**
     * Publishes [inputPath] under [prefix]. [singlePage] shows one page at a time; [askEditing]
     * enables editor support; [filename] is the document's own name. [textScale] is the size the
     * text of a text document opens at.
     */
    fun host(
        prefix: String,
        inputPath: String,
        password: String? = null,
        paging: Boolean = false,
        singlePage: Boolean = false,
        askEditing: Boolean = false,
        filename: String? = null,
        textScale: Float = 1f,
    ): List<HostedView> {
        val server = server().server

        Log.i(TAG, "host file")

        server.clear()

        val file = openDecrypted(inputPath, password, filename)

        Log.i(TAG, "type=" + Odr.fileTypeToString(file.fileType()))

        // the type it opened as, which a markdown file read by its name is not the mime type of
        fileType = file.fileType()
        lastDocumentType = Odr.documentTypeByFileType(fileType) ?: DocumentType.UNKNOWN
        hasText = file.capabilities().translateText
        thumbnail = if (password == null) thumbnailOf(file) else null

        // one decode for every question
        val document = if (askEditing) documentOf(file) else null
        var wholeWorkbook = false
        document.use {
            editing = if (askEditing) editingOf(file, it) else EditingKind.NONE
            locale = it?.locale()
            wholeWorkbook =
                it != null && editing == EditingKind.SHEET && file.isDocumentFile && fitsOnePage(it)
        }

        val htmlConfig = HtmlConfig()
        htmlConfig.embedImages = false
        htmlConfig.embedShippedResources = true
        htmlConfig.relativeResourcePaths = false
        htmlConfig.textDocumentMargin = paging
        htmlConfig.textDocumentPagination = paging
        // drawn once at the reader's size; the page's odr.setTextScale changes it after that
        htmlConfig.textScale = textScale.toDouble()
        htmlConfig.pageLayout =
            if (singlePage || wholeWorkbook) HtmlPageLayout.SINGLE else HtmlPageLayout.CONTINUOUS
        // a page at a time fills the view, without the column's gaps, margins and shadows
        htmlConfig.pageBorders = !singlePage
        htmlConfig.textDocumentPageBorders = !singlePage

        // the mode starts off; a pdf page carries odr.annotation without it
        htmlConfig.editable = editing != EditingKind.ANNOTATION && Features.offersEditing(editing)

        // lite: the page refuses the rest with outOfScope, and DocumentFragment offers pro
        htmlConfig.editingScope =
            if (Features.advancedEditing) HtmlEditingScope.DOCUMENT else HtmlEditingScope.PARAGRAPH

        htmlConfig.editingFramePrompt = context.getString(R.string.edit_frame_prompt)

        // every odr.on* callback, as one json string to PageBridge.postMessage
        htmlConfig.hostMessageHandler = PageBridge.HOST_MESSAGE_HANDLER

        // a phone has no double click to spare, and the pointer is not asked: a WebView answers
        // that one as a mouse on an emulator
        htmlConfig.sheetEditOnClick = true

        // an armed tool marks each selection as it is made: a tap elsewhere would lose it
        htmlConfig.pdfAnnotationMarkOnSelection = true

        // both schemes, each behind prefers-color-scheme, rather than the one it is being read in
        // now: this is decided while translating, and darkening is turned on and off over the open
        // document. PageView.setDarkeningAllowed picks between them
        htmlConfig.colorScheme = HtmlColorScheme.SYSTEM

        // lay out only the lines, pages, rows and slides near the viewport, and load the parts of
        // a view after the first as the reader comes near. An editable render stays whole
        htmlConfig.lazyLayout = true
        htmlConfig.lazyLoading = true

        // stated rather than inherited, and this device's answer - see SpreadsheetBudget
        htmlConfig.spreadsheetLimit =
            TableDimensions(SpreadsheetBudget.ROWS, SpreadsheetBudget.COLUMNS)
        htmlConfig.spreadsheetCellLimit = SpreadsheetBudget.cells(context)
        htmlConfig.spreadsheetLimitByContent = true

        val service = Html.translate(file, htmlConfig)
        server.connectService(service, prefix)

        val views = service.listViews()
        val parts = selectViews(file, views)
        pageSize = parts.firstOrNull()?.pageSize()?.let { PageSize.ofPoints(it.width, it.height) }

        val hosted = parts.map { hosted(prefix, it) }
        val whole = views.firstOrNull { it.kind() == HtmlViewKind.DOCUMENT }
        workbook = if (wholeWorkbook && whole != null) hosted else null

        return if (workbook == null || whole == null) hosted
        else listOf(HostedView(whole.name(), urlOf(prefix, whole), null))
    }

    private fun hosted(prefix: String, view: HtmlView): HostedView {
        Log.i(TAG, "view name=" + view.name() + " path=" + view.path())

        return HostedView(
            view.name(),
            urlOf(prefix, view),
            view.sheetCut()?.let {
                SheetCut(it.content.rows, it.content.columns, it.rendered.rows, it.rendered.columns)
            },
        )
    }

    private fun urlOf(prefix: String, view: HtmlView): String =
        "http://$SERVER_URL_HOST:${server().port}/file/$prefix/" + view.path()

    /** Whether all sheets of [workbook] together stay within what one page can hold. */
    private fun fitsOnePage(workbook: Document): Boolean {
        val budget = SpreadsheetBudget.cells(context)
        val limit = TableDimensions(SpreadsheetBudget.ROWS, SpreadsheetBudget.COLUMNS)
        var cells = 0L
        for (sheet in workbook.rootElement().children()) {
            val content = sheet.asSheet().content(limit)
            cells += content.rows.toLong() * content.columns
            if (cells > budget) {
                return false
            }
        }

        return true
    }

    /** The document with [payload] from the page applied, written to a file of ours, or null. */
    fun writeEdits(
        request: DocumentRequest,
        file: IdentifiedFile,
        kind: EditingKind,
        payload: String,
        onDropped: () -> Unit = {},
    ): File? {
        try {
            val cachedFile =
                checkNotNull(FileCache.getCacheFile(context, file.cacheUri)) {
                    "not a cached file: " + file.cacheUri
                }

            return writeEdits(
                cachedFile.path,
                request.password,
                file.filename,
                kind,
                payload,
                File(FileCache.getCacheDirectory(cachedFile), "edited").path,
                onDropped,
            )
        } catch (e: Throwable) {
            crashManager.log(e)

            return null
        }
    }

    /**
     * Opens [inputPath] again, applies [payload] with the call [kind] takes and writes the result
     * to [outputPathPrefix] plus the file type's extension. Never a document held open since the
     * render: a failed edit can leave it half changed. What [password] opened is encrypted with it.
     * [onDropped] runs where the core refused edits and the file is written without them.
     */
    fun writeEdits(
        inputPath: String,
        password: String?,
        filename: String?,
        kind: EditingKind,
        payload: String,
        outputPathPrefix: String,
        onDropped: () -> Unit = {},
    ): File {
        openDecrypted(inputPath, password, filename).use { file ->
            // not Odr.fileTypeToString, which gives names like "ooxml_encrypted"
            val extension = Odr.fileExtensionByFileType(file.fileType())
            val outputFile = File("$outputPathPrefix.$extension")

            when (kind) {
                EditingKind.NONE,
                EditingKind.ENCRYPTED -> throw IOException("cannot be written back: $inputPath")
                EditingKind.ANNOTATION -> outputFile.writeBytes(file.asPdfFile().annotate(payload))
                EditingKind.TEXT ->
                    file.asTextFile().let { textFile ->
                        textFile.edit(payload)
                        textFile.save(outputFile.path)
                    }
                EditingKind.DOCUMENT,
                EditingKind.SHEET,
                EditingKind.PRESENTATION ->
                    checkNotNull(documentOf(file)) { "not a document: $inputPath" }
                        .use { document ->
                            if (!applyEdits(document, payload)) {
                                onDropped()
                            }
                            if (isDecrypted(file)) {
                                document.save(outputFile.path, checkNotNull(password))
                            } else {
                                document.save(outputFile.path)
                            }
                        }
            }

            return outputFile
        }
    }

    /**
     * What the user can change in [file]. The capabilities are asked first, because they need no
     * decode; the file itself has the final answer.
     */
    private fun editingOf(file: DecodedFile, document: Document?): EditingKind {
        val capabilities = file.capabilities()

        if (file.isPdfFile) {
            return if (capabilities.annotate && file.asPdfFile().isAnnotatable) {
                EditingKind.ANNOTATION
            } else {
                EditingKind.NONE
            }
        }

        if (!capabilities.edit || !capabilities.save) {
            return EditingKind.NONE
        }

        if (file.isTextFile) {
            return if (file.asTextFile().isSavable) EditingKind.TEXT else EditingKind.NONE
        }

        if (document == null || !document.isEditable) {
            return EditingKind.NONE
        }

        // a file opened with its password is only ever written with it again
        if (isDecrypted(file)) {
            if (!document.isSavable(true)) {
                return EditingKind.ENCRYPTED
            }
        } else if (!document.isSavable) {
            return EditingKind.NONE
        }

        return when (document.documentType()) {
            DocumentType.SPREADSHEET -> EditingKind.SHEET
            DocumentType.PRESENTATION -> EditingKind.PRESENTATION
            else -> EditingKind.DOCUMENT
        }
    }

    private fun isDecrypted(file: DecodedFile): Boolean =
        file.encryptionState() == EncryptionState.DECRYPTED

    private fun thumbnailOf(file: DecodedFile): ByteArray? =
        try {
            if (file.isDocumentFile)
                file.asDocumentFile().use { it.thumbnail()?.use { t -> t.read() } }
            else null
        } catch (e: Exception) {
            // a picture is only a nicety; the document opens without one
            Log.w(TAG, "no thumbnail", e)
            null
        }

    /** The document [file] holds: a document file's, the one sheet of a csv, or a markdown text. */
    private fun documentOf(file: DecodedFile): Document? =
        when {
            file.isDocumentFile -> file.asDocumentFile().document()
            file.isCsvFile -> documentOfText { file.asCsvFile().document() }
            file.isMarkdownFile -> documentOfText { file.asMarkdownFile().document() }
            else -> null
        }

    /** Null in an encoding the core cannot decode, which is still shown as plain text. */
    private fun documentOfText(open: () -> Document): Document? =
        try {
            open()
        } catch (e: OdrException) {
            Log.w(TAG, "no document in this text", e)
            null
        }

    private fun server(): SharedServer = hosted ?: takeServer(crashManager).also { hosted = it }

    /**
     * Drops what this loader published and leaves its server, which is never stopped, to the next.
     *
     * Belongs on the thread the loads run on, so it cannot race one in flight.
     */
    fun close() {
        hosted?.let { giveServerBack(it) }
        hosted = null
    }

    /**
     * A translated view of a document, ready to be opened in the WebView. [sheetCut] is set only
     * where the budget cut this view's sheet.
     */
    data class HostedView(val name: String, val url: String, val sheetCut: SheetCut?)

    /** An encrypted file whose format odrcore cannot decrypt, whatever the password. */
    class UndecryptableFile(path: String) : IOException("cannot be decrypted: $path")

    /**
     * The system refuses the app any socket, as GrapheneOS does to an app without the Network
     * permission, so the core server cannot serve the document to the WebView.
     */
    class NetworkDenied(cause: Throwable) : IOException("core server denied a socket", cause)

    companion object {
        /**
         * [inputPath], decrypted with [password] where it is encrypted. [filename] is the
         * document's own, which a cached copy has lost and Markdown is only told by.
         */
        fun openDecrypted(
            inputPath: String,
            password: String?,
            filename: String?,
        ): DecodedFile {
            val file = CoreFile(inputPath, filename).use { Odr.open(it) }

            if (!file.passwordEncrypted()) {
                return file
            }

            // the core's answer, not a list of ours: a legacy .doc, .ppt or .xls has no way in
            // whatever the password, so the prompt would be a dialog that can never close
            if (!file.capabilities().decrypt) {
                throw UndecryptableFile(inputPath)
            }

            if (password == null) {
                throw OdrException.FileEncrypted(inputPath)
            }

            return file.decrypt(password)
        }

        private const val TAG = "CoreLoader"

        /**
         * What the core cannot take back. A payload it refuses after one of them would leave the
         * document half changed.
         */
        private val LASTING_OPERATIONS = setOf("deleteRows", "deleteColumns", "setListStart")

        /**
         * Applies the operations of [payload], and answers whether all went in. The core takes a
         * payload whole or not at all, so after a refusal they go in one by one. A refused
         * operation that only sets a property or a cell is left out alone. After any other, the
         * rest could land in the wrong place, so it is left out too.
         */
        fun applyEdits(document: Document, payload: String): Boolean {
            val operations = JSONObject(payload).getJSONArray("ops")
            val names = List(operations.length()) { operations.getJSONObject(it).getString("op") }

            if (names.none { it in LASTING_OPERATIONS }) {
                try {
                    document.edit(payload)

                    return true
                } catch (e: Exception) {
                    // half of it is in, and must not go in a second time
                    val isHalfDone = e.message.orEmpty().contains("could not be taken back")
                    if (names.isEmpty() || isHalfDone) {
                        throw e
                    }
                    Log.w(TAG, "edits refused", e)
                }
            }

            var complete = true
            for ((index, name) in names.withIndex()) {
                val single =
                    JSONObject()
                        .put("version", 3)
                        .put("ops", JSONArray().put(operations.get(index)))
                try {
                    document.edit(single.toString())
                } catch (e: Exception) {
                    Log.w(TAG, "edit refused: $name", e)
                    complete = false
                    if (!name.startsWith("set") || name == "setText") {
                        break
                    }
                }
            }

            return complete
        }

        /** A server and the port it got. Process exit releases the socket. */
        private class SharedServer(val server: HttpServer, val port: Int)

        /** Counts the renders, so each one publishes under a prefix of its own - see [render]. */
        private val renderCount = AtomicInteger()

        /** The servers no loader has at the moment. */
        private val idleServers = ArrayDeque<SharedServer>()

        // written on a loader's thread, read by PageView on the main thread
        @Volatile private var serverPorts = emptySet<Int>()

        /** Only an active core server may receive the document bridge. */
        fun isHostedUri(uri: Uri): Boolean =
            uri.scheme == "http" &&
                uri.host == SERVER_URL_HOST &&
                uri.port in serverPorts &&
                uri.path?.startsWith("/file/") == true

        /**
         * Binds [server] to the preferred port, falling back to a free port when another edition
         * occupies it.
         */
        private fun bind(server: HttpServer, crashManager: CrashManager): Int {
            try {
                val port = if (serverPorts.isEmpty()) PREFERRED_SERVER_PORT else ANY_PORT
                return server.bind(SERVER_BIND_ADDRESS, port)
            } catch (e: OdrException.ServerSocketDenied) {
                // no other port is going to be granted either
                throw NetworkDenied(e)
            } catch (e: Throwable) {
                crashManager.log(
                    IOException(
                        "core server cannot bind $SERVER_BIND_ADDRESS:$PREFERRED_SERVER_PORT",
                        e,
                    )
                )
            }

            try {
                return server.bind(SERVER_BIND_ADDRESS, ANY_PORT)
            } catch (e: Throwable) {
                crashManager.log(IOException("core server cannot bind any port", e))
            }

            // nothing is bound, so listen() fails too - this port only decides which url the
            // documents that follow are refused at
            return PREFERRED_SERVER_PORT
        }

        @Synchronized
        private fun giveServerBack(shared: SharedServer) {
            shared.server.clear()
            idleServers += shared
        }

        /**
         * An idle server, or a new one. Throws [NetworkDenied] while the system refuses a socket.
         */
        @Synchronized
        private fun takeServer(crashManager: CrashManager): SharedServer {
            idleServers.removeFirstOrNull()?.let {
                return it
            }

            val server = HttpServer()
            val port = bind(server, crashManager)
            serverPorts = serverPorts + port

            Thread {
                try {
                    server.listen()
                } catch (e: Throwable) {
                    crashManager.log(e)
                }
            }
                .also {
                    // daemon so it cannot keep the process alive: it is never asked to stop
                    it.isDaemon = true
                    it.name = "odr-http-server"
                    it.start()
                }

            return SharedServer(server, port)
        }

        /** The loopback address the server binds to. */
        private const val SERVER_BIND_ADDRESS = "127.0.0.1"

        /**
         * The host the served pages are addressed by, deliberately not [SERVER_BIND_ADDRESS]:
         * res/xml/network_security_config.xml permits cleartext http for the domain "localhost"
         * only, so a page loaded from "http://127.0.0.1:..." never reaches the WebView.
         */
        private const val SERVER_URL_HOST = "localhost"

        /** What a bind asks for when any free port will do. */
        private const val ANY_PORT = 0

        /**
         * The port the server prefers. Only a preference: it is hardcoded and therefore shared with
         * the other flavor, so it is not always free. See [bind].
         */
        const val PREFERRED_SERVER_PORT: Int = 29665

        /**
         * Spreadsheets show one tab per sheet; every other format only shows the view of all of it,
         * without tabs. That one is told by its kind: a sheet can have any name.
         */
        private fun selectViews(file: DecodedFile, views: List<HtmlView>): List<HtmlView> {
            val isSpreadsheet =
                file.isDocumentFile &&
                    file.asDocumentFile().documentType() == DocumentType.SPREADSHEET
            if (isSpreadsheet) {
                return views.filter { it.kind() != HtmlViewKind.DOCUMENT }
            }

            return views.filter { it.kind() == HtmlViewKind.DOCUMENT }.ifEmpty { views }
        }
    }
}
