package app.opendocument.droid.ui.document

import android.content.Context
import app.opendocument.core.DocumentType
import app.opendocument.core.Odr
import app.opendocument.droid.R
import app.opendocument.droid.document.EditingKind
import app.opendocument.droid.document.LoadedDocument
import app.opendocument.droid.settings.DocumentDarkening
import app.opendocument.droid.settings.NightModeSetting
import app.opendocument.droid.settings.PageByPageSetting
import app.opendocument.droid.settings.PaginationSetting
import app.opendocument.droid.ui.support.SupportOffers
import app.opendocument.droid.ui.widget.DocumentAction
import app.opendocument.droid.ui.widget.DocumentActions

/** Which actions [document] takes, as it is shown now. */
class DocumentMenu(
    private val context: Context,
    private val support: SupportOffers,
    private val document: LoadedDocument,
    /** A wide window has the sheets as tabs already. */
    private val isWide: Boolean,
    /** The page's own answer, or null where it has no text size. */
    private val textScale: Float?,
) {

    private val mimeType: String?
        get() = document.file.mimeType

    /**
     * Edit above Search, not below it: Search is offered for every document and Edit is not, so
     * this is the order that keeps the button nearest the thumb the same one throughout.
     */
    val buttons: List<DocumentActions.Item>
        get() = listOfNotNull(edit(), DocumentActions.Item(DocumentAction.SEARCH))

    val menu: DocumentActions.Menu
        get() =
            DocumentActions.Menu(
                file =
                    listOf(
                        DocumentActions.Item(DocumentAction.SHARE),
                        DocumentActions.Item(DocumentAction.PRINT),
                        DocumentActions.Item(DocumentAction.OPEN_WITH),
                        DocumentActions.Item(DocumentAction.SAVE),
                    ),
                reading =
                    listOfNotNull(
                        overview(),
                        DocumentActions.Item(DocumentAction.TTS).takeIf { document.hasText },
                        DocumentActions.Item(DocumentAction.PRESENT).takeIf { isPresentation() },
                        DocumentActions.Item(DocumentAction.OPEN_ANOTHER),
                        DocumentActions.Item(DocumentAction.FULLSCREEN),
                    ),
                look =
                    listOfNotNull(
                        DocumentActions.Item(
                            DocumentAction.NIGHT_MODE,
                            checked = NightModeSetting.isNight(context),
                        ),
                        pageBorders(),
                        pageByPage(),
                        keepLight(),
                    ),
                support = support(),
                textScale = textScale,
            )

    /**
     * Whether editing is on offer is the core's answer, not a list of formats kept here: it knows
     * which of the documents it renders it can also write back.
     */
    private fun edit(): DocumentActions.Item? =
        when (document.editing) {
            EditingKind.NONE -> null
            // shown dimmed rather than hidden, so the reader learns why it does not edit
            EditingKind.ENCRYPTED ->
                DocumentActions.Item(DocumentAction.EDIT_ENCRYPTED, dimmed = true)
            EditingKind.ANNOTATION ->
                DocumentActions.Item(DocumentAction.EDIT, label = R.string.menu_annotate)
            else -> DocumentActions.Item(DocumentAction.EDIT)
        }

    private fun overview(): DocumentActions.Item? =
        OverviewController.kindOf(document)
            ?.takeUnless { it == OverviewController.Kind.SHEETS && isWide }
            ?.let { DocumentActions.Item(DocumentAction.OVERVIEW, label = it.label) }

    private fun isPresentation(): Boolean {
        val fileType = mimeType?.let { Odr.fileTypeByMimetype(it) } ?: return false

        return Odr.documentTypeByFileType(fileType) == DocumentType.PRESENTATION
    }

    /**
     * odrcore applies them to a text document and nothing else, see [PaginationSetting.affects]. A
     * page on its own has no borders to show.
     */
    private fun pageBorders(): DocumentActions.Item? =
        if (!PaginationSetting.affects(mimeType) || document.singlePage) null
        else
            DocumentActions.Item(
                DocumentAction.PAGE_MARGINS,
                checked = PaginationSetting.isEnabled(context),
            )

    /** A column of pages turned sideways instead, as a book or a score is read. */
    private fun pageByPage(): DocumentActions.Item? =
        if (!PageByPageSetting.affects(mimeType)) null
        else
            DocumentActions.Item(
                DocumentAction.PAGE_BY_PAGE,
                checked = PageByPageSetting.isEnabled(context, mimeType),
            )

    /**
     * Only while the app is dark: below that the webview darkens nothing whatever it is allowed. It
     * is remembered for the kind, not for the file, so it names the kind.
     */
    private fun keepLight(): DocumentActions.Item? =
        if (!NightModeSetting.isNight(context)) null
        else
            DocumentActions.Item(
                DocumentAction.DOCUMENT_DARKENING,
                label =
                    when (DocumentDarkening.kindOf(mimeType)) {
                        DocumentDarkening.Kind.PDF -> R.string.menu_pdfs_light
                        DocumentDarkening.Kind.IMAGE -> R.string.menu_images_light
                        DocumentDarkening.Kind.DOCUMENT -> R.string.menu_documents_light
                    },
                checked = !DocumentDarkening.isAllowed(context, mimeType),
            )

    /**
     * Lite's pass and foss's sponsors; pro has paid. During the trial it is one label that counts
     * the days left, as on ios.
     */
    private fun support(): DocumentActions.Item? {
        if (!support.isOffered) {
            return null
        }

        val days = support.trialDaysLeft
        return DocumentActions.Item(
            DocumentAction.SUPPORT,
            text =
                days?.let { context.resources.getQuantityString(R.plurals.trial_counter, it, it) },
        )
    }
}
