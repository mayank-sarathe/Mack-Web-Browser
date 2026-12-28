package io.github.mackweb.browser.ui

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.ScrollView
import android.widget.EditText
import android.widget.Switch
import android.widget.ProgressBar
import android.app.DownloadManager
import android.content.Intent
import android.net.Uri
import android.view.inputmethod.EditorInfo
import android.widget.HorizontalScrollView
import io.github.mackweb.browser.engine.BookmarkFolder
import io.github.mackweb.browser.engine.BookmarkFolders
import io.github.mackweb.browser.engine.ClosedTab
import io.github.mackweb.browser.engine.HistoryLogic
import io.github.mackweb.browser.engine.HistorySearch
import io.github.mackweb.browser.userscripts.UserscriptStore
import io.github.mackweb.browser.screenshare.MackDexPresence
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.ByteFormat
import io.github.mackweb.browser.engine.DownloadState
import io.github.mackweb.browser.engine.TabGroupLogic
import io.github.mackweb.browser.engine.UrlPolicy
import io.github.mackweb.browser.shields.ShieldsRequestFilter


/** The Meetings page: join by link and shortcuts to the meeting services. */
class MeetingsPanel(private val env: PanelEnv) : SidebarPanel {
    override val id = "meetings"; override val label = "Meetings"; override val icon = "meet"; override val searchHint: String? = null
    private val k = PanelKit(env)
    private val kit get() = env.theme.kit
    private val context get() = env.context
    private fun dp(v: Int) = k.dp(v)
    private fun openTab(u: String) = env.openTab(u)
    private fun hostOf(u: String) = ShieldsRequestFilter.hostOf(u)
    private fun toast(t: String) = env.toast(t)

    override fun render(body: LinearLayout, query: String) {
        val panelBody = body
        val join = kit.card(12)
        join.addView(kit.text("Join a meeting", 14f, kit.ink, true).apply { setPadding(0, 0, 0, dp(8)) })
        val input = EditText(context).apply { hint = "Paste a meeting link"; setSingleLine(); textSize = 14f; inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI
            setTextColor(kit.ink); setHintTextColor(kit.faint)
            background = kit.shape(kit.surfacePill, kit.radius); setPadding(dp(12), 0, dp(12), 0); imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI }
        join.addView(input, LayoutParams(LayoutParams.MATCH_PARENT, dp(48)))
        val go = { val u = UrlPolicy.resolveInput(input.text.toString())
            if (UrlPolicy.isNavigable(u) && u != UrlPolicy.BLANK) { openTab(u); env.sidebar().hide() } else toast("Not a valid link") }
        join.addView(kit.smallButton("Join", primary = true) { go() }, LayoutParams(LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        val helper = MackDexPresence.isMackDexTrusted(context)
        join.addView(kit.text(if (helper) "Screen sharing is ready through MackDex. Pages always ask first." else "Screen sharing needs MackDex installed and trusted.", 12f, kit.mute).apply { setPadding(0, dp(8), 0, 0) })
        panelBody.addView(join, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) })
        panelBody.addView(kit.section("Open a service"))
        val services = listOf("Google Meet" to "https://meet.google.com/", "Microsoft Teams" to "https://teams.microsoft.com/", "Zoom" to "https://zoom.us/join",
            "Webex" to "https://www.webex.com/", "Jitsi Meet" to "https://meet.jit.si/", "Zoho Meeting" to "https://meeting.zoho.in/")
        k.listCard(panelBody, services) { (n, u) -> kit.row(BrandIcons.meeting(context, n)?.let { d -> android.widget.ImageView(context).apply { setImageDrawable(d); layoutParams = LayoutParams(dp(30), dp(30)) } } ?: kit.letterBadge(n, 30), n, hostOf(u), k.iconButton("external", "Open $n") { openTab(u); env.sidebar().hide() }) { openTab(u); env.sidebar().hide() } }
    }
}

class BookmarksPanel(private val env: PanelEnv) : SidebarPanel {
    override val id = "bookmarks"; override val label = "Bookmarks"; override val icon = "star"; override val searchHint: String? = "Search bookmarks"
    private val k = PanelKit(env)
    private val kit get() = env.theme.kit
    private val context get() = env.context
    private fun dp(v: Int) = k.dp(v)
    private val store get() = env.store()

    /** The folder being looked at (empty = top level), and how many of its rows are drawn: 2000 at once would stall the panel. */
    private var folder = ""
    private var limit = PAGE
    private var shownQuery = ""

    override fun render(body: LinearLayout, query: String) {
        val folders = store.folders()
        folder = BookmarkFolders.resolve(folders, folder)
        if (query != shownQuery) { shownQuery = query; limit = PAGE }
        val all = store.bookmarks()
        // A search looks everywhere; otherwise only the open folder shows.
        val subfolders = if (query.isEmpty()) BookmarkFolders.children(folders, folder) else emptyList()
        val list = if (query.isEmpty()) store.bookmarksIn(folder) else all.filter { k.matches(query, it.title, it.url) }
        val count = if (query.isEmpty()) all.size else list.size
        body.addView(kit.text("$count ${if (count == 1) "bookmark" else "bookmarks"}", 12f, kit.mute).apply { setPaddingRelative(dp(4), dp(4), 0, dp(6)) })
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL or Gravity.END; setPaddingRelative(dp(4), 0, 0, dp(8)) }
        bar.addView(kit.smallButton("New folder") { BookmarkDialogs.newFolder(context, kit, store, folder, env.toast) { changed() } }, LayoutParams(LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        bar.addView(kit.smallButton("Import") { importBookmarks() }, LayoutParams(LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        bar.addView(kit.smallButton("Export") { exportBookmarks() })
        body.addView(bar)
        if (folder.isNotEmpty() && query.isEmpty()) body.addView(breadcrumb(folders))
        if (list.isEmpty() && subfolders.isEmpty()) {
            val (title, hint) = when {
                query.isNotEmpty() -> "No matches" to "Nothing matches that search."
                folder.isNotEmpty() -> "Empty folder" to "Use Move to on a bookmark to put it here."
                else -> "No bookmarks yet" to "Tap the star in the address bar, or import an HTML bookmarks file from another browser."
            }
            k.emptyState(body, "star", title, hint)
            return
        }
        val rows: List<Any> = subfolders + list
        k.listCard(body, rows.take(limit)) { item -> if (item is BookmarkFolder) folderRow(item) else bookmarkRow(item as BrowserStore.Entry, folders, query.isNotEmpty()) }
        if (rows.size > limit) body.addView(kit.smallButton("Show more (${rows.size - limit})") { limit += PAGE; env.sidebar().renderBody() }, LayoutParams(LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
    }

    private fun changed() { env.sidebar().renderBody(); env.refreshToolbar() }

    private fun open(id: String) { folder = id; limit = PAGE; env.sidebar().renderBody() }

    private fun breadcrumb(folders: List<BookmarkFolder>): View {
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        fun crumb(label: String, id: String, here: Boolean) = row.addView(kit.text(label, 13f, if (here) kit.ink else kit.accent, here).apply {
            gravity = Gravity.CENTER_VERTICAL; minHeight = dp(48); minWidth = dp(48); setPadding(dp(6), 0, dp(6), 0)
            if (!here) { background = kit.ripple(null, dp(8)); isClickable = true; isFocusable = true; setOnClickListener { open(id) } }
        })
        crumb("Bookmarks", "", false)
        BookmarkFolders.path(folders, folder).forEach { f -> row.addView(kit.text("\u203A", 13f, kit.faint)); crumb(f.name, f.id, f.id == folder) }
        return HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(row); post { fullScroll(View.FOCUS_RIGHT) } }
    }

    private fun folderRow(f: BookmarkFolder): View {
        val more = k.iconButton("more", "More for folder ${f.name}", 48) {}
        more.setOnClickListener {
            menu(more, "Rename\u2026" to { BookmarkDialogs.renameFolder(context, kit, store, f) { changed() }; Unit },
                "Move to\u2026" to {
                    val folders = store.folders()
                    BookmarkDialogs.moveTo(context, kit, folders, "Move ${f.name} to", f.parent, { BookmarkFolders.canMove(folders, f.id, it) }) { store.moveFolder(f.id, it); changed() }
                },
                "Delete\u2026" to { BookmarkDialogs.deleteFolder(context, kit, store, f) { changed() } })
        }
        return kit.row(kit.icon("folder", kit.accent), f.name, null, more) { open(f.id) }
    }

    private fun bookmarkRow(e: BrowserStore.Entry, folders: List<BookmarkFolder>, searching: Boolean): View {
        val host = ShieldsRequestFilter.hostOf(e.url) ?: e.url
        val path = if (searching) BookmarkFolders.path(folders, e.folder).joinToString(" \u203A ") { it.name } else ""
        val more = k.iconButton("more", "More for bookmark ${e.title}", 48) {}
        more.setOnClickListener {
            menu(more, "Open in new tab" to { env.openTab(e.url); env.sidebar().hide() },
                "Edit name\u2026" to { kit.prompt("Edit bookmark", e.title) { n -> store.renameBookmark(e.url, n.trim()); changed() } },
                "Move to\u2026" to { BookmarkDialogs.moveTo(context, kit, store.folders(), "Move to folder", BookmarkFolders.resolve(folders, e.folder), { true }) { store.moveBookmark(e.url, it); changed() } },
                "Remove bookmark" to { store.removeBookmark(e.url); changed() })
        }
        return kit.row(k.siteBadge(e.url), e.title.ifBlank { e.url }, if (path.isEmpty()) host else "$path \u00B7 $host", more) { env.loadInCurrent(e.url); env.sidebar().hide() }
    }

    private fun menu(anchor: View, vararg items: Pair<String, () -> Unit>) {
        PopupMenu(context, anchor).apply {
            items.forEachIndexed { i, (label, _) -> menu.add(0, i, i, label) }
            setOnMenuItemClickListener { items[it.itemId].second(); true }
        }.show()
    }

    /** The same importer the setup guide uses ([BookmarkImporter]); here the result is a toast and the list redraws. */
    private fun importBookmarks() {
        BookmarkImporter(context, env.host, env.ui) { store }.pick { r ->
            when (r) {
                BookmarkImporter.Result.Cancelled -> Unit
                BookmarkImporter.Result.Unreadable -> env.toast("Could not read that file")
                BookmarkImporter.Result.Empty -> env.toast("No bookmarks found in that file")
                is BookmarkImporter.Result.Done -> { env.toast(io.github.mackweb.browser.engine.GuideText.importDone(r.added, r.total, r.noRoom)); env.sidebar().render(); env.refreshToolbar() }
            }
        }
    }

    private fun exportBookmarks() {
        val list = store.bookmarks()
        if (list.isEmpty()) { env.toast("No bookmarks to export"); return }
        val html = store.exportHtml()
        env.host.saveFile("mackdex-bookmarks.html", "text/html") { uri ->
            if (uri == null) return@saveFile
            Thread {
                val ok = try { context.contentResolver.openOutputStream(Uri.parse(uri))?.use { it.write(html.toByteArray(Charsets.UTF_8)) } != null } catch (_: Exception) { false }
                env.ui.post { env.toast(if (ok) "Exported ${list.size} bookmarks" else "Could not save the file") }
            }.start()
        }
    }

    private companion object { const val PAGE = 200 }
}

/**
 * The History page: the tabs closed most recently, then the visits by day. [closed] lists this profile's closed tabs and
 * [reopen] brings one back (null when it could not).
 */
class HistoryPanel(private val env: PanelEnv, private val closed: () -> List<ClosedTab>, private val reopen: (ClosedTab) -> EngineTab?) : SidebarPanel {
    override val id = "history"; override val label = "History"; override val icon = "history"; override val searchHint: String? = "Search history"
    private val k = PanelKit(env)
    private val kit get() = env.theme.kit
    private val context get() = env.context
    private fun dp(v: Int) = k.dp(v)
    private val store: HistoryRepository get() = env.store()

    private var allClosed = false
    /** How many visits are drawn: 20,000 rows would stall the panel. Back to one page for another search or profile. */
    private var limit = PAGE
    private var shownQuery = ""
    private var shownStore: HistoryRepository? = null
    /** The entry just removed: an Undo row stands in its place until [until] (uptime), for this store only. */
    private class Pending(val from: HistoryRepository, val removed: RemovedVisit, val until: Long)
    private var pending: Pending? = null
    private val expire = Runnable { pending = null; redrawIfShown() }
    private fun redrawIfShown() { if (env.sidebar().isShowing(id)) env.sidebar().renderBody() }

    override fun render(body: LinearLayout, query: String) {
        val recent = closed().filter { k.matches(query, it.title, it.url) }
        if (recent.isNotEmpty()) recentlyClosed(body, recent, query)
        val from = store
        if (query != shownQuery || from !== shownStore) { shownQuery = query; shownStore = from; limit = if (query.isEmpty()) PAGE else MATCHES }
        val list = from.searchHistory(query, limit)
        val total = if (list.size < limit) list.size else from.historyCount(query)
        val undo = pending?.takeIf { it.from === from && android.os.SystemClock.uptimeMillis() < it.until && from.canRestore(it.removed) && HistorySearch.matches(query, it.removed.entry.title, it.removed.entry.url) }
        if (list.isEmpty() && undo == null) {
            if (query.isNotEmpty() && recent.isNotEmpty()) return
            k.emptyState(body, "history", if (query.isEmpty()) "History is empty" else "No matches", if (query.isEmpty()) "Pages you visit show up here. Private tabs are never recorded." else "Nothing in your history matches that search.")
            return
        }
        if (list.isNotEmpty()) body.addView(clearBar(total, query, below = recent.isNotEmpty()))
        val shown = if (undo == null) list else list.toMutableList().apply {
            add(HistoryLogic.restoreIndex(list.map { it.time }, undo.removed.entry.time, undo.removed.index), undo.removed.entry)
        }
        HistoryLogic.group(shown, { it.time }, System.currentTimeMillis()).forEach { (bucket, items) ->
            body.addView(kit.section(bucket.label))
            k.listCard(body, items) { e -> if (undo != null && e === undo.removed.entry) undoRow(undo) else visitRow(e) }
        }
        if (total > list.size) body.addView(kit.smallButton("Show more (${total - list.size})") { limit += PAGE; env.sidebar().renderBody() }, LayoutParams(LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
    }

    private fun recentlyClosed(body: LinearLayout, recent: List<ClosedTab>, query: String) {
        body.addView(kit.section("Recently closed"))
        val rows = if (allClosed || query.isNotEmpty()) recent else recent.take(RECENT)
        k.listCard(body, rows) { c ->
            val title = c.title.ifBlank { c.url }
            val host = ShieldsRequestFilter.hostOf(c.url) ?: c.url
            kit.row(k.siteBadge(c.url), title, host) { if (reopen(c) != null) env.sidebar().hide() }.apply { contentDescription = "Reopen closed tab, $title, $host" }
        }
        if (rows.size < recent.size) body.addView(kit.smallButton("Show all (${recent.size})") { allClosed = true; env.sidebar().renderBody() }, LayoutParams(LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
    }

    private fun visitRow(e: BrowserStore.Entry) = k.pageRow(e.title, e.url, "Remove ${e.title.ifBlank { e.url }} from history") { remove(e) }

    private fun remove(e: BrowserStore.Entry) {
        val from = store
        val removed = from.removeHistoryEntry(e.url, e.time) ?: return env.sidebar().renderBody()
        val wait = context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            ?.getRecommendedTimeoutMillis(UNDO_MS, android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS) ?: UNDO_MS
        pending = Pending(from, removed, android.os.SystemClock.uptimeMillis() + wait)
        env.ui.removeCallbacks(expire); env.ui.postDelayed(expire, wait.toLong())
        env.sidebar().renderBody()
        env.sidebar().root.announceForAccessibility("Removed from history. Undo is available.")
    }

    private fun undoRow(undo: Pending): View {
        val button = kit.smallButton("Undo") {
            undo.from.restoreHistoryEntry(undo.removed)
            pending = null; env.ui.removeCallbacks(expire); env.sidebar().renderBody()
        }.apply { contentDescription = "Undo removing from history"; layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)) }
        return kit.row(null, "Removed from history", null, button)
    }

    private fun clearBar(count: Int, query: String, below: Boolean): View {
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(dp(4), dp(if (below) 16 else 4), 0, dp(8)) }
        bar.addView(kit.text("$count ${if (count == 1) "page" else "pages"}", 12f, kit.mute), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(kit.smallButton("Clear last hour") { confirmClearHour() }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)).apply { marginEnd = dp(6) })
        bar.addView(kit.smallButton("Clear all", danger = true) {
            // Cannot be undone, so it asks first.
            StyledDialog.show(context, kit, "Clear all history?", store.historyCount().let { n -> "All $n visited ${if (n == 1) "page" else "pages"} in this profile's history will be removed" + (if (query.isNotEmpty()) ", not only the ones this search shows" else "") + ", and the recently closed tabs. Open tabs lose their Back history. This cannot be undone." }, positive = "Clear all", danger = true) { store.clearHistory(); env.sidebar().renderBody() }
        }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)))
        return bar
    }

    private fun confirmClearHour() {
        val now = System.currentTimeMillis()
        val visits = store.historyCountSince(HistoryLogic.HOUR, now)
        if (visits == 0 && closed().none { HistoryLogic.inRange(it.closedAt, now, HistoryLogic.HOUR) }) { env.toast("Nothing visited in the last hour"); return }
        StyledDialog.show(context, kit, "Clear the last hour?", "$visits ${if (visits == 1) "page" else "pages"} visited in the last hour, and the tabs closed in that time, will be removed from History. Open tabs lose their Back history. This cannot be undone.", positive = "Clear", danger = true) {
            val n = store.clearHistorySince(HistoryLogic.HOUR)
            env.toast("Cleared $n ${if (n == 1) "page" else "pages"}"); env.sidebar().renderBody()
        }
    }

    /** Few matches are drawn while searching: a redraw that holds the main thread makes the keyboard drop letters. */
    private companion object { const val RECENT = 10; const val UNDO_MS = 10_000; const val PAGE = 50; const val MATCHES = 20 }
}

class DownloadsPanel(private val env: PanelEnv, private val downloads: DownloadController) : SidebarPanel {
    override val id = "downloads"; override val label = "Downloads"; override val icon = "download"; override val searchHint: String? = "Search downloads"
    private val k = PanelKit(env)
    private val kit get() = env.theme.kit
    private val context get() = env.context
    private fun dp(v: Int) = k.dp(v)
    private val store get() = env.store()

    init { downloads.watchTabs(env.model) }   // which tab is in front decides whether private downloads are listed

    override fun render(body: LinearLayout, query: String) {
        val list = downloads.rows().filter { k.matches(query, it.d.name, it.d.url) }
        if (list.isEmpty()) {
            k.emptyState(body, "download", if (query.isEmpty()) "No downloads yet" else "No matches", if (query.isEmpty()) "Files you download are saved to your Downloads folder." else "No download matches that search.")
            lastSig = signature(downloads.rows()); env.ui.removeCallbacks(tick)
            if (downloads.hasPrivate()) env.ui.postDelayed(tick, 500)
            return
        }
        var active = false
        views.clear(); segBars.clear(); chips.clear(); lastSig = signature(downloads.rows())
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(dp(4), dp(4), 0, dp(8)) }
        bar.addView(kit.text("${list.size} ${if (list.size == 1) "download" else "downloads"}", 12f, kit.mute), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(kit.smallButton("Clear finished") { confirmClear(all = false) }, LayoutParams(LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        bar.addView(kit.smallButton("Clear all", danger = true) { confirmClear(all = true) })
        body.addView(bar)
        val card = kit.card()
        list.forEachIndexed { i, r -> if (i > 0) card.addView(kit.hairline(12)); if (row(card, r)) active = true }
        body.addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        env.ui.removeCallbacks(tick)
        if (active || downloads.hasPrivate()) env.ui.postDelayed(tick, 500)
    }

    // Progress is updated in place. Rebuilding the rows twice a second would replace the buttons under a finger and lose the press.
    private val views = HashMap<Long, Pair<TextView, ProgressBar?>>()
    private val segBars = HashMap<Long, SegmentBar>()
    private val chips = HashMap<Long, TextView>()
    private val expanded = HashSet<Long>()
    private var lastSig = ""
    private fun signature(rows: List<DownloadController.Row>) = rows.joinToString("|") { "${it.d.id}:${it.state}" }
    private val tick: Runnable = object : Runnable {
        override fun run() {
            if (!env.sidebar().isShowing(id)) return
            val rows = downloads.rows()
            if (signature(rows) != lastSig) { env.sidebar().renderBody(); return }
            rows.forEach { r -> views[r.d.id]?.let { (t, p) -> t.text = statusText(r); p?.progress = if (r.total > 0) (r.done * 1000 / r.total).toInt().coerceIn(0, 1000) else 0 }; segBars[r.d.id]?.set(r.segs, r.total); chips[r.d.id]?.text = chipText(r) }
            if (rows.any { it.state.isActive } || downloads.hasPrivate()) env.ui.postDelayed(this, 500)
        }
    }

    private fun statusText(r: DownloadController.Row): String {
        val d = r.d
        return when (r.state) {
            DownloadState.COMPLETED -> "Saved to Downloads \u00B7 " + ByteFormat.size(maxOf(r.total, r.done))
            DownloadState.FAILED -> "Failed" + (io.github.mackweb.browser.engine.DownloadFlyoutText.friendlyError(d.error)?.let { " \u00B7 $it" } ?: "") + if (r.done > 0) " \u00B7 ${ByteFormat.size(r.done)} kept" else ""
            DownloadState.CANCELED -> "Canceled"
            DownloadState.PAUSED -> (d.error?.takeIf { it.startsWith("Waiting for") } ?: "Paused") + " \u00B7 " + (if (r.total > 0) "${ByteFormat.size(r.done)} of ${ByteFormat.size(r.total)}" else ByteFormat.size(r.done))
            else -> {
                val rate = ByteFormat.rate(r.bytesPerSecond)
                val eta = if (r.total > r.done) io.github.mackweb.browser.engine.DownloadNotifier.eta(r.total - r.done, r.bytesPerSecond) else ""
                (if (r.total > 0) "${ByteFormat.size(r.done)} of ${ByteFormat.size(r.total)}" else ByteFormat.size(r.done)) + (if (rate.isNotEmpty()) " \u00B7 $rate" else "") + (if (eta.isNotEmpty()) " \u00B7 $eta" else "")
            }
        }
    }

    /** Asks first. Saved files stay on the device unless the box is ticked; "Clear all" also stops running and paused downloads. */
    private fun confirmClear(all: Boolean) = DownloadDialogs.confirmClear(context, kit, downloads, all, { env.toast(it) }) { env.sidebar().renderBody() }

    private fun askNewLink(id: Long) = DownloadDialogs.askNewLink(context, kit, downloads, id, { env.toast(it) }) { env.sidebar().renderBody() }

    private fun chipText(r: DownloadController.Row): String {
        val t = io.github.mackweb.browser.engine.DownloadNotifier.threadChip(if (r.state.isActive) r.threads else 0)
        return if (t.isEmpty() || r.segs.size < 2) t else t + if (r.d.id in expanded) " \u25B4" else " \u25BE"
    }

    /** One downloads row: name, size and speed in tabular numerals, a progress bar, and the buttons that fit the state. Returns true while it is moving. */
    private fun row(into: LinearLayout, r: DownloadController.Row): Boolean {
        val d = r.d; val st = r.state; val http = d.kind == "http"
        val row = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPaddingRelative(dp(12), dp(10), dp(10), dp(8)) }
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(kit.icon("download", if (st == DownloadState.FAILED) kit.danger else kit.accent, 22), LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(12) })
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(kit.text(d.name, 14f, kit.ink, false, 1))
        val statusView = kit.tnum(kit.text(statusText(r), 12f, if (st == DownloadState.FAILED) kit.danger else kit.mute, false, 1))
        col.addView(statusView)
        top.addView(col, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        val chip = kit.badge(chipText(r)); chips[d.id] = chip; chip.visibility = if (chipText(r).isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
        top.addView(chip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        row.addView(top)
        val canExpand = (st.isActive || st == DownloadState.PAUSED) && r.segs.size > 1 && r.total > 0
        if (canExpand) { row.isClickable = true; row.setOnClickListener { if (!expanded.add(d.id)) expanded.remove(d.id); env.sidebar().renderBody() } }
        var bar: ProgressBar? = null
        if (canExpand && d.id in expanded) {
            val sb = SegmentBar(context, kit.line, if (st == DownloadState.PAUSED) kit.mute else kit.accent).also { it.set(r.segs, r.total) }; segBars[d.id] = sb
            row.addView(sb, LayoutParams(LayoutParams.MATCH_PARENT, dp(10)).apply { topMargin = dp(8) })
        } else if ((st.isActive || st == DownloadState.PAUSED) && r.total > 0) {
            bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000; progress = (r.done * 1000 / r.total).toInt().coerceIn(0, 1000); progressTintList = ColorStateList.valueOf(if (st == DownloadState.PAUSED) kit.mute else kit.accent)
            }
            row.addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, dp(4)).apply { topMargin = dp(8) })
        }
        views[d.id] = statusView to bar
        val actions = LinearLayout(context).apply { gravity = Gravity.END; setPadding(0, dp(8), 0, 0) }
        fun add(label: String, primary: Boolean = false, danger: Boolean = false, run: () -> Unit) =
            actions.addView(kit.smallButton(label, primary = primary, danger = danger) { run(); env.sidebar().renderBody() }, LayoutParams(LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        when (st) {
            DownloadState.COMPLETED -> { add("Open", primary = true) { downloads.open(d.id) }; add("Share") { downloads.share(d.id) }
                // Delete on a finished download also removes the saved file from the device, so it asks first.
                actions.addView(kit.smallButton("Delete", danger = true) {
                    StyledDialog.show(context, kit, "Delete this download?", "\"${d.name}\" will be removed from the list and the saved file will be deleted from your device.", positive = "Delete", danger = true) { downloads.delete(d.id); env.sidebar().renderBody() }
                }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) }) }
            DownloadState.QUEUED, DownloadState.RUNNING -> { if (http) add("Pause", primary = true) { downloads.pause(d.id) }; add("Cancel", danger = true) { downloads.cancel(d.id) } }
            DownloadState.PAUSED -> { add("Resume", primary = true) { downloads.resume(d.id) }; add("Cancel", danger = true) { downloads.cancel(d.id) } }
            DownloadState.FAILED, DownloadState.CANCELED -> { if (r.linkExpired) add("Refresh link", primary = true) { askNewLink(d.id) }; if (http) add("Retry", primary = r.linkExpired.not()) { downloads.retry(d.id) }; add("Delete", danger = true) { downloads.delete(d.id) } }
        }
        row.addView(actions, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        into.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        return st.isActive
    }
}

class ScriptsPanel(private val env: PanelEnv, private val scripts: UserscriptStore, private val installer: UserscriptInstaller) : SidebarPanel {
    override val id = "scripts"; override val label = "Scripts"; override val icon = "code"; override val searchHint: String? = "Search scripts"
    private val k = PanelKit(env)
    private val kit get() = env.theme.kit
    private val context get() = env.context
    private fun dp(v: Int) = k.dp(v)

    override fun render(body: LinearLayout, query: String) {
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(dp(4), dp(4), 0, dp(8)) }
        head.addView(kit.text("Userscripts run inside the pages they match.", 12f, kit.mute), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (scripts.all().any { it.sourceUrl.isNotEmpty() }) head.addView(kit.smallButton("Check for updates") { installer.checkUpdates { env.sidebar().renderBody() } }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        head.addView(kit.smallButton("Add script", primary = true) { showAdd() })
        body.addView(head)
        val list = scripts.all().filter { k.matches(query, it.name, (it.matches + it.includes).joinToString(" ")) }
        if (list.isEmpty()) { k.emptyState(body, "code", if (query.isEmpty()) "No scripts yet" else "No matches", if (query.isEmpty()) "Add a userscript to change how a site looks or behaves. Chrome extensions are not supported." else "No script matches that search."); return }
        k.listCard(body, list) { sc ->
            val sw = Switch(context).apply { isChecked = sc.enabled; setOnCheckedChangeListener { _, on -> scripts.setEnabled(sc.id, on) } }
            val del = k.iconButton("trash", "Delete ${sc.name}", 48, kit.danger) { scripts.remove(sc.id); env.sidebar().renderBody() }
            val right = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; addView(sw); addView(del) }
            val urls = if (sc.invalidPatterns.isEmpty()) (sc.matches + sc.includes).joinToString(", ") else "Invalid pattern, never matches: " + sc.invalidPatterns.joinToString(", ")
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(kit.row(kit.icon("code", kit.accent, 22), sc.name, urls, right), LinearLayout.LayoutParams(-1, -2))
                addView(kit.toggleRow("Run in private tabs", null, sc.privateTabs, { on -> scripts.setPrivateTabs(sc.id, on) }), LinearLayout.LayoutParams(-1, -2))
            }
        }
    }

    private fun showAdd() {
        val form = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val name = EditText(context).apply { hint = "Name (or from @name)" ; setSingleLine() }
        val pats = EditText(context).apply { hint = "URL patterns, or leave empty to use @match"; setSingleLine() }
        val code = EditText(context).apply { hint = "JavaScript (max 1 MB), or a .user.js link"; minLines = 5; gravity = Gravity.TOP; textSize = 12f; typeface = android.graphics.Typeface.MONOSPACE }
        form.addView(name); form.addView(pats); form.addView(code)
        lateinit var dialog: android.app.Dialog
        listOf(name, pats, code).forEach { it.setTextColor(kit.ink); it.setHintTextColor(kit.faint); it.background = kit.shape(android.graphics.Color.TRANSPARENT, kit.radius, kit.line); it.setPadding(dp(12), dp(10), dp(12), dp(10)) }
        form.removeAllViews()
        form.addView(name, LinearLayout.LayoutParams(-1, -2))
        form.addView(pats, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        form.addView(code, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        form.setPadding(0, 0, 0, 0)
        dialog = StyledDialog.show(context, kit, "Add userscript", content = form, positive = "Save", autoClose = false) {
            val done = { env.sidebar().renderBody() }
            val text = code.text.toString().trim()
            val err = if (io.github.mackweb.browser.userscripts.ScriptNet.isScriptLink(text) && text.none { it.isWhitespace() }) { installer.fromLink(text, done); null }
            else installer.fromText(name.text.toString(), pats.text.toString(), code.text.toString(), done)
            if (err != null) env.toast(err) else dialog.dismiss()
        }
    }
}
