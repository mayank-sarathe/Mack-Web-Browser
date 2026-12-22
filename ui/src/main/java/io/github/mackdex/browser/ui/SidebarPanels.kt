package io.github.mackdex.browser.ui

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
import io.github.mackdex.browser.engine.BookmarkIO
import io.github.mackdex.browser.engine.HistoryLogic
import io.github.mackdex.browser.userscripts.UserscriptStore
import io.github.mackdex.browser.screenshare.FrameClient
import androidx.core.view.isVisible
import io.github.mackdex.browser.engine.EngineTab
import io.github.mackdex.browser.engine.TabGroupLogic
import io.github.mackdex.browser.engine.UrlPolicy
import io.github.mackdex.browser.shields.ShieldsRequestFilter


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
        join.addView(input, LayoutParams(LayoutParams.MATCH_PARENT, dp(42)))
        val go = { val u = UrlPolicy.resolveInput(input.text.toString())
            if (UrlPolicy.isNavigable(u) && u != UrlPolicy.BLANK) { openTab(u); env.sidebar().hide() } else toast("Not a valid link") }
        join.addView(kit.smallButton("Join", primary = true) { go() }, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(8) })
        val helper = FrameClient.isMackDexTrusted(context)
        join.addView(kit.text(if (helper) "Screen sharing is ready through MackDex. Pages always ask first." else "Screen sharing needs MackDex installed and trusted.", 12f, kit.mute).apply { setPadding(0, dp(8), 0, 0) })
        panelBody.addView(join, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) })
        panelBody.addView(kit.section("Open a service"))
        val services = listOf("Google Meet" to "https://meet.google.com/", "Microsoft Teams" to "https://teams.microsoft.com/", "Zoom" to "https://zoom.us/join",
            "Webex" to "https://www.webex.com/", "Jitsi Meet" to "https://meet.jit.si/", "Zoho Meeting" to "https://meeting.zoho.in/")
        k.listCard(panelBody, services) { (n, u) -> kit.row(kit.letterBadge(n, 30), n, hostOf(u), k.iconButton("external", "Open $n", 32) { openTab(u); env.sidebar().hide() }) { openTab(u); env.sidebar().hide() } }
    }
}

class BookmarksPanel(private val env: PanelEnv) : SidebarPanel {
    override val id = "bookmarks"; override val label = "Bookmarks"; override val icon = "star"; override val searchHint: String? = "Search bookmarks"
    private val k = PanelKit(env)
    private val kit get() = env.theme.kit
    private val context get() = env.context
    private fun dp(v: Int) = k.dp(v)
    private val store get() = env.store()

    override fun render(body: LinearLayout, query: String) {
        val list = store.bookmarks().filter { k.matches(query, it.title, it.url) }
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(4), 0, dp(8)) }
        bar.addView(kit.text("${list.size} ${if (list.size == 1) "bookmark" else "bookmarks"}", 12f, kit.mute), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(kit.smallButton("Import") { importBookmarks() }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(6) })
        bar.addView(kit.smallButton("Export") { exportBookmarks() })
        body.addView(bar)
        if (list.isEmpty()) k.emptyState(body, "star", if (query.isEmpty()) "No bookmarks yet" else "No matches", if (query.isEmpty()) "Tap the star in the address bar, or import an HTML bookmarks file from another browser." else "Nothing matches that search.")
        else k.listCard(body, list) { e -> k.pageRow(e.title, e.url, "Remove bookmark") { store.removeBookmark(e.url); env.sidebar().renderBody(); env.refreshToolbar() } }
    }

    private fun importBookmarks() {
        env.host.pickFiles(listOf("text/html", "application/xhtml+xml", "text/plain"), false) { uris ->
            val u = uris?.firstOrNull() ?: return@pickFiles
            Thread {
                val marks = try { context.contentResolver.openInputStream(Uri.parse(u))?.use { BookmarkIO.parse(it.readBytes().toString(Charsets.UTF_8)) } } catch (_: Exception) { null }
                env.ui.post {
                    if (marks == null) env.toast("Could not read that file")
                    else if (marks.isEmpty()) env.toast("No bookmarks found in that file")
                    else { val n = store.importBookmarks(marks.map { BrowserStore.Entry(it.title, it.url) }); env.toast("Imported $n new ${if (n == 1) "bookmark" else "bookmarks"}" + if (n < marks.size) " (${marks.size - n} already saved)" else ""); env.sidebar().render(); env.refreshToolbar() }
                }
            }.start()
        }
    }

    private fun exportBookmarks() {
        val list = store.bookmarks()
        if (list.isEmpty()) { env.toast("No bookmarks to export"); return }
        env.host.saveFile("mackdex-bookmarks.html", "text/html") { uri ->
            if (uri == null) return@saveFile
            Thread {
                val ok = try { context.contentResolver.openOutputStream(Uri.parse(uri))?.use { it.write(BookmarkIO.export(list.map { BookmarkIO.Mark(it.title, it.url) }).toByteArray(Charsets.UTF_8)) } != null } catch (_: Exception) { false }
                env.ui.post { env.toast(if (ok) "Exported ${list.size} bookmarks" else "Could not save the file") }
            }.start()
        }
    }
}

class HistoryPanel(private val env: PanelEnv) : SidebarPanel {
    override val id = "history"; override val label = "History"; override val icon = "history"; override val searchHint: String? = "Search history"
    private val k = PanelKit(env)
    private val kit get() = env.theme.kit
    private val context get() = env.context
    private fun dp(v: Int) = k.dp(v)
    private val store get() = env.store()

    override fun render(body: LinearLayout, query: String) {
        val list = store.history().filter { k.matches(query, it.title, it.url) }
        if (list.isEmpty()) { k.emptyState(body, "history", if (query.isEmpty()) "History is empty" else "No matches", if (query.isEmpty()) "Pages you visit show up here. Private tabs are never recorded." else "Nothing in your history matches that search."); return }
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(4), 0, dp(8)) }
        bar.addView(kit.text("${list.size} ${if (list.size == 1) "page" else "pages"}", 12f, kit.mute), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(kit.smallButton("Clear last hour") { val n = store.clearLastHour(); env.toast(if (n == 0) "Nothing visited in the last hour" else "Cleared $n ${if (n == 1) "page" else "pages"}"); env.sidebar().renderBody() }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(6) })
        bar.addView(kit.smallButton("Clear all", danger = true) { store.clearHistory(); env.sidebar().renderBody() })
        body.addView(bar)
        HistoryLogic.group(list, { it.time }, System.currentTimeMillis()).forEach { (bucket, items) ->
            body.addView(kit.section(bucket.label))
            k.listCard(body, items) { e -> k.pageRow(e.title, e.url, null, null) }
        }
    }
}

class DownloadsPanel(private val env: PanelEnv, private val downloads: DownloadController) : SidebarPanel {
    override val id = "downloads"; override val label = "Downloads"; override val icon = "download"; override val searchHint: String? = "Search downloads"
    private val k = PanelKit(env)
    private val kit get() = env.theme.kit
    private val context get() = env.context
    private fun dp(v: Int) = k.dp(v)
    private val store get() = env.store()

    override fun render(body: LinearLayout, query: String) {
        val list = store.downloads().filter { k.matches(query, it.name, it.url) }
        if (list.isEmpty()) { k.emptyState(body, "download", if (query.isEmpty()) "No downloads yet" else "No matches", if (query.isEmpty()) "Files you download are saved to your Downloads folder." else "No download matches that search."); return }
        var active = false
        val card = kit.card()
        list.forEachIndexed { i, d -> if (i > 0) card.addView(kit.hairline(12)); if (row(card, d)) active = true }
        body.addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        if (active) env.ui.postDelayed({ if (env.sidebar().isShowing(id)) env.sidebar().renderBody() }, 1000) // live progress
    }

    /** One downloads row with progress, Open and Delete. Returns true while the download is still running. */
    private fun row(into: LinearLayout, d: BrowserStore.Download): Boolean {
        val s = downloads.status(d.id)
        val status = s.status; val done = s.done; val total = s.total
        val running = status == DownloadManager.STATUS_RUNNING || status == DownloadManager.STATUS_PENDING || status == DownloadManager.STATUS_PAUSED
        val text = when (status) {
            DownloadManager.STATUS_SUCCESSFUL -> "Saved to Downloads"
            DownloadManager.STATUS_FAILED -> "Failed"
            DownloadManager.STATUS_PAUSED -> "Paused"
            -1 -> "Removed"
            else -> if (total > 0) "Downloading ${done * 100 / total}%  \u00B7  ${done / 1024} of ${total / 1024} KB" else "Downloading..."
        }
        val row = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(10), dp(10), dp(8)) }
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(kit.icon("download", kit.accent, 22), LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(12) })
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(kit.text(d.name, 14f, kit.ink, false, 1)); col.addView(kit.text(text, 12f, if (status == DownloadManager.STATUS_FAILED) kit.danger else kit.mute, false, 1))
        top.addView(col, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        row.addView(top)
        if (running && total > 0) row.addView(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = (done * 100 / total).toInt(); progressTintList = ColorStateList.valueOf(kit.accent)
        }, LayoutParams(LayoutParams.MATCH_PARENT, dp(4)).apply { topMargin = dp(8) })
        val actions = LinearLayout(context).apply { gravity = Gravity.END; setPadding(0, dp(8), 0, 0) }
        if (status == DownloadManager.STATUS_SUCCESSFUL) actions.addView(kit.smallButton("Open", primary = true) { downloads.open(d) }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(8) })
        actions.addView(kit.smallButton(if (running) "Cancel" else "Delete", danger = true) { downloads.remove(d); env.sidebar().renderBody() })
        row.addView(actions, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        into.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        return running
    }
}

class ScriptsPanel(private val env: PanelEnv, private val scripts: UserscriptStore) : SidebarPanel {
    override val id = "scripts"; override val label = "Scripts"; override val icon = "code"; override val searchHint: String? = "Search scripts"
    private val k = PanelKit(env)
    private val kit get() = env.theme.kit
    private val context get() = env.context
    private fun dp(v: Int) = k.dp(v)

    override fun render(body: LinearLayout, query: String) {
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(4), 0, dp(8)) }
        head.addView(kit.text("Userscripts run in the page after it loads.", 12f, kit.mute), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        head.addView(kit.smallButton("Add script", primary = true) { showAdd() })
        body.addView(head)
        val list = scripts.all().filter { k.matches(query, it.name, it.matches.joinToString(" ")) }
        if (list.isEmpty()) { k.emptyState(body, "code", if (query.isEmpty()) "No scripts yet" else "No matches", if (query.isEmpty()) "Add a userscript to change how a site looks or behaves. Chrome extensions are not supported." else "No script matches that search."); return }
        k.listCard(body, list) { sc ->
            val sw = Switch(context).apply { isChecked = sc.enabled; setOnCheckedChangeListener { _, on -> scripts.setEnabled(sc.id, on) } }
            val del = k.iconButton("trash", "Delete ${sc.name}", 32, kit.danger) { scripts.remove(sc.id); env.sidebar().renderBody() }
            val right = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; addView(sw); addView(del) }
            kit.row(kit.icon("code", kit.accent, 22), sc.name, sc.matches.joinToString(", "), right)
        }
    }

    private fun showAdd() {
        val form = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val name = EditText(context).apply { hint = "Name" ; setSingleLine() }
        val pats = EditText(context).apply { hint = "URL patterns, e.g. https://example.com/*"; setSingleLine() }
        val code = EditText(context).apply { hint = "JavaScript (max 20 KB)"; minLines = 5; gravity = Gravity.TOP; textSize = 12f; typeface = android.graphics.Typeface.MONOSPACE }
        form.addView(name); form.addView(pats); form.addView(code)
        val dialog = AlertDialog.Builder(context).setTitle("Add userscript").setView(form)
            .setNegativeButton("Cancel", null).setPositiveButton("Save", null).create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val err = scripts.add(name.text.toString(), pats.text.toString(), code.text.toString())
            if (err != null) env.toast(err) else { dialog.dismiss(); env.sidebar().renderBody() }
        } }
        dialog.show()
    }
}
