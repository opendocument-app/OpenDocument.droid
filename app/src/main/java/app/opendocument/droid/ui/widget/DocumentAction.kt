package app.opendocument.droid.ui.widget

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import app.opendocument.droid.R

/** What can be done with the open document, and how it is shown unless its place says otherwise. */
enum class DocumentAction(@param:StringRes val label: Int, @param:DrawableRes val icon: Int) {
    SEARCH(R.string.menu_search, R.drawable.ic_search),
    EDIT(R.string.menu_edit, R.drawable.ic_edit),
    /** Only says why there is no editing. */
    EDIT_ENCRYPTED(R.string.menu_edit, R.drawable.ic_edit),
    SHARE(R.string.menu_share, R.drawable.ic_share),
    PRINT(R.string.menu_cloud_print, R.drawable.ic_print),
    OPEN_WITH(R.string.menu_open_with, R.drawable.ic_open_in_new),
    SAVE(R.string.action_edit_save, R.drawable.ic_save),
    OVERVIEW(R.string.overview_pages, R.drawable.ic_pages),
    TTS(R.string.menu_tts, R.drawable.ic_volume_up),
    PRESENT(R.string.menu_present, R.drawable.ic_slideshow),
    OPEN_ANOTHER(R.string.open_another, R.drawable.ic_folder_open),
    FULLSCREEN(R.string.menu_fullscreen, R.drawable.ic_fullscreen),
    NIGHT_MODE(R.string.menu_night_mode, R.drawable.ic_lightbulb),
    PAGE_MARGINS(R.string.menu_page_borders, R.drawable.ic_menu_book),
    PAGE_BY_PAGE(R.string.menu_page_by_page, R.drawable.ic_menu_book),
    DOCUMENT_DARKENING(R.string.menu_documents_light, R.drawable.ic_invert_colors),
    SUPPORT(R.string.menu_support, R.drawable.ic_favorite),
}
