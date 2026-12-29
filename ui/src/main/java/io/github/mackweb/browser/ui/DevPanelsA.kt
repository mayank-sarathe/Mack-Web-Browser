package io.github.mackweb.browser.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.mackweb.browser.engine.DevLogic
import io.github.mackweb.browser.engine.EngineTab
import org.json.JSONArray
import org.json.JSONObject

// =====================================================================================================================
// Console
// =====================================================================================================================
class ConsolePanel(private val c: DevCtx) : DevCtx.Panel() {
    private class Line(val level: String, val text: String, val where: String = "")
    private val lines = HashMap<Int, ArrayDeque<Line>>()
    private var level = 0           // 0 all, 1 errors, 2 warnings, 3 info, 4 debug
    private var filter = ""
    private var preserve = false
    private val history = ArrayList<String>(); private var hist = -1
    private var list: LinearLayout? = null
    private var sv: ScrollView? = null
    private var input: EditText? = null
    private val expanded = HashSet<Line>()
    private val kit get() = c.kit

    fun focusEval() { input?.requestFocus() }
    fun forget(t: EngineTab) { synchronized(lines) { lines.remove(t.id) } }
    override fun onNavigation() { if (!preserve) c.tab?.let { t -> synchronized(lines) { lines[t.id]?.clear() } }; c.ui.post { refresh() } }

    fun add(tab: EngineTab, lvl: String, msg: String, source: String, line: Int) {
        if (DevLogic.ignored(c.ignore, msg + " " + source)) return
        val where = source.substringAfterLast('/').takeIf { it.isNotEmpty() }?.let { "$it:$line" } ?: ""
        synchronized(lines) { val q = lines.getOrPut(tab.id) { ArrayDeque() }; q.addLast(Line(lvl, msg, where)); while (q.size > 800) q.removeFirst() }
        if (tab === c.tab) c.ui.post { refresh() }
    }

    private fun levelOk(l: Line) = when (level) { 1 -> l.level == "error"; 2 -> l.level == "warn"; 3 -> l.level == "info" || l.level == "log"; 4 -> l.level == "debug"; else -> true }
    private fun textOk(l: Line): Boolean {
        if (filter.isEmpty()) return true
        return try { Regex(filter, RegexOption.IGNORE_CASE).containsMatchIn(l.text) } catch (_: Exception) { l.text.contains(filter, true) }
    }

    private fun refresh() {
        val l = list ?: return; val s = sv ?: return
        val stick = s.scrollY + s.height >= (s.getChildAt(0)?.height ?: 0) - kit.dp(30)
        l.removeAllViews()
        val shown = c.tab?.let { t -> synchronized(lines) { lines[t.id]?.toList() } }.orEmpty().filter { levelOk(it) && textOk(it) }
        if (shown.isEmpty()) l.addView(kit.empty("devtools", "Console is empty", "Page logs, uncaught errors and rejected promises appear here. Run JavaScript below; \$0 is the element selected in Elements."))
        shown.forEach { ln ->
            val col = when (ln.level) { "error" -> c.ERR; "warn" -> c.WARN; "info", "debug" -> kit.mute; "in" -> kit.accent; "out" -> c.OK; else -> kit.ink }
            val prefix = when (ln.level) { "error" -> "✖ "; "warn" -> "▲ "; "in" -> "› "; "out" -> "← "; else -> "" }
            val long = ln.text.length > 260 || ln.text.count { it == '\n' } > 3
            val open = ln in expanded
            val tv = c.mono(prefix + ln.text + if (ln.where.isNotEmpty()) "   ${ln.where}" else "", col).apply {
                if (long && !open) { maxLines = 4; ellipsize = android.text.TextUtils.TruncateAt.END }
                if (ln.level == "error") setBackgroundColor(Color.parseColor("#14C5382F")); if (ln.level == "warn") setBackgroundColor(Color.parseColor("#1AF2B01E"))
                if (long) setOnClickListener { if (open) expanded.remove(ln) else expanded.add(ln); refresh() }
                setOnLongClickListener { c.copy("line", ln.text); true }
            }
            l.addView(tv); l.addView(c.divider())
        }
        if (stick) s.post { s.post { s.fullScroll(View.FOCUS_DOWN) } }
    }

    private fun run(code: String) {
        val t = c.tab ?: return
        if (code.isBlank()) return
        history.add(code); hist = history.size
        synchronized(lines) { lines.getOrPut(t.id) { ArrayDeque() }.addLast(Line("in", code)) }
        refresh()
        c.call("run(${JSONObject.quote(code)})") { r ->
            synchronized(lines) { lines.getOrPut(t.id) { ArrayDeque() }.addLast(Line(if (r?.startsWith("Error:") == true) "error" else "out", r ?: "(tab is asleep)")) }
            refresh()
        }
    }

    private var wrap: FrameLayout? = null
    override fun build(): View { val w = FrameLayout(c.context); wrap = w; w.addView(content()); return w }
    private fun rebuild() { wrap?.let { it.removeAllViews(); it.addView(content()) } }

    private fun content(): View {
        val col = LinearLayout(c.context).apply { orientation = LinearLayout.VERTICAL }
        val f = kit.searchField("Filter (text or /regex/)") { filter = it.trim().removeSurrounding("/"); refresh() }
        val top = c.bar(f.also { it.layoutParams = LinearLayout.LayoutParams(0, kit.dp(48), 1f) }, c.gap(8),
            c.toggle({ if (preserve) "Preserve log ✓" else "Preserve log" }) { preserve = !preserve },
            c.gap(6), kit.smallButton("Clear") { c.tab?.let { t -> synchronized(lines) { lines[t.id]?.clear() } }; refresh() })
        col.addView(top, c.full())
        col.addView(c.chips(listOf("All", "Errors", "Warnings", "Info", "Debug"), level) { level = it; rebuild() })
        val l = c.vlist(); list = l; val s = c.scroll(l); sv = s
        col.addView(s, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val inp = c.input("Run JavaScript (multi-line; \$0 is the selected element)", "", 5).also { input = it }
        inp.setOnKeyListener { _, code, ev ->
            if (ev.action != KeyEvent.ACTION_DOWN) false
            else if (code == KeyEvent.KEYCODE_ENTER && ev.isCtrlPressed) { run(inp.text.toString()); inp.setText(""); true }
            else if (code == KeyEvent.KEYCODE_DPAD_UP && inp.text.lines().size <= 1 && history.isNotEmpty()) { hist = (hist - 1).coerceAtLeast(0); inp.setText(history[hist]); inp.setSelection(inp.text.length); true }
            else if (code == KeyEvent.KEYCODE_DPAD_DOWN && inp.text.lines().size <= 1 && history.isNotEmpty()) { hist = (hist + 1).coerceAtMost(history.size); inp.setText(history.getOrElse(hist) { "" }); inp.setSelection(inp.text.length); true } else false
        }
        fun navBtn(label: String, d: Int) = kit.smallButton(label) { if (history.isNotEmpty()) { hist = (hist + d).coerceIn(0, history.size); inp.setText(history.getOrElse(hist) { "" }); inp.setSelection(inp.text.length) } }
        val bottom = c.bar(kit.text("›", 18f, kit.accent, true).apply { setPaddingRelative(0, 0, kit.dp(6), 0) }, inp.also { it.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }, c.gap(6), navBtn("↑", -1), c.gap(4), navBtn("↓", 1), c.gap(6),
            kit.smallButton("Run", primary = true) { run(inp.text.toString()); inp.setText("") }).also { it.setBackgroundColor(kit.surfaceCanvas) }
        col.addView(bottom, c.full())
        refresh()
        return col
    }
}

// =====================================================================================================================
// Network
// =====================================================================================================================
class NetworkPanel(private val c: DevCtx) : DevCtx.Panel() {
    private class NRow(val key: String, val gen: Int, var kind: DevLogic.Chip, var method: String, var url: String, var status: Int, var dur: Int, var size: Long, var start: Int,
                       var pending: Boolean, var mime: String, var error: String?, val src: Int, val id: Int, val blocked: Boolean = false)
    private val rows = LinkedHashMap<String, NRow>()
    private val nativeRows = ArrayList<NRow>()
    private var chip = DevLogic.Chip.ALL
    private var filter = ""
    private var preserve = false
    private var detail: NRow? = null
    private var detailTab = 0
    private var list: LinearLayout? = null
    private var stat: TextView? = null
    private var host: FrameLayout? = null
    private val kit get() = c.kit

    fun forget(t: EngineTab) { synchronized(nativeRows) { nativeRows.clear() } }
    fun native(tab: EngineTab, method: String, url: String, kind: String, blocked: Boolean, status: Int) {
        if (!blocked) return
        synchronized(nativeRows) { nativeRows += NRow("n${nativeRows.size}:$url", c.navGen, DevLogic.kindOf(kind, url), method, url, 0, 0, 0, 0, false, "", "Blocked by Shields", 2, 0, true); if (nativeRows.size > 300) nativeRows.removeAt(0) }
    }
    override fun onNavigation() { if (!preserve) { rows.clear(); synchronized(nativeRows) { nativeRows.clear() } }; detail = null }

    override fun tick() { if (detail == null) poll() }

    private fun poll() {
        val gen = c.navGen
        c.json("net_()") { a ->
            (a as? JSONArray)?.let { arr -> for (i in 0 until arr.length()) arr.getJSONObject(i).let { o ->
                val k = "a$gen:${o.getInt("id")}"
                val kind = DevLogic.kindOf(o.optString("type"), o.getString("url"), o.optString("mime"))
                rows.getOrPut(k) { NRow(k, gen, kind, "", "", 0, 0, 0, 0, true, "", null, 0, o.getInt("id")) }.apply {
                    method = o.optString("method"); url = o.getString("url"); status = o.optInt("status"); dur = o.optInt("dur"); size = o.optLong("size"); start = o.optInt("start"); pending = o.optBoolean("pending"); mime = o.optString("mime"); error = o.optString("error").ifEmpty { null }; this.kind = kind }
            } }
            c.json("res()") { b ->
                (b as? JSONArray)?.let { arr ->
                    val agentUrls = rows.values.filter { it.src == 0 && it.gen == gen }.map { it.url }.toSet()
                    for (i in 0 until arr.length()) arr.getJSONObject(i).let { o ->
                        val init = o.optString("i"); val u = o.getString("u")
                        if ((init == "fetch" || init == "xmlhttprequest") && u in agentUrls) return@let
                        val k = "r$gen:$u:${o.optInt("s")}"
                        rows.getOrPut(k) { NRow(k, gen, DevLogic.kindOf(init, u), "GET", u, o.optInt("c"), o.optInt("d"), o.optLong("z"), o.optInt("s"), false, "", null, 1, 0) }.apply { status = o.optInt("c"); dur = o.optInt("d"); size = o.optLong("z") }
                    }
                }
                renderList()
            }
        }
    }

    private fun all(): List<NRow> {
        val n = synchronized(nativeRows) { nativeRows.toList() }
        return (rows.values + n).filter { r ->
            DevLogic.matches(chip, DevLogic.Row(r.kind, r.url, r.blocked), filter) && !DevLogic.ignored(c.ignore, r.url)
        }.sortedBy { it.gen * 1_000_000 + it.start }
    }

    private fun statusColor(r: NRow) = when { r.blocked -> c.ERR; r.error != null -> c.ERR; r.pending -> kit.mute; r.status >= 400 -> c.ERR; r.status >= 300 -> c.WARN; r.status == 0 -> kit.mute; else -> c.OK }
    private fun fmtSize(b: Long) = if (b <= 0) "–" else if (b < 1024) "$b B" else if (b < 1_048_576) "%.1f kB".format(java.util.Locale.US, b / 1024.0) else "%.1f MB".format(java.util.Locale.US, b / 1_048_576.0)

    private fun renderList() {
        val l = list ?: return
        val items = all()
        stat?.text = "${items.size} requests · ${items.count { it.blocked }} blocked · ${fmtSize(items.sumOf { it.size })}"
        l.removeAllViews()
        if (items.isEmpty()) { l.addView(kit.empty("tasks", "No requests yet", "Reload the page with developer tools open. Fetch/XHR show full detail; images, scripts and styles come from resource timing; Shields-blocked requests are marked.")); return }
        val maxEnd = items.maxOf { it.start + it.dur }.coerceAtLeast(1).toFloat()
        items.takeLast(400).forEach { r ->
            val row = LinearLayout(c.context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(10), c.rowPad, kit.dp(10), c.rowPad); if (r.blocked) setBackgroundColor(Color.parseColor("#14C5382F")); background = kit.ripple(background); setOnClickListener { detail = r; renderHost() } }
            val st = if (r.blocked) "blocked" else if (r.error != null) "failed" else if (r.pending) "…" else if (r.status == 0) "–" else r.status.toString()
            row.addView(kit.tnum(kit.text(st, 11.5f, statusColor(r), true)).apply { width = kit.dp(54) })
            row.addView(kit.text(r.method, 11f, kit.mute, false, 1).apply { width = kit.dp(52) })
            val u = runCatching { java.net.URI(r.url) }.getOrNull()
            val name = (u?.path?.substringAfterLast('/')?.ifEmpty { "/" } ?: r.url).let { it + (u?.query?.let { q -> "?" + q.take(30) } ?: "") }
            val colv = LinearLayout(c.context).apply { orientation = LinearLayout.VERTICAL }
            colv.addView(kit.text(name, 12.5f, kit.ink, true, 1)); colv.addView(kit.text(u?.host.orEmpty(), 11f, kit.mute, false, 1))
            row.addView(colv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(kit.text(r.kind.label.takeIf { it != "All" } ?: "Other", 11f, kit.mute, false, 1).apply { width = kit.dp(66); gravity = Gravity.END })
            row.addView(kit.tnum(kit.text(fmtSize(r.size), 11f, kit.mute, false, 1)).apply { width = kit.dp(60); gravity = Gravity.END })
            row.addView(kit.tnum(kit.text(if (r.dur > 0) "${r.dur} ms" else "–", 11f, kit.mute, false, 1)).apply { width = kit.dp(58); gravity = Gravity.END })
            val wf = object : View(c.context) {
                val p = Paint().apply { color = statusColor(r) and 0x00FFFFFF or 0xCC000000.toInt() }
                override fun onDraw(cv: Canvas) { val w = width.toFloat(); val x0 = w * r.start / maxEnd; val x1 = (w * (r.start + r.dur.coerceAtLeast(2)) / maxEnd).coerceAtLeast(x0 + 3f); cv.drawRoundRect(x0, height * .35f, x1, height * .65f, 3f, 3f, p) }
            }
            row.addView(wf, LinearLayout.LayoutParams(kit.dp(90), kit.dp(18)).apply { marginStart = kit.dp(8) })
            l.addView(row); l.addView(c.divider())
        }
    }

    private fun renderHost() {
        val h = host ?: return; h.removeAllViews()
        h.addView(if (detail == null) listView() else detailView(detail!!), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun listView(): View {
        val col = LinearLayout(c.context).apply { orientation = LinearLayout.VERTICAL }
        val f = kit.searchField("Filter by URL") { filter = it.trim(); renderList() }
        (f.getChildAt(1) as? android.widget.EditText)?.setText(filter) // the panel redraws on reload: keep the visible text in step with the active filter
            lateinit var thr: TextView
        thr = kit.smallButton("⏱ " + DevLogic.THROTTLES[c.throttle].label + " ▾") { val pm = android.widget.PopupMenu(c.context, thr); DevLogic.THROTTLES.forEachIndexed { i, t -> pm.menu.add(0, i, i, t.label) }; pm.setOnMenuItemClickListener { mi -> c.throttle = mi.itemId; thr.text = "⏱ " + DevLogic.THROTTLES[c.throttle].label + " ▾"; android.widget.Toast.makeText(c.context, "Throttling affects fetch and XHR only", android.widget.Toast.LENGTH_SHORT).show(); true }; pm.show() }
        col.addView(c.bar(f.also { it.layoutParams = LinearLayout.LayoutParams(0, kit.dp(48), 1f) }, c.gap(8),
            c.toggle({ "Preserve log" + if (preserve) " ✓" else "" }) { preserve = !preserve }, c.gap(6),
            c.toggle({ "Disable cache" + if (c.disableCache) " ✓" else "" }) { c.disableCache = !c.disableCache }, c.gap(6), thr, c.gap(6),
            kit.smallButton("Clear") { rows.clear(); synchronized(nativeRows) { nativeRows.clear() }; c.call("clearNet()"); renderList() }), c.full())
        col.addView(c.chips(DevLogic.Chip.entries.map { it.label }, chip.ordinal) { chip = DevLogic.Chip.entries[it]; renderHost() })
        val st = kit.text("", 11.5f, kit.mute).apply { setPadding(kit.dp(12), kit.dp(2), kit.dp(12), kit.dp(4)) }; stat = st; col.addView(st)
        val l = c.vlist(); list = l
        col.addView(c.scroll(l), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        renderList(); poll()
        return col
    }

    private fun detailView(r: NRow): View {
        val col = LinearLayout(c.context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(c.bar(kit.smallButton("‹ Back") { detail = null; renderHost() }, c.gap(10), kit.text(r.url, 12f, kit.ink, false, 1).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }), c.full())
        col.addView(c.chips(listOf("Headers", "Payload", "Preview", "Timing", "Copy as cURL"), detailTab.coerceAtMost(4)) { detailTab = it; renderHost() })
        val body = c.vlist(); col.addView(c.scroll(body), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        fun fill(o: JSONObject?) {
            body.removeAllViews()
            val rh = o?.optJSONObject("rh"); val hh = o?.optJSONObject("hh")
            fun hdrs(title: String, j: JSONObject?) { body.addView(c.h(title)); if (j == null || j.length() == 0) body.addView(kit.text(if (r.src == 0) "none captured" else "Header details are captured for fetch / XHR requests", 12f, kit.faint).apply { setPaddingRelative(kit.dp(12), 0, 0, kit.dp(6)) }) else j.keys().asSequence().sorted().forEach { k -> body.addView(c.kv(k, j.getString(k))) } }
            when (detailTab) {
                0 -> { body.addView(c.h("General")); body.addView(c.kv("URL", r.url)); body.addView(c.kv("Method", r.method.ifEmpty { "GET" })); body.addView(c.kv("Status", if (r.blocked) "Blocked by Shields" else if (r.status == 0) (r.error ?: "–") else "${r.status} ${o?.optString("rs").orEmpty()}", statusColor(r)))
                    body.addView(c.kv("Type", r.kind.label)); if (r.mime.isNotEmpty()) body.addView(c.kv("Content type", r.mime)); hdrs("Request headers", rh); hdrs("Response headers", hh) }
                1 -> { val b = o?.optString("body").orEmpty(); body.addView(c.h("Request payload")); body.addView(c.mono(if (b.isEmpty() || b == "null") "(none)" else b).apply { setTextIsSelectable(true) }) }
                2 -> { val p = o?.optString("preview").orEmpty(); body.addView(c.h("Response preview")); body.addView(c.mono(if (p.isEmpty()) (if (r.src == 0) "(no text body, or still loading)" else "Preview is available for fetch / XHR responses") else pretty(p)).apply { setTextIsSelectable(true) }) }
                3 -> { body.addView(c.h("Timing")); body.addView(c.kv("Started", "${r.start} ms after navigation")); body.addView(c.kv("Duration", if (r.dur > 0) "${r.dur} ms" else "–")); body.addView(c.kv("Transfer size", fmtSize(r.size)))
                    body.addView(c.kv("State", if (r.pending) "In flight" else if (r.error != null) r.error!! else "Complete")) }
                else -> { val cmd = DevLogic.curl(r.method.ifEmpty { "GET" }, r.url, rh?.let { j -> j.keys().asSequence().associateWith { j.getString(it) } } ?: emptyMap(), o?.optString("body")?.takeIf { it != "null" })
                    body.addView(c.h("cURL")); body.addView(c.mono(cmd).apply { setTextIsSelectable(true) }); body.addView(kit.smallButton("Copy command", primary = true) { c.copy("cURL command", cmd) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = kit.dp(12); topMargin = kit.dp(8) }) }
            }
        }
        fill(null)
        if (r.src == 0) c.json("detail(${r.id})") { fill(it as? JSONObject) }
        return col
    }

    private fun pretty(s: String) = try { if (s.trimStart().startsWith("{")) JSONObject(s).toString(2) else if (s.trimStart().startsWith("[")) JSONArray(s).toString(2) else s } catch (_: Exception) { s }

    override fun build(): View { val h = FrameLayout(c.context); host = h; renderHost(); return h }
}

// =====================================================================================================================
// Elements
// =====================================================================================================================
class ElementsPanel(private val c: DevCtx, private val toConsole: () -> Unit) : DevCtx.Panel() {
    private class N(val id: Int, val nt: Int, val tag: String, var attrs: JSONObject?, val kids: Int, var text: String)
    private var rootN: N? = null
    private val kids = HashMap<Int, List<N>>()
    private val open = HashSet<Int>()
    private var sel: N? = null
    private var sub = 0
    private var treeBox: LinearLayout? = null
    private var detailBox: FrameLayout? = null
    private var computedFilter = ""
    private val kit get() = c.kit
    private var picking = false
    private var wide = false
    private var host: FrameLayout? = null

    override fun onNavigation() { rootN = null; kids.clear(); open.clear(); sel = null; if (picking) picking = false }

    private fun parse(o: JSONObject) = N(o.getInt("id"), o.getInt("nt"), o.optString("t"), o.optJSONObject("a"), o.optInt("k"), o.optString("tx"))

    private fun loadRoot(done: () -> Unit = {}) = c.json("root()") { o -> (o as? JSONObject)?.let { rootN = parse(it); open.add(rootN!!.id); loadKids(rootN!!.id) { done() } } }
    private fun loadKids(id: Int, done: () -> Unit = {}) = c.json("kids($id)") { a -> (a as? JSONArray)?.let { arr -> kids[id] = (0 until arr.length()).map { parse(arr.getJSONObject(it)) } }; renderTree(); done() }

    fun startPick() {
        picking = true
        c.call("pick(true)")
        fun waitPick() { if (!picking) return
            c.call("picked_()") { r -> if (r != null && r != "null" && r.toIntOrNull() != null) { picking = false; reveal(r.toInt()) } else c.ui.postDelayed({ waitPick() }, 350) } }
        waitPick()
    }

    /** Context menu "Inspect element": selects whatever is at that point of the page (as fractions of the view). */
    fun inspectStashed() {
        c.ui.postDelayed({
            c.call("inspectAt()") { r ->
                if (r == null || r.trim('"') != "ok") return@call
                c.call("picked_()") { id -> id?.trim('"')?.toIntOrNull()?.let { reveal(it) } }
            }
        }, 450) // the page agent is installed as the panel opens
    }

    private fun reveal(id: Int) {
        if (rootN == null) { loadRoot { reveal(id) }; return }
        c.json("chain($id)") { a ->
            val chain = (a as? JSONArray)?.let { x -> (0 until x.length()).map { x.getInt(it) } }.orEmpty()
            fun step(i: Int) { if (i >= chain.size) { select(id); return }
                open.add(chain[i]); if (kids.containsKey(chain[i])) step(i + 1) else loadKids(chain[i]) { step(i + 1) } }
            step(0)
        }
    }

    private fun find(id: Int): N? = if (rootN?.id == id) rootN else kids.values.flatten().firstOrNull { it.id == id }

    private fun select(id: Int) {
        sel = find(id); c.call("use($id)") { r -> (try { r?.let { JSONObject(it) } } catch (_: Exception) { null })?.let { sel?.attrs = it.optJSONObject("a") }; renderTree(); renderDetail() }
        c.call("hl($id)")
    }

    private fun renderTree() {
        val box = treeBox ?: return
        box.removeAllViews()
        val r = rootN ?: run { box.addView(kit.empty("layout", "Loading the page structure…", "Tap the target icon above to pick an element on the page.")); return }
        fun draw(n: N, depth: Int) {
            val isEl = n.nt == 1
            val has = isEl && n.kids > 0
            val line = LinearLayout(c.context).apply { gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(kit.dp(6 + depth * 12), c.rowPad, kit.dp(6), c.rowPad); if (sel?.id == n.id) setBackgroundColor(kit.accentSoft); background = kit.ripple(background) }
            val caret = kit.text(if (has) (if (n.id in open) "▾" else "▸") else " ", 12f, kit.mute).apply { width = kit.dp(16) }
            if (has) {
                // The arrow is also touched across the empty indent before it and the whole height of its row. Rows are lower than 48 dp, so it cannot be more.
                val before = minOf(kit.dp(6 + depth * 12), kit.dp(48) - kit.dp(16))
                caret.width = kit.dp(16) + before; caret.gravity = Gravity.CENTER_VERTICAL; caret.setPaddingRelative(before, 0, 0, 0)
                caret.setOnClickListener { if (n.id in open) { open.remove(n.id); renderTree() } else { open.add(n.id); if (kids.containsKey(n.id)) renderTree() else loadKids(n.id) } }
                line.addView(caret, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { marginStart = -before; topMargin = -c.rowPad; bottomMargin = -c.rowPad })
            } else line.addView(caret)
            val sp = if (isEl) {
                val a = n.attrs; val sb = StringBuilder("<" + n.tag)
                a?.keys()?.asSequence()?.take(4)?.forEach { k -> sb.append(' ').append(k).append("=\"").append(a.getString(k).take(36)).append('"') }
                if ((a?.length() ?: 0) > 4) sb.append(" …"); sb.append('>'); SpannableString(sb).also { s -> s.setSpan(ForegroundColorSpan(c.SYN_KEY), 0, n.tag.length + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); val g = sb.indexOf(" "); if (g > 0) s.setSpan(ForegroundColorSpan(c.SYN_VAL), g, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            } else SpannableString("\"" + n.text + "\"").also { it.setSpan(ForegroundColorSpan(kit.mute), 0, it.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            line.addView(c.mono(sp, kit.ink, 12f).apply { setPadding(0, 0, 0, 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            line.setOnClickListener { select(n.id) }
            box.addView(line)
            if (n.id in open) kids[n.id]?.forEach { draw(it, depth + 1) }
        }
        draw(r, 0)
    }

    private fun renderDetail() {
        val d = detailBox ?: return; d.removeAllViews()
        val n = sel
        val col = LinearLayout(c.context).apply { orientation = LinearLayout.VERTICAL }
        val subTab = if (wide && sub > 3) 0 else sub // "Tree" (4) only exists in the narrow layout; the first pick in a wide one used to leave an empty pane
        col.addView(c.chips(listOf("Attributes", "Styles", "Computed", "Box model") + if (!wide) listOf("Tree") else emptyList(), subTab) { sub = it; if (sub == 4) { renderHostLayout() } else renderDetail() })
        val body = c.vlist(); col.addView(c.scroll(body), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)); d.addView(col)
        if (n == null) { body.addView(kit.empty("pick", "Nothing selected", "Pick an element on the page or tap a node in the tree.")); return }
        body.addView(c.mono(if (n.nt == 1) "<${n.tag}>" else "text node", kit.accent, 13f))
        when (subTab) {
            0 -> {
                if (n.nt != 1) { val e = c.input("Text", n.text, 6); body.addView(e, c.full()); body.addView(kit.smallButton("Apply", primary = true) { c.call("setText(${n.id},${JSONObject.quote(e.text.toString())})") { select(n.id); refreshParent(n) } }) }
                else {
                    val a = n.attrs
                    a?.keys()?.asSequence()?.forEach { k -> body.addView(LinearLayout(c.context).apply { gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(kit.dp(12), c.rowPad, kit.dp(8), c.rowPad)
                        addView(c.mono(k, c.SYN_ATTR, 12f).apply { setPaddingRelative(0, 0, kit.dp(8), 0) }); addView(c.mono(a.getString(k), c.SYN_VAL, 12f).apply { setPadding(0, 0, 0, 0) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        addView(kit.smallButton("Edit") { editAttr(n, k, a.getString(k)) }); addView(c.gap(4)); addView(kit.smallButton("✕", danger = true) { c.call("delAttr(${n.id},${JSONObject.quote(k)})") { select(n.id) } }.apply { contentDescription = "Delete" }) }) }
                    body.addView(kit.smallButton("+ Add attribute") { editAttr(n, "", "") }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = kit.dp(12); topMargin = kit.dp(8) })
                    body.addView(kit.text("\$0 is bound to this element. Use it in the Console.", 11.5f, kit.mute).apply { setPadding(kit.dp(12), kit.dp(10), kit.dp(12), 0) })
                    body.addView(kit.smallButton("Open Console") { toConsole() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = kit.dp(12); topMargin = kit.dp(6) })
                }
            }
            1 -> c.json("styles(${n.id})") { j -> val o = j as? JSONObject ?: return@json
                body.addView(c.h("element.style (inline, editable)")); val e = c.input("color: red; margin: 4px", o.optString("inline"), 4); body.addView(e, c.full())
                body.addView(kit.smallButton("Apply", primary = true) { c.call("setStyle(${n.id},${JSONObject.quote(e.text.toString())})") { c.call("hl(${n.id})") } }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, kit.dp(6), 0, 0) })
                val rules = o.optJSONArray("rules"); body.addView(c.h("Matched CSS rules"))
                if (rules == null || rules.length() == 0) body.addView(kit.text("No readable rules (cross-origin style sheets cannot be inspected).", 12f, kit.faint).apply { setPaddingRelative(kit.dp(12), 0, 0, 0) })
                else for (i in 0 until rules.length()) rules.getJSONObject(i).let { r -> body.addView(c.mono(r.getString("s") + " { " + r.getString("c") + " }   ‹${r.optString("f")}›", kit.ink, 11.5f).apply { setTextIsSelectable(true) }); body.addView(c.divider()) } }
            2 -> { val f = kit.searchField("Search computed styles") { computedFilter = it.trim(); renderDetail() }; if (computedFilter.isNotEmpty()) (f.getChildAt(1) as EditText).apply { setText(computedFilter); setSelection(text.length) }; body.addView(f, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(48)).apply { setMargins(kit.dp(8), kit.dp(6), kit.dp(8), kit.dp(6)) })
                c.json("computed(${n.id})") { j -> val o = j as? JSONObject ?: return@json; o.keys().asSequence().filter { computedFilter.isEmpty() || it.contains(computedFilter, true) || o.getString(it).contains(computedFilter, true) }.sorted().take(250).forEach { k -> body.addView(c.kv(k, o.getString(k))) } } }
            3 -> loadBox(n.id, body, 0)
        }
    }

    private fun refreshParent(n: N) { kids.keys.toList().forEach { k -> if (kids[k]?.any { it.id == n.id } == true) loadKids(k) } }

    private fun editAttr(n: N, name: String, value: String) {
        val (nf, nameF) = kit.field("Name", name, "class"); val (vf, valF) = kit.field("Value", value, "")
        kit.sheet(if (name.isEmpty()) "Add attribute" else "Edit attribute", LinearLayout(c.context).apply { orientation = LinearLayout.VERTICAL; addView(nf); addView(vf) }, "Apply") {
            val k = nameF.text.toString().trim(); if (k.isEmpty()) false else { c.call("setAttr(${n.id},${JSONObject.quote(k)},${JSONObject.quote(valF.text.toString())})") { select(n.id); refreshParent(n) }; true }
        }.show()
    }

    /** The agent can answer before the node is registered right after a pick, so an empty answer is retried a few times. */
    private fun loadBox(id: Int, body: LinearLayout, attempt: Int) {
        c.json("box($id)") { j ->
            val o = j as? JSONObject
            if (o == null || !o.has("m")) { if (attempt < 6 && body.isAttachedToWindow) c.ui.postDelayed({ if (body.isAttachedToWindow) loadBox(id, body, attempt + 1) }, 250); return@json }
            body.addView(boxDiagram(o))
        }
    }

    private fun boxDiagram(o: JSONObject): View {
        fun arr(k: String) = o.getJSONArray(k).let { a -> (0 until 4).map { a.getDouble(it) } }
        val m = arr("m"); val b = arr("b"); val p = arr("p")
        fun fmt(v: Double) = if (v == Math.floor(v)) v.toInt().toString() else "%.1f".format(java.util.Locale.US, v)
        fun layer(name: String, color: Int, v: List<Double>, inner: View): View = LinearLayout(c.context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; background = kit.shape(color, kit.dp(4), kit.line); setPadding(kit.dp(10), kit.dp(4), kit.dp(10), kit.dp(6))
            addView(kit.text(name, 10f, Color.parseColor("#B3000000")).apply { gravity = Gravity.START }, c.full())
            addView(kit.tnum(kit.text(fmt(v[0]), 11f, Color.BLACK)))
            addView(LinearLayout(c.context).apply { gravity = Gravity.CENTER_VERTICAL; addView(kit.tnum(kit.text(fmt(v[3]), 11f, Color.BLACK)).apply { setPaddingRelative(0, 0, kit.dp(6), 0) }); addView(inner, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)); addView(kit.tnum(kit.text(fmt(v[1]), 11f, Color.BLACK)).apply { setPaddingRelative(kit.dp(6), 0, 0, 0) }) }, c.full())
            addView(kit.tnum(kit.text(fmt(v[2]), 11f, Color.BLACK)))
        }
        val content = kit.tnum(kit.text("${fmt(o.getDouble("w"))} × ${fmt(o.getDouble("h"))}", 12f, Color.BLACK, true)).apply { gravity = Gravity.CENTER; setPadding(0, kit.dp(10), 0, kit.dp(10)); background = kit.shape(Color.parseColor("#FF9FC5E8"), kit.dp(3)) }
        val pad = layer("padding", Color.parseColor("#FFB6D7A8"), p, content)
        val bor = layer("border", Color.parseColor("#FFFFE599"), b, pad)
        val mar = layer("margin", Color.parseColor("#FFF9CB9C"), m, bor)
        return FrameLayout(c.context).apply { setPadding(kit.dp(16), kit.dp(14), kit.dp(16), kit.dp(14)); addView(mar) }
    }

    private fun renderHostLayout() {
        val h = host ?: return; h.removeAllViews()
        val tree = LinearLayout(c.context).apply { orientation = LinearLayout.VERTICAL }
        val tb = c.vlist(); treeBox = tb
        tree.addView(c.bar(kit.smallButton("Select element", primary = true) { startPick() }, c.gap(8), kit.smallButton("Reload tree") { rootN = null; kids.clear(); loadRoot() }), c.full())
        val sv = c.scroll(tb); tree.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val d = FrameLayout(c.context); detailBox = d
        if (wide) h.addView(LinearLayout(c.context).apply { addView(tree, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)); addView(View(c.context).apply { setBackgroundColor(kit.line) }, LinearLayout.LayoutParams(1, ViewGroup.LayoutParams.MATCH_PARENT)); addView(d, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)) })
        else if (sub == 4) h.addView(tree) else h.addView(d)
        renderTree(); renderDetail()
        if (!wide && sub != 4) {
            // narrow: a small bar above the details to jump back to the tree is the last chip ("Tree")
        }
        if (rootN == null) loadRoot()
    }

    override fun build(): View {
        val h = object : FrameLayout(c.context) {
            override fun onSizeChanged(w: Int, hh: Int, ow: Int, oh: Int) { super.onSizeChanged(w, hh, ow, oh); val nw = w > kit.dp(640); if (nw != wide && w > 0) { wide = nw; post { renderHostLayout() } } }
        }
        host = h; wide = false
        if (sel == null) sub = 4 // start on the tree when narrow
        renderHostLayout()
        return h
    }
}
