package io.github.mackdex.browser.ui

import android.app.ActivityManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.mackdex.browser.engine.EngineTab
import io.github.mackdex.browser.engine.UrlPolicy
import org.json.JSONArray
import org.json.JSONObject

/** What developer tools need from the browser. */
interface DevHost {
    val currentTab: EngineTab?
    var remoteDebugging: Boolean
    fun close()
}

/**
 * Built-in developer tools drawer: console (capture, filter, evaluate), network log, and a quick page inspector.
 * Console and network entries are kept per tab in small ring buffers, so closing the drawer loses nothing.
 */
class DevTools(private val context: Context, private var kit: Kit, private val host: DevHost) {
    private class Line(val level: String, val text: String, val time: Long = System.currentTimeMillis())
    private class Net(val method: String, val url: String, val kind: String, val blocked: Boolean, val status: Int)

    private val console = HashMap<Int, ArrayDeque<Line>>()
    private val network = HashMap<Int, ArrayDeque<Net>>()
    private val ui = Handler(Looper.getMainLooper())
    private enum class Page { CONSOLE, NETWORK, INSPECT }
    private var page = Page.CONSOLE
    private var filter = ""
    private var level = 0 // 0 all, 1 warnings and errors, 2 errors
    private var inspectText = ""
    var isOpen = false
        private set

    val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; elevation = 6f * context.resources.displayMetrics.density }
    private val body = FrameLayout(context)
    private var scroll: ScrollView? = null
    private val tabsRow = LinearLayout(context)

    fun restyle(k: Kit) { kit = k; if (isOpen) render() }

    fun onConsole(tab: EngineTab, lvl: String, msg: String, source: String, line: Int) {
        val where = source.substringAfterLast('/').takeIf { it.isNotEmpty() }?.let { "  $it:$line" } ?: ""
        add(console, tab.id, Line(lvl, msg + where))
        if (isOpen && page == Page.CONSOLE && tab === host.currentTab) ui.post { renderBody(keepScroll = true) }
    }

    /** Background thread: only touches the buffer, then posts a redraw. */
    fun onRequest(tab: EngineTab, method: String, url: String, kind: String, blocked: Boolean, status: Int) {
        val q = synchronized(network) { network.getOrPut(tab.id) { ArrayDeque() } }
        synchronized(q) { q.addLast(Net(method, url, kind, blocked, status)); while (q.size > MAX) q.removeFirst() }
        if (isOpen && page == Page.NETWORK && tab === host.currentTab) { ui.removeCallbacks(redrawNet); ui.postDelayed(redrawNet, 400) }
    }

    private val redrawNet = Runnable { if (isOpen && page == Page.NETWORK) renderBody(keepScroll = true) }

    fun onNavigation(tab: EngineTab) { if (tab === host.currentTab) inspectText = ""; synchronized(network) { network[tab.id]?.let { q -> synchronized(q) { q.clear() } } } }
    fun forget(tab: EngineTab) { console.remove(tab.id); synchronized(network) { network.remove(tab.id) } }

    private fun <T> add(m: HashMap<Int, ArrayDeque<T>>, id: Int, v: T) {
        val q = m.getOrPut(id) { ArrayDeque() }; q.addLast(v); while (q.size > MAX) q.removeFirst()
    }

    fun open() { isOpen = true; root.visibility = View.VISIBLE; render() }
    fun close() { isOpen = false; root.visibility = View.GONE; host.close() }

    private fun render() {
        root.removeAllViews()
        val d = kit.dp(1)
        root.setBackgroundColor(Color.WHITE)
        root.addView(View(context).apply { setBackgroundColor(kit.line) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
        tabsRow.removeAllViews()
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(10), kit.dp(4), kit.dp(6), kit.dp(4)); setBackgroundColor(Color.parseColor("#FFF5F7FB")) }
        bar.addView(kit.icon("devtools", kit.accent, 18), LinearLayout.LayoutParams(kit.dp(18), kit.dp(18)).apply { marginEnd = kit.dp(8) })
        listOf("Console" to Page.CONSOLE, "Network" to Page.NETWORK, "Inspect" to Page.INSPECT).forEach { (label, p) ->
            bar.addView(kit.text(label, 13f, if (p == page) kit.accent else kit.mute, p == page).apply {
                setPadding(kit.dp(12), kit.dp(8), kit.dp(12), kit.dp(8))
                background = kit.ripple(if (p == page) kit.shape(kit.accentSoft, kit.dp(8)) else null, kit.dp(8))
                setOnClickListener { page = p; render() }
            })
        }
        bar.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        bar.addView(kit.icon("close", kit.mute, 18).apply { setPadding(d * 6, d * 6, d * 6, d * 6); background = kit.ripple(null, kit.dp(18)); contentDescription = "Close developer tools"; setOnClickListener { close() } }, LinearLayout.LayoutParams(kit.dp(36), kit.dp(36)))
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        renderBody(keepScroll = false)
    }

    private fun renderBody(keepScroll: Boolean) {
        val sy = if (keepScroll) scroll?.scrollY ?: 0 else 0
        val stick = scroll?.let { s -> s.getChildAt(0)?.let { c -> s.scrollY + s.height >= c.height - kit.dp(24) } } ?: true
        body.removeAllViews()
        when (page) {
            Page.CONSOLE -> consoleView()
            Page.NETWORK -> networkView()
            Page.INSPECT -> inspectView()
        }
        scroll?.let { sv -> sv.post { sv.post { if (keepScroll && !stick) sv.scrollTo(0, sy) else sv.fullScroll(View.FOCUS_DOWN) } } } // twice: wait for the new rows to be laid out
    }

    private fun mono(t: String, color: Int) = TextView(context).apply {
        text = t; textSize = 11.5f; setTextColor(color); typeface = Typeface.MONOSPACE; setPadding(kit.dp(10), kit.dp(3), kit.dp(10), kit.dp(3))
    }

    private fun listShell(top: View, list: LinearLayout, bottom: View?): View {
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val sv = ScrollView(context).apply { addView(list) }
        scroll = sv
        col.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        if (bottom != null) col.addView(bottom, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return col
    }

    private fun consoleView() {
        val tab = host.currentTab
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val lines = tab?.let { console[it.id] }.orEmpty().filter { l ->
            (level == 0 || (level == 1 && l.level in setOf("warn", "error")) || (level == 2 && l.level == "error")) && (filter.isEmpty() || l.text.contains(filter, true))
        }
        if (lines.isEmpty()) list.addView(kit.empty("devtools", "Console is empty", "Page logs and errors appear here. Type JavaScript below to run it in the page."))
        for (l in lines) {
            val c = when (l.level) { "error" -> Color.parseColor("#FFC5382F"); "warn" -> Color.parseColor("#FF9A6700"); "info", "debug" -> kit.mute; "in" -> kit.accent; "out" -> Color.parseColor("#FF1F7A4D"); else -> kit.ink }
            val prefix = when (l.level) { "error" -> "✖ "; "warn" -> "▲ "; "in" -> "› "; "out" -> "← "; else -> "" }
            list.addView(mono(prefix + l.text, c).apply {
                if (l.level == "error") setBackgroundColor(Color.parseColor("#FFFDF0EF"))
                if (l.level == "warn") setBackgroundColor(Color.parseColor("#FFFFF8E6"))
            })
        }
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(8), kit.dp(6), kit.dp(8), kit.dp(6)) }
        top.addView(kit.searchField("Filter") { filter = it; renderBody(false) }, LinearLayout.LayoutParams(0, kit.dp(38), 1f))
        top.addView(kit.segmented(listOf("All", "Warn+", "Errors"), level) { level = it; renderBody(false) }, LinearLayout.LayoutParams(kit.dp(190), ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = kit.dp(8) })
        top.addView(kit.smallButton("Clear") { tab?.let { console[it.id]?.clear() }; renderBody(false) }.apply { (layoutParams as LinearLayout.LayoutParams).marginStart = kit.dp(8) })
        val input = EditText(context).apply {
            hint = "Run JavaScript in this page"; textSize = 13f; setSingleLine(); typeface = Typeface.MONOSPACE; background = null; setTextColor(kit.ink); setHintTextColor(kit.faint)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO or android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = android.view.inputmethod.EditorInfo.TYPE_CLASS_TEXT or android.view.inputmethod.EditorInfo.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val run = { code: String ->
            val t = host.currentTab
            if (t != null && code.isNotBlank()) {
                add(console, t.id, Line("in", code))
                val wrapped = "(function(){try{var r=(0,eval)(${JSONObject.quote(code)});return (typeof r==='undefined')?'undefined':(typeof r==='object'?JSON.stringify(r):String(r))}catch(e){return 'Error: '+e}})()"
                t.evaluate(wrapped) { res -> add(console, t.id, Line("out", res?.let { runCatching { JSONArray("[$it]").get(0).toString() }.getOrDefault(it) } ?: "(no result: tab is asleep)")); renderBody(true) }
                renderBody(true)
            }
        }
        input.setOnEditorActionListener { v, _, _ -> run(v.text.toString()); v.text = ""; true }
        val bottom = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(10), 0, kit.dp(10), 0); setBackgroundColor(Color.parseColor("#FFF5F7FB")) }
        bottom.addView(kit.text("›", 16f, kit.accent, true).apply { setPadding(0, 0, kit.dp(8), 0) })
        bottom.addView(input, LinearLayout.LayoutParams(0, kit.dp(44), 1f))
        body.addView(listShell(top, list, bottom), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun networkView() {
        val tab = host.currentTab
        val items = tab?.let { t -> synchronized(network) { network[t.id] }?.let { q -> synchronized(q) { q.toList() } } }.orEmpty()
            .filter { filter.isEmpty() || it.url.contains(filter, true) || it.kind.contains(filter, true) }
        val blocked = items.count { it.blocked }
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        if (items.isEmpty()) list.addView(kit.empty("tasks", "No requests yet", "Reload the page with this tab open to record its requests."))
        for (n in items) {
            val host = runCatching { java.net.URI(n.url).host }.getOrNull().orEmpty()
            val path = n.url.substringAfter(host, n.url).take(120)
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(10), kit.dp(5), kit.dp(10), kit.dp(5)); if (n.blocked) setBackgroundColor(Color.parseColor("#FFFDF0EF")) }
            val status = when { n.blocked -> "blocked"; n.status >= 400 -> n.status.toString(); n.status > 0 -> n.status.toString(); else -> "ok" }
            val sc = when { n.blocked -> Color.parseColor("#FFC5382F"); n.status >= 400 -> Color.parseColor("#FF9A6700"); else -> Color.parseColor("#FF1F7A4D") }
            row.addView(kit.text(status, 11f, sc, true).apply { width = kit.dp(52) })
            row.addView(kit.text(n.kind, 11f, kit.mute).apply { width = kit.dp(62) })
            row.addView(kit.text(n.method, 11f, kit.mute, false, 1).apply { width = kit.dp(64) })
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            col.addView(kit.text(host, 12.5f, kit.ink, true, 1))
            col.addView(kit.text(path, 11f, kit.mute, false, 1))
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            list.addView(row)
            list.addView(View(context).apply { setBackgroundColor(Color.parseColor("#FFF0F2F7")) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
        }
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(8), kit.dp(6), kit.dp(8), kit.dp(6)) }
        top.addView(kit.searchField("Filter by URL or type") { filter = it; renderBody(false) }, LinearLayout.LayoutParams(0, kit.dp(38), 1f))
        top.addView(kit.text("${items.size} requests · $blocked blocked", 12f, kit.mute).apply { setPadding(kit.dp(10), 0, kit.dp(6), 0) })
        top.addView(kit.smallButton("Clear") { tab?.let { onNavigation(it) }; renderBody(false) })
        val foot = kit.text("Status is shown for blocked requests and HTTP errors; WebView does not report other response codes.", 11f, kit.faint).apply { setPadding(kit.dp(10), kit.dp(4), kit.dp(10), kit.dp(4)) }
        body.addView(listShell(top, list, foot), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun inspectView() {
        val tab = host.currentTab
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(10), kit.dp(8), kit.dp(10), kit.dp(8)) }
        val out = mono(inspectText.ifEmpty { "Pick an inspector below." }, kit.ink).apply { setPadding(kit.dp(4), kit.dp(8), kit.dp(4), kit.dp(8)); setTextIsSelectable(true) }
        fun show(t: String) { inspectText = t; out.text = t }
        fun js(code: String, fmt: (JSONObject) -> String) {
            val t = tab ?: return
            t.evaluate("(function(){try{return JSON.stringify($code)}catch(e){return JSON.stringify({error:String(e)})}})()") { raw ->
                val txt = try { fmt(JSONObject(JSONArray("[$raw]").getString(0))) } catch (e: Exception) { "Could not read the page (${e.message})" }
                show(txt)
            }
        }
        val chips = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        chips.addView(kit.smallButton("Page") {
            val t = tab ?: return@smallButton
            show("URL      ${t.url}\nTitle    ${t.title}\nProfile  ${t.profile}${if (t.isPrivate) " (private)" else ""}\nDesktop  ${t.desktopMode}\nState    ${if (t.isSleeping) "sleeping" else "awake"}\nAgent    ${t.userAgent}")
        })
        chips.addView(kit.smallButton("DOM") {
            js("{els:document.getElementsByTagName('*').length,scripts:document.scripts.length,images:document.images.length,links:document.links.length,forms:document.forms.length,iframes:document.querySelectorAll('iframe').length,doctype:document.doctype?document.doctype.name:'none',lang:document.documentElement.lang,title:document.title,size:document.documentElement.outerHTML.length}") { o ->
                "elements   ${o.optInt("els")}\nscripts    ${o.optInt("scripts")}\nimages     ${o.optInt("images")}\nlinks      ${o.optInt("links")}\nforms      ${o.optInt("forms")}\niframes    ${o.optInt("iframes")}\ndoctype    ${o.optString("doctype")}\nlang       ${o.optString("lang")}\nhtml size  ${o.optInt("size")} chars"
            }
        }.apply { (layoutParams as LinearLayout.LayoutParams).marginStart = kit.dp(8) })
        chips.addView(kit.smallButton("Storage") {
            js("{cookies:document.cookie?document.cookie.split(';').length:0,ls:Object.keys(localStorage),ss:Object.keys(sessionStorage)}") { o ->
                fun keys(a: JSONArray) = (0 until a.length()).joinToString("\n") { "  " + a.getString(it) }.ifEmpty { "  (none)" }
                "cookies visible to scripts: ${o.optInt("cookies")}\n\nlocalStorage (${o.getJSONArray("ls").length()})\n${keys(o.getJSONArray("ls"))}\n\nsessionStorage (${o.getJSONArray("ss").length()})\n${keys(o.getJSONArray("ss"))}"
            }
        }.apply { (layoutParams as LinearLayout.LayoutParams).marginStart = kit.dp(8) })
        list.addView(chips)
        list.addView(out)
        val remote = kit.toggleRow("Remote debugging", "Inspect this browser from Chrome on a PC: chrome://inspect over USB. Leave off unless you need it.", host.remoteDebugging, { host.remoteDebugging = it })
        val card = kit.card().apply { addView(remote) }
        val sv = ScrollView(context).apply { addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(list); addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(kit.dp(10), kit.dp(4), kit.dp(10), kit.dp(10)) }) }) }
        scroll = null
        body.addView(sv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private companion object { const val MAX = 400 }
}

/** What the task manager needs from the browser. */
interface TaskHost {
    fun tabs(): List<EngineTab>
    val currentTab: EngineTab?
    fun blocked(tab: EngineTab): Int
    fun sleep(tab: EngineTab)
    fun end(tab: EngineTab)
    fun select(tab: EngineTab)
    fun thumbnailBytes(): Int
    fun close()
}

/** Live table of tabs: state, blocked trackers, profile, plus End / Sleep. Refreshes once a second while visible. */
class TaskManager(private val context: Context, private var kit: Kit, private val host: TaskHost) {
    private val ui = Handler(Looper.getMainLooper())
    val root = FrameLayout(context).apply { visibility = View.GONE; setBackgroundColor(Color.parseColor("#66101626")); isClickable = true; setOnClickListener { close() } }
    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val summary = TextView(context)
    private val tick = object : Runnable { override fun run() { if (root.visibility == View.VISIBLE) { fill(); ui.postDelayed(this, 1000) } } }

    fun restyle(k: Kit) { kit = k }
    val isOpen get() = root.visibility == View.VISIBLE

    fun open() {
        root.removeAllViews()
        val card = kit.card().apply { elevation = kit.dp(8).toFloat(); isClickable = true }
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(16), kit.dp(12), kit.dp(8), kit.dp(6)) }
        head.addView(kit.icon("tasks", kit.accent, 20), LinearLayout.LayoutParams(kit.dp(20), kit.dp(20)).apply { marginEnd = kit.dp(10) })
        head.addView(kit.text("Task manager", 16f, kit.ink, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(kit.icon("close", kit.mute, 18).apply { setPadding(kit.dp(7), kit.dp(7), kit.dp(7), kit.dp(7)); background = kit.ripple(null, kit.dp(18)); setOnClickListener { close() } }, LinearLayout.LayoutParams(kit.dp(36), kit.dp(36)))
        card.addView(head)
        summary.apply { textSize = 12f; setTextColor(kit.mute); setPadding(kit.dp(16), 0, kit.dp(16), kit.dp(8)) }
        card.addView(summary)
        card.addView(kit.hairline())
        card.addView(ScrollView(context).apply { addView(list) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(card, FrameLayout.LayoutParams(kit.dp(560), kit.dp(420), Gravity.CENTER).apply { }.also { lp -> root.addOnLayoutChangeListener { v, l, t, r, b, _, _, _, _ ->
            val w = r - l; val h = b - t
            lp.width = minOf(kit.dp(560), (w * 0.94f).toInt()); lp.height = minOf(kit.dp(420), (h * 0.86f).toInt()); card.layoutParams = lp } })
        root.visibility = View.VISIBLE
        fill(); ui.removeCallbacks(tick); ui.postDelayed(tick, 1000)
    }

    fun close() { root.visibility = View.GONE; ui.removeCallbacks(tick); host.close() }

    private fun fill() {
        val tabs = host.tabs()
        val awake = tabs.count { !it.isSleeping }
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val pss = try { am.getProcessMemoryInfo(intArrayOf(android.os.Process.myPid()))[0].totalPss / 1024 } catch (_: Exception) { -1 }
        summary.text = "${tabs.size} tabs · $awake awake · ${tabs.size - awake} sleeping · browser process ${if (pss >= 0) "$pss MB" else "n/a"} · thumbnails ${host.thumbnailBytes() / 1024} KB\nPer-tab memory is not reported by Android WebView: the figure is the whole app, renderers included."
        list.removeAllViews()
        for (t in tabs) {
            val cur = t === host.currentTab
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(16), kit.dp(8), kit.dp(10), kit.dp(8)); if (cur) setBackgroundColor(kit.accentSoft) }
            val hostName = runCatching { java.net.URI(t.url).host }.getOrNull().orEmpty().ifEmpty { "New tab" }
            row.addView(kit.letterBadge(hostName, 26), LinearLayout.LayoutParams(kit.dp(26), kit.dp(26)).apply { marginEnd = kit.dp(10) })
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            col.addView(kit.text(t.title.ifBlank { hostName }, 13.5f, kit.ink, true, 1))
            col.addView(kit.text("$hostName · ${if (t.isPrivate) "private" else t.profile}", 11.5f, kit.mute, false, 1))
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = kit.dp(8) })
            val state = if (t.isSleeping) "Sleeping" else if (cur) "Active" else "Awake"
            row.addView(kit.text(state, 12f, if (t.isSleeping) kit.faint else if (cur) kit.accent else Color.parseColor("#FF1F7A4D"), true).apply { width = kit.dp(70) })
            row.addView(kit.text("${host.blocked(t)} blocked", 12f, kit.mute).apply { width = kit.dp(80) })
            if (!t.isSleeping && !cur) row.addView(kit.smallButton("Sleep") { host.sleep(t); fill() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(34)).apply { marginEnd = kit.dp(6) })
            row.addView(kit.smallButton("End", danger = true) { host.end(t); fill() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(34)))
            row.setOnClickListener { host.select(t); close() }
            list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            list.addView(kit.hairline(16))
        }
    }
}
