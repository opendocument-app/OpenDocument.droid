package app.opendocument.droid.document

import android.content.Context
import android.util.Log
import app.opendocument.core.DecodedFile
import app.opendocument.core.Document
import app.opendocument.core.DocumentType
import app.opendocument.core.Html
import app.opendocument.core.HtmlColorScheme
import app.opendocument.core.HtmlConfig
import app.opendocument.core.HtmlEditingScope
import app.opendocument.core.HtmlPageLayout
import app.opendocument.core.HtmlView
import app.opendocument.core.HtmlViewKind
import app.opendocument.core.Odr
import app.opendocument.core.TableDimensions
import app.opendocument.droid.R
import app.opendocument.droid.nonfree.CrashManager
import app.opendocument.droid.nonfree.Features
import app.opendocument.droid.settings.PageByPageSetting
import app.opendocument.droid.settings.PaginationSetting
import app.opendocument.droid.settings.TextSizeSetting
import app.opendocument.droid.ui.widget.PageBridge
import java.util.concurrent.atomic.AtomicInteger

/**
 * Loads documents through odrcore and publishes them on a local http server.
 *
 * Each has an http server of its own while it lives, so that two documents show side by side.
 */
class CoreLoader(private val context: Context, private val crashManager: CrashManager) {

    private var server: CoreServer? = null

    /** Loads the core and starts its server, ahead of the first document. */
    fun initialize() {
        Log.i(TAG, "odrcore " + Odr.identify())

        try {
            server()
        } catch (e: CoreServer.NetworkDenied) {
            // the first document asks again, and says so if it is still refused
            Log.w(TAG, "core server denied a socket", e)
        }
    }

    /**
     * Renders [file] under a unique URL prefix, replacing the previous translation. Core exceptions
     * propagate to [DocumentLoader].
     */
    fun render(request: DocumentRequest, file: IdentifiedFile): HostedDocument {
        val cachedFile =
            checkNotNull(FileCache.getCacheFile(context, file.cacheUri)) {
                "not a cached file: " + file.cacheUri
            }

        val singlePage = PageByPageSetting.isEnabled(context, file.mimeType)

        return host(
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
    ): HostedDocument {
        val server = server()

        Log.i(TAG, "host file")

        server.clear()

        val file = CoreFiles.openDecrypted(inputPath, password, filename)
        // the type it opened as, which a markdown file read by its name is not the mime type of
        val fileType = file.fileType()

        Log.i(TAG, "type=" + Odr.fileTypeToString(fileType))

        var editing = EditingKind.NONE
        var locale: String? = null
        var fitsOnePage = false
        if (askEditing) {
            // one decode for every question
            CoreFiles.documentOf(file).use {
                editing = editingOf(file, it)
                locale = it?.locale()
                fitsOnePage =
                    it != null &&
                        editing == EditingKind.SHEET &&
                        file.isDocumentFile &&
                        fitsOnePage(it)
            }
        }

        val config = htmlConfig(editing, paging, singlePage, fitsOnePage, textScale)
        val service = Html.translate(file, config)
        server.publish(service, prefix)

        val views = service.listViews()
        val parts = selectViews(file, views)
        val hostedParts = parts.map { hosted(prefix, it) }
        val workbook =
            if (fitsOnePage) views.firstOrNull { it.kind() == HtmlViewKind.DOCUMENT } else null

        return HostedDocument(
            views = if (workbook != null) listOf(hosted(prefix, workbook)) else hostedParts,
            sheets = if (workbook != null) hostedParts else null,
            fileType = fileType,
            editing = editing,
            hasText = file.capabilities().translateText,
            pageSize =
                parts.firstOrNull()?.pageSize()?.let { PageSize.ofPoints(it.width, it.height) },
            locale = locale,
            singlePage = singlePage,
            thumbnail = if (password == null) thumbnailOf(file) else null,
        )
    }

    private fun htmlConfig(
        editing: EditingKind,
        paging: Boolean,
        singlePage: Boolean,
        wholeWorkbook: Boolean,
        textScale: Float,
    ): HtmlConfig {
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
        htmlConfig.editable = editing != EditingKind.ANNOTATION && editing.isEditable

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

        return htmlConfig
    }

    private fun hosted(prefix: String, view: HtmlView): HostedView {
        Log.i(TAG, "view name=" + view.name() + " path=" + view.path())

        return HostedView(
            view.name(),
            server().urlOf(prefix, view.path()),
            view.sheetCut()?.let {
                SheetCut(it.content.rows, it.content.columns, it.rendered.rows, it.rendered.columns)
            },
        )
    }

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
        if (CoreFiles.isDecrypted(file)) {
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

    private fun server(): CoreServer = server ?: CoreServer.take(crashManager).also { server = it }

    /**
     * Drops what this loader published and leaves its server, which is never stopped, to the next.
     *
     * Belongs on the thread the loads run on, so it cannot race one in flight.
     */
    fun close() {
        server?.giveBack()
        server = null
    }

    companion object {
        private const val TAG = "CoreLoader"

        /** Counts the renders, so each one publishes under a prefix of its own - see [render]. */
        private val renderCount = AtomicInteger()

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
