package app.opendocument.droid.ui

import app.opendocument.droid.R
import app.opendocument.droid.document.PrintingManager
import app.opendocument.droid.nonfree.AnalyticsConstants
import app.opendocument.droid.settings.NightModeSetting
import app.opendocument.droid.settings.PaginationSetting
import app.opendocument.droid.ui.activity.DocumentFragment
import app.opendocument.droid.ui.activity.MainActivity
import app.opendocument.droid.ui.widget.DocumentAction

/** Does what the buttons and the menu above a document ask for. */
class DocumentCommands(private val activity: MainActivity) {

    private val analyticsManager = activity.analyticsManager
    private val printingManager = PrintingManager()

    private val fragment: DocumentFragment?
        get() = activity.halves.focused

    fun run(action: DocumentAction) {
        // the one it was asked of, also after a question about its edits
        val fragment = this.fragment

        when (action) {
            DocumentAction.SUPPORT -> {
                analyticsManager.report("menu_support")

                activity.support.offerSupport()
            }

            DocumentAction.SEARCH -> {
                if (fragment?.startSearch() != true) {
                    return
                }

                analyticsManager.report("menu_search")
                analyticsManager.report(AnalyticsConstants.EVENT_SEARCH)
            }

            DocumentAction.OPEN_WITH -> {
                fragment?.openWith()

                analyticsManager.report("menu_open_with")
            }

            DocumentAction.SAVE -> {
                fragment?.let { it.prepareSave { activity.saves.save(it) } }

                analyticsManager.report("menu_save")
            }

            DocumentAction.SHARE -> {
                fragment?.share()

                analyticsManager.report("menu_share")
            }

            DocumentAction.FULLSCREEN -> activity.toggleFullscreen()

            DocumentAction.OPEN_ANOTHER -> {
                analyticsManager.report("menu_open_another")

                activity.findDocument()
            }

            DocumentAction.OVERVIEW -> {
                analyticsManager.report("menu_overview")

                fragment?.openOverview()
            }

            DocumentAction.PRESENT -> {
                analyticsManager.report("menu_present")

                activity.present()
            }

            DocumentAction.NIGHT_MODE -> toggleNightMode()

            DocumentAction.DOCUMENT_DARKENING -> {
                analyticsManager.report("menu_document_darkening")

                fragment?.display?.toggleDarkening()
            }

            DocumentAction.PAGE_MARGINS -> togglePageMargins()

            DocumentAction.PAGE_BY_PAGE -> {
                analyticsManager.report("menu_page_by_page")

                // a render of its own, like Present, which the page's edits do not survive
                activity.confirmLeavingEdits { fragment?.display?.togglePageByPage() }
            }

            DocumentAction.PRINT -> print()

            DocumentAction.TTS -> {
                analyticsManager.report("menu_tts")

                fragment?.let { activity.actionModes.readAloud(it) }
            }

            DocumentAction.EDIT_ENCRYPTED -> {
                analyticsManager.report("menu_edit_encrypted")

                SnackbarHelper.show(activity, R.string.edit_refused_encrypted)
            }

            DocumentAction.EDIT -> {
                analyticsManager.report("menu_edit")

                fragment?.let { activity.actionModes.edit(it) }
            }
        }
    }

    fun close() = printingManager.close()

    private fun toggleNightMode() {
        activity.confirmLeavingEdits(activity.halves.all) {
            val night = !NightModeSetting.isNight(activity)

            analyticsManager.report(if (night) "menu_night_mode_enter" else "menu_night_mode_leave")

            // Changing the theme recreates the WebView and loses any unsaved edits.
            activity.delegate.localNightMode = NightModeSetting.setNight(activity, night)
        }
    }

    private fun togglePageMargins() {
        val fragment = this.fragment

        activity.confirmLeavingEdits {
            val margins = !PaginationSetting.isEnabled(activity)

            analyticsManager.report(
                if (margins) "menu_page_margins_on" else "menu_page_margins_off"
            )

            PaginationSetting.setEnabled(activity, margins)

            fragment?.display?.renderAgain()
        }
    }

    private fun print() {
        analyticsManager.report("menu_print")

        val fragment = this.fragment ?: return
        val original = fragment.printableOriginal()
        if (original != null) {
            printingManager.print(activity, original)

            return
        }

        val pageView = fragment.pageView ?: return
        val pageSize = fragment.pageSize
        pageView.preparePrint { finished ->
            printingManager.print(activity, pageView, pageSize, finished)
        }
    }
}
