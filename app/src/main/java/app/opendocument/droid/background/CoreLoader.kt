package app.opendocument.droid.background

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
import app.opendocument.core.HtmlFontSource
import app.opendocument.core.HtmlPageLayout
import app.opendocument.core.HtmlView
import app.opendocument.core.HttpServer
import app.opendocument.core.Odr
import app.opendocument.core.OdrException
import app.opendocument.core.TableDimensions
import app.opendocument.droid.R
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.ui.widget.PageView
import java.io.File
import java.io.IOException

/**
 * Loads documents through odrcore and publishes them on a local http server.
 *
 * Owns the single http server of the process.
 */
class CoreLoader(private val context: Context) {

    private lateinit var crashManager: CrashManager

    /** The file type core actually opened. */
    var fileType: FileType = FileType.UNKNOWN
        private set

    private var lastDocumentType: DocumentType = DocumentType.UNKNOWN

    /** Counts the renders, so each one publishes under a prefix of its own - see [render]. */
    private var renderCount = 0

    /** What the user can change in the document [host] last opened with `askEditing`. */
    var editing: EditingKind = EditingKind.NONE
        private set

    /** The page size of the document [host] last opened, where it has one. */
    var pageSize: PageSize? = null
        private set

    /** The language the document [host] last opened states, as a BCP 47 tag. */
    var locale: String? = null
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
            startSharedServer(crashManager)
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

        // presenting asks for one page at a time, and so does the setting for a pdf
        val singlePage =
            request.singlePage ||
                (PageByPageSetting.isEnabled(context) && PageByPageSetting.affects(file.mimeType))

        val views =
            host(
                prefix = "odr" + renderCount++,
                inputPath = cachedFile.path,
                password = request.password,
                paging = PaginationSetting.isEnabled(context),
                singlePage = singlePage,
                askEditing = true,
                filename = file.filename,
            )

        return LoadedDocument(
            request,
            file,
            views.map { it.name },
            views.map { Uri.parse(it.url) },
            views.map { it.sheetCut },
            editing,
            readsAsDocument,
            hasText,
            pageSize,
            locale,
            singlePage,
        )
    }

    /**
     * Publishes [inputPath] under [prefix]. [singlePage] shows one page at a time; [askEditing]
     * enables editor support; [filename] is the document's own name.
     */
    fun host(
        prefix: String,
        inputPath: String,
        password: String? = null,
        paging: Boolean = false,
        singlePage: Boolean = false,
        askEditing: Boolean = false,
        filename: String? = null,
    ): List<HostedView> {
        val server = startSharedServer(crashManager)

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
        val paged = lastDocumentType in PAGED_DOCUMENT_TYPES
        val document = if (askEditing || paged) documentOf(file) else null
        document.use {
            editing = if (askEditing) editingOf(file, it) else EditingKind.NONE
            pageSize = if (paged && it != null) pageSizeOf(it) else null
            locale = it?.locale()
        }

        val htmlConfig = HtmlConfig()
        htmlConfig.embedImages = false
        htmlConfig.embedShippedResources = true
        htmlConfig.relativeResourcePaths = false
        htmlConfig.textDocumentMargin = paging
        htmlConfig.textDocumentPagination = paging
        htmlConfig.pageLayout = if (singlePage) HtmlPageLayout.SINGLE else HtmlPageLayout.CONTINUOUS
        // a page at a time fills the view, without the column's gaps, margins and shadows
        htmlConfig.pageBorders = !singlePage

        // the mode starts off; a pdf page carries odr.annotation without it
        htmlConfig.editable = editing != EditingKind.ANNOTATION && Features.offersEditing(editing)

        // lite: the page refuses the rest with outOfScope, and DocumentFragment offers pro
        htmlConfig.editingScope =
            if (Features.advancedEditing) HtmlEditingScope.DOCUMENT else HtmlEditingScope.PARAGRAPH

        htmlConfig.editingFramePrompt = context.getString(R.string.edit_frame_prompt)

        // every odr.on* callback, as one json string to PageView.postMessage
        htmlConfig.hostMessageHandler = PageView.HOST_MESSAGE_HANDLER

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

        // the user's fonts come before the device's, which may have a lesser match
        if (UserFonts.count(context) > 0) {
            htmlConfig.fontSources =
                arrayOf(
                    HtmlFontSource.document(),
                    HtmlFontSource.directory(UserFonts.directory(context).path),
                    HtmlFontSource.system(),
                )
        }

        val service = Html.translate(file, htmlConfig)
        server.connectService(service, prefix)

        return selectViews(file, service.listViews()).map { view ->
            Log.i(TAG, "view name=" + view.name() + " path=" + view.path())
            HostedView(
                view.name(),
                "http://$SERVER_URL_HOST:$sharedServerPort/file/$prefix/" + view.path(),
                view.sheetCut()?.let {
                    SheetCut(
                        it.content.rows,
                        it.content.columns,
                        it.rendered.rows,
                        it.rendered.columns,
                    )
                },
            )
        }
    }

    /**
     * [inputPath], decrypted with [password] where it is encrypted. [filename] is the document's
     * own, which a cached copy has lost and Markdown is only told by.
     */
    private fun openDecrypted(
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

    /** The document with [payload] from the page applied, written to a file of ours, or null. */
    fun writeEdits(
        request: DocumentRequest,
        file: IdentifiedFile,
        kind: EditingKind,
        payload: String,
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
            )
        } catch (e: Throwable) {
            crashManager.log(e)

            return null
        }
    }

    /**
     * Opens [inputPath] again, applies [payload] with the call [kind] takes and writes the result
     * to [outputPathPrefix] plus the file type's extension. Never a document held open since the
     * render: a failed edit can leave it half changed.
     */
    fun writeEdits(
        inputPath: String,
        password: String?,
        filename: String?,
        kind: EditingKind,
        payload: String,
        outputPathPrefix: String,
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
                            document.edit(payload)
                            document.save(outputFile.path)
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

        if (!document.isSavable) {
            return if (file.encryptionState() == EncryptionState.DECRYPTED) EditingKind.ENCRYPTED
            else EditingKind.NONE
        }

        return when (document.documentType()) {
            DocumentType.SPREADSHEET -> EditingKind.SHEET
            DocumentType.PRESENTATION -> EditingKind.PRESENTATION
            else -> EditingKind.DOCUMENT
        }
    }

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

    /** The document [file] holds: a document file's, or the one sheet of a csv. */
    private fun documentOf(file: DecodedFile): Document? =
        when {
            file.isDocumentFile -> file.asDocumentFile().document()
            file.isCsvFile -> file.asCsvFile().document()
            else -> null
        }

    /** The first page's: a presentation has one size, and a drawing seldom more. */
    private fun pageSizeOf(document: Document): PageSize? {
        val root = document.rootElement() ?: return null
        val layout =
            when (document.documentType()) {
                DocumentType.TEXT -> root.asTextRoot()?.pageLayout()
                DocumentType.PRESENTATION -> root.firstChild()?.asSlide()?.pageLayout()
                DocumentType.DRAWING -> root.firstChild()?.asPage()?.pageLayout()
                else -> null
            } ?: return null
        return PageSize.of(
            layout.width?.magnitude,
            layout.width?.unit,
            layout.height?.magnitude,
            layout.height?.unit,
        )
    }

    /**
     * Drops what this loader published and leaves the server itself running - see [sharedServer]
     * for why it is never stopped.
     *
     * Belongs on the thread the loads run on, so it cannot race one in flight.
     */
    fun close() {
        sharedServer?.clear()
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
        private const val TAG = "CoreLoader"

        /** The types the page box of [HtmlConfig] sizes, and so the ones laid out for paper. */
        private val PAGED_DOCUMENT_TYPES =
            setOf(DocumentType.TEXT, DocumentType.PRESENTATION, DocumentType.DRAWING)

        /**
         * Process-wide server. [close] clears its published content; process exit releases the
         * socket.
         */
        private var sharedServer: HttpServer? = null

        // written on the loader thread, read by PageView on the main thread
        @Volatile private var sharedServerPort = PREFERRED_SERVER_PORT

        /** Only the active core server may receive the document bridge. */
        fun isHostedUri(uri: Uri): Boolean =
            uri.scheme == "http" &&
                uri.authority == "$SERVER_URL_HOST:$sharedServerPort" &&
                uri.path?.startsWith("/file/") == true

        /**
         * Binds [server] to the preferred port, falling back to a free port when another edition
         * occupies it.
         */
        private fun bind(server: HttpServer, crashManager: CrashManager): Int {
            try {
                return server.bind(SERVER_BIND_ADDRESS, PREFERRED_SERVER_PORT)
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

        /**
         * Starts [sharedServer] if this is the first loader to ask, or the last one was refused a
         * socket. Throws [NetworkDenied] while the system refuses one.
         */
        @Synchronized
        private fun startSharedServer(crashManager: CrashManager): HttpServer {
            sharedServer?.let {
                return it
            }

            val server = HttpServer()

            sharedServerPort = bind(server, crashManager)
            sharedServer = server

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

            return server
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
         * Spreadsheets show one tab per sheet; every other format only shows the full "document"
         * view without tabs (if the service provides one - e.g. plain text and image files only
         * have a single differently named view).
         */
        private fun selectViews(file: DecodedFile, views: List<HtmlView>): List<HtmlView> {
            val isSpreadsheet =
                file.isDocumentFile &&
                    file.asDocumentFile().documentType() == DocumentType.SPREADSHEET
            if (isSpreadsheet) {
                return views.filter { it.name() != "document" }
            }

            val hasDocumentView = views.any { it.name() == "document" }
            if (hasDocumentView) {
                return views.filter { it.name() == "document" }
            }

            return views
        }
    }
}
