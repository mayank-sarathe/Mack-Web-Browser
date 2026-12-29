package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.SavedPage
import io.github.mackweb.browser.engine.SavedPages

/** "Save page for offline" and "Saved pages" in both menus. Neither is offered in a private tab or a guest session. */
class SavePageAction(
    private val model: TabsModel, private val profiles: ProfileRepository, private val signals: UiSignals,
    private val store: () -> SavedPageStore, private val openList: () -> Unit,
) {
    fun rows(hidden: (EngineTab) -> Boolean): List<PageMenuRow> {
        val tab = model.current ?: return emptyList()
        if (hidden(tab) || tab.isPrivate || profiles.isGuest) return emptyList()
        val list = PageMenuRow("folder", signals.words(R.string.page_saved), true) { openList() }
        if (!SavedPages.canSave(tab.url, tab.isErrorPage, tab.isPrivate, profiles.isGuest)) return listOf(list)
        return listOf(PageMenuRow("download", signals.words(R.string.save_offline_word), true) { save(tab) }, list)
    }

    private fun save(tab: EngineTab) {
        if (!SavedPages.canSave(tab.url, tab.isErrorPage, tab.isPrivate, profiles.isGuest)) return
        val store = store()
        val url = tab.url
        val title = tab.title
        val pages = store.all()
        if (SavedPages.isFull(pages, url)) { signals.toast(signals.words(R.string.saved_full, SavedPages.MAX)); return }
        val now = System.currentTimeMillis()
        val id = SavedPages.newId(now, pages.map { it.id })
        val file = store.file(id)
        tab.saveArchive(file.absolutePath) { ok ->
            // A tab that moved on while the file was written may have put another page in it.
            if (ok && tab.url == url && file.length() > 0 && store.add(SavedPage(id, url, title, now, file.length()))) {
                signals.toast(signals.words(R.string.saved_for_offline)); signals.renderPanel()
            } else {
                file.delete(); signals.toast(signals.words(R.string.save_page_failed))
            }
        }
    }
}
