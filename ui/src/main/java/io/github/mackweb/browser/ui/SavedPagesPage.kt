package io.github.mackweb.browser.ui

import android.view.ViewGroup
import android.content.Context
import android.text.format.DateFormat
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.ArchiveViewer
import io.github.mackweb.browser.engine.BrowserEngine
import io.github.mackweb.browser.engine.SavedPage
import io.github.mackweb.browser.engine.SavedPages
import java.util.Date

/** `mack://saved`: the list of saved pages, and over it the viewer of the one being read. */
class SavedPagesPage(private val env: PanelEnv, private val engine: BrowserEngine, private val store: () -> SavedPageStore) {
    private val context: Context get() = env.context
    private val kit get() = env.theme.kit
    private fun dp(v: Int) = context.dpPx(v)

    private val list: Sidebar = Sidebar(context, env.theme, listOf(SavedPagesPanel(env, store, { render() }, ::read)), pageMode = true)
    private val reading = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; isVisible = false }
    val root: View = FrameLayout(context).apply {
        addView(list.root, FrameLayout.LayoutParams(-1, -1)); addView(reading, FrameLayout.LayoutParams(-1, -1))
    }
    private var viewer: ArchiveViewer? = null
    private var shown: SavedPage? = null

    private fun read(page: SavedPage) {
        val file = store().file(page.id)
        if (!file.isFile) { env.toast(context.getString(R.string.saved_copy_missing)); store().remove(page.id); list.render(); return }
        close()
        val v = engine.createArchiveViewer { url -> env.openTab(url) } ?: run { env.toast(context.getString(R.string.saved_unsupported)); return }
        viewer = v; shown = page
        drawReading()
        list.root.isVisible = false; reading.isVisible = true
        v.show(file.absolutePath)
    }

    /** The banner and the page under it. Drawn again in a new theme. */
    private fun drawReading() {
        val page = shown ?: return
        val view = viewer?.view ?: return
        reading.removeAllViews()
        reading.setBackgroundColor(kit.canvas)
        val banner = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(dp(12), dp(6), dp(8), dp(6)); setBackgroundColor(kit.surfaceChrome) }
        val words = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        words.addView(kit.text(context.getString(R.string.saved_copy_from, DateFormat.getMediumDateFormat(context).format(Date(page.time))), 14f, kit.ink, true, 1))
        words.addView(kit.text(page.url, 12f, kit.mute, lines = 1))
        banner.addView(words, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        banner.addView(kit.smallButton(context.getString(R.string.open_live)) { env.openTab(page.url) }, LayoutParams(LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        banner.addView(kit.smallButton(context.getString(R.string.all_saved)) { close() }, LayoutParams(LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) })
        reading.addView(banner, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        reading.addView(kit.hairline(), LayoutParams(LayoutParams.MATCH_PARENT, 1))
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        reading.addView(view, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    /** Back to the list; the viewer is thrown away, so nothing of a saved page stays loaded. */
    fun close() {
        reading.removeAllViews(); reading.isVisible = false; list.root.isVisible = true
        viewer?.destroy(); viewer = null; shown = null
    }

    fun restyle() { list.restyle(); drawReading() }

    /** Data changed: a copy that was deleted or cleared meanwhile is not left on screen. */
    fun render() {
        val page = shown
        if (page != null && store().all().none { it.id == page.id }) close()
        list.render()
    }

    /** The tab came to the front. The list is laid out here (and again in a new theme); a copy being read stays as it is. */
    fun open() {
        store().sweep()
        if (shown == null) list.restyle()
        render()
    }

    /** Back closes the copy being read before it does anything to the tab. */
    fun consumeBack(tab: io.github.mackweb.browser.engine.EngineTab): Boolean {
        if (shown == null || (tab as? InternalTab)?.page != io.github.mackweb.browser.engine.InternalPage.SAVED) return false
        close(); return true
    }
}

private class SavedPagesPanel(private val env: PanelEnv, private val store: () -> SavedPageStore, private val changed: () -> Unit, private val read: (SavedPage) -> Unit) : SidebarPanel {
    override val id = "saved"; override val label get() = context.getString(R.string.page_saved); override val icon = "download"; override val searchHint: String? get() = context.getString(R.string.search_saved_pages)
    private val k = PanelKit(env)
    private val kit get() = env.theme.kit
    private val context get() = env.context

    override fun render(body: LinearLayout, query: String) {
        val all = store().all()
        val pages = SavedPages.search(all, query)
        body.addView(kit.text(context.getString(R.string.saved_count, all.size, SavedPages.MAX), 12f, kit.mute).apply { setPaddingRelative(k.dp(4), k.dp(4), 0, k.dp(8)) })
        if (pages.isEmpty()) {
            if (query.isEmpty()) k.emptyState(body, "download", context.getString(R.string.no_saved_pages), context.getString(R.string.save_offline_hint))
            else k.emptyState(body, "download", context.getString(R.string.no_matches), context.getString(R.string.nothing_matches_search))
            return
        }
        k.listCard(body, pages) { p ->
            val sub = "${DateFormat.getMediumDateFormat(context).format(Date(p.time))} · ${Formatter.formatShortFileSize(context, p.bytes)} · ${p.url}"
            kit.row(k.siteBadge(p.url), p.title.ifBlank { p.url }, sub, k.iconButton("trash", context.getString(R.string.delete_saved_page), 48) { confirmDelete(p) }) { read(p) }
        }
    }

    private fun confirmDelete(p: SavedPage) {
        StyledDialog.show(context, kit, context.getString(R.string.delete_saved_page_title), context.getString(R.string.saved_page_delete_message, p.title.ifBlank { p.url }), positive = context.getString(R.string.delete), danger = true) {
            store().remove(p.id); changed()
        }
    }
}
