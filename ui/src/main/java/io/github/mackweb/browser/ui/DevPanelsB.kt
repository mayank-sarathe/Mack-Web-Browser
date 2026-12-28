package io.github.mackweb.browser.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.mackweb.browser.engine.DevLogic
import org.json.JSONArray
import org.json.JSONObject

// =====================================================================================================================
// Sources
// =====================================================================================================================
class SourcesPanel(private val c: DevCtx, private val host: DevHost) : DevCtx.Panel() {
    private var files: List<Pair<String, String>> = emptyList()
    private var selected: String? = null
    private var pretty = false
    private var find = ""
    private var box: android.widget.FrameLayout? = null
    private val kit get() = c.kit
    private var text = ""
    private var tries = 0

    override fun onNavigation() { files = emptyList(); selected = null }

    private fun load(then: () -> Unit) = c.json("files()") { a -> (a as? JSONArray)?.let { arr -> files = (0 until arr.length()).map { arr.getJSONObject(it).let { o -> o.getString("u") to o.getString("t") } } }; then() }

    private fun fetch(u: String) {
        text = "Loading…"; show()
        c.json(if (pretty) "prettyOf(${JSONObject.quote(u)})" else "getSrc(${JSONObject.quote(u)})") { j ->
            val o = j as? JSONObject
            if (o == null && pretty) { c.json("getSrc(${JSONObject.quote(u)})") { fetchLater(u) } ; return@json }
            when (o?.optString("s")) { "ok" -> { text = o.getString("t"); show() }; "error" -> { text = o.getString("t"); show() }; else -> fetchLater(u) }
        }
    }
    private fun fetchLater(u: String) { if (tries++ < 25) c.ui.postDelayed({ if (selected == u) fetch(u) }, 400) else { text = "Timed out"; show() } }

    private fun highlight(src: String): CharSequence {
        val lines = src.split('\n'); val capped = lines.size > 2500
        val shown = if (capped) lines.take(2500) else lines
        val w = shown.size.toString().length
        val sb = SpannableStringBuilder()
        shown.forEachIndexed { i, l -> val s = sb.length; sb.append((i + 1).toString().padStart(w)).append("  "); sb.setSpan(ForegroundColorSpan(kit.faint), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); sb.append(l.take(600)).append('\n') }
        if (capped) sb.append("… ${lines.size - 2500} more lines not shown")
        val str = sb.toString()
        fun paint(re: Regex, color: Int) = re.findAll(str).forEach { m -> sb.setSpan(ForegroundColorSpan(color), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        if (str.length < 250_000) {
            paint(Regex("\\b(function|return|var|let|const|if|else|for|while|new|this|class|import|export|from|async|await|try|catch|throw|typeof|switch|case|break|default|null|undefined|true|false)\\b"), c.SYN_KEY)
            paint(Regex("\"(?:[^\"\\\\\\n]|\\\\.)*\"|'(?:[^'\\\\\\n]|\\\\.)*'"), c.SYN_STR)
            paint(Regex("//[^\\n]*|/\\*[\\s\\S]*?\\*/"), kit.mute)
        }
        if (find.isNotEmpty()) Regex(Regex.escape(find), RegexOption.IGNORE_CASE).findAll(str).take(300).forEach { m -> sb.setSpan(BackgroundColorSpan(Color.parseColor("#66FFD54F")), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        return sb
    }

    private fun show() {
        val b = box ?: return; b.removeAllViews()
        val col = LinearLayout(c.context).apply { orientation = LinearLayout.VERTICAL }
        val banner = LinearLayout(c.context).apply { gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(kit.dp(12), kit.dp(6), kit.dp(10), kit.dp(6)); setBackgroundColor(Color.parseColor("#1AF2B01E")) }
        banner.addView(kit.text("Step debugging (breakpoints) requires USB/ADB Remote DevTools.", 11.5f, kit.ink), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        banner.addView(c.toggle({ if (host.remoteDebugging) "Remote: ON" else "Remote: OFF" }) { host.remoteDebugging = !host.remoteDebugging })
        col.addView(banner, c.full())
        val sel = selected
        if (sel == null) {
            val l = c.vlist()
            if (files.isEmpty()) l.addView(kit.empty("code", "No files found yet", "Scripts, styles and the page itself appear here once the page has loaded."))
            files.forEach { (u, t) -> l.addView(kit.row(kit.badge(t.uppercase(), if (t == "js") c.WARN else if (t == "css") c.SYN_VAL else kit.mute), u.substringAfterLast('/').ifEmpty { u }.take(70), u.substringAfter("://").substringBefore('/'), null) { selected = u; tries = 0; pretty = false; find = ""; fetch(u) }.apply { minimumHeight = kit.dp(44) }) ; l.addView(c.divider()) }
            col.addView(c.scroll(l), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            val ff = kit.searchField("Find in file") { find = it; val t2 = text; (b.tag as? TextView)?.text = highlight(t2) }
            col.addView(c.bar(kit.smallButton("‹ Files") { selected = null; show() }, c.gap(6), kit.smallButton("{ } Pretty") { pretty = !pretty; tries = 0; fetch(sel) }, c.gap(6), ff.also { it.layoutParams = LinearLayout.LayoutParams(0, kit.dp(48), 1f) }, c.gap(6),
                kit.smallButton("Copy") { c.copy("source", text) }), c.full())
            col.addView(kit.text(sel, 11f, kit.mute, false, 1).apply { setPadding(kit.dp(12), 0, kit.dp(12), kit.dp(4)) })
            val tv = c.mono(highlight(text), kit.ink, 11f).apply { setPadding(kit.dp(8), 0, kit.dp(8), kit.dp(8)); setTextIsSelectable(true); setHorizontallyScrolling(true) }
            b.tag = tv
            val hs = c.hscroll(tv)
            col.addView(c.scroll(hs).apply { isFillViewport = true }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        b.addView(col)
    }

    override fun build(): View { val b = android.widget.FrameLayout(c.context); box = b; show(); load { show() }; return b }
}

// =====================================================================================================================
// Performance
// =====================================================================================================================
class PerfPanel(private val c: DevCtx) : DevCtx.Panel() {
    private var body: LinearLayout? = null
    private var recording = false
    private var start: JSONObject? = null
    private var t0 = 0L
    private var summary: String? = null
    private val kit get() = c.kit

    private class Spark(val c: DevCtx, val data: List<Int>) : View(c.context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = c.kit.dp(2).toFloat(); color = c.kit.accent; strokeJoin = Paint.Join.ROUND }
        private val g = Paint().apply { color = c.kit.line }
        private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c.kit.mute; textSize = c.kit.dp(10).toFloat() }
        override fun onDraw(cv: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            cv.drawLine(0f, h * .5f, w, h * .5f, g); cv.drawText("60", 4f, tp.textSize + 2, tp); cv.drawText("30", 4f, h * .5f - 3, tp)
            if (data.size < 2) return
            val path = Path(); data.forEachIndexed { i, v -> val x = w * i / (data.size - 1); val y = h - h * v.coerceIn(0, 60) / 60f; if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
            cv.drawPath(path, p)
        }
    }

    private fun card(label: String, value: String, tone: Int = kit.ink) = LinearLayout(c.context).apply {
        orientation = LinearLayout.VERTICAL; setPadding(kit.dp(12), kit.dp(8), kit.dp(12), kit.dp(8)); background = kit.shape(kit.surfaceCard, kit.radius, kit.line)
        addView(kit.text(label, 11f, kit.mute)); addView(kit.tnum(kit.text(value, 18f, tone, true)))
    }

    private fun render(j: JSONObject) {
        val b = body ?: return; b.removeAllViews()
        fun ms(k: String) = j.optInt(k).let { if (it > 0) "$it ms" else "–" }
        fun tone(v: Int, good: Int, ok: Int) = if (v <= 0) kit.mute else if (v <= good) c.OK else if (v <= ok) c.WARN else c.ERR
        val grid = LinearLayout(c.context).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(10), kit.dp(8), kit.dp(10), 0) }
        fun rowOf(vararg v: View) { val r = LinearLayout(c.context); v.forEachIndexed { i, x -> r.addView(x, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = kit.dp(8) }) }; grid.addView(r, c.full().apply { bottomMargin = kit.dp(8) }) }
        rowOf(card("TTFB", ms("ttfb"), tone(j.optInt("ttfb"), 800, 1800)), card("DOMContentLoaded", ms("dcl")), card("Load", ms("load")))
        rowOf(card("First Contentful Paint", ms("fcp"), tone(j.optInt("fcp"), 1800, 3000)), card("Largest Contentful Paint", ms("lcp"), tone(j.optInt("lcp"), 2500, 4000)),
            card("Layout shift (CLS)", "%.3f".format(java.util.Locale.US, j.optDouble("cls")), if (j.optDouble("cls") <= .1) c.OK else if (j.optDouble("cls") <= .25) c.WARN else c.ERR))
        val lt = j.optJSONArray("lt"); rowOf(card("Long tasks", "${lt?.optInt(0) ?: 0}  ·  ${lt?.optInt(1) ?: 0} ms"), card("DOM nodes", j.optInt("dom").toString()), card("Navigation", j.optString("type").ifEmpty { "–" }))
        b.addView(grid)
        b.addView(c.h("Frames per second (live)"))
        val fps = j.optJSONArray("fps")?.let { a -> (0 until a.length()).map { a.getInt(it) } }.orEmpty()
        b.addView(Spark(c, fps), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(90)).apply { setMargins(kit.dp(12), 0, kit.dp(12), 0) })
        b.addView(kit.tnum(kit.text(if (fps.isEmpty()) "Sampling…" else "now ${fps.last()} fps · avg ${fps.average().toInt()} · min ${fps.min()}", 12f, kit.mute)).apply { setPadding(kit.dp(12), kit.dp(4), kit.dp(12), kit.dp(4)) })
        b.addView(c.bar(c.toggle({ if (recording) "■ Stop" else "● Record" }) {
            if (!recording) { recording = true; summary = null; start = j; t0 = System.currentTimeMillis() } else { recording = false; summary = summarize(j); }
            render(j)
        }, c.gap(8), kit.text(if (recording) "Recording… interact with the page, then press Stop." else "Record a session to summarise frames, long tasks and layout shift.", 12f, kit.mute)))
        summary?.let { b.addView(c.mono(it, kit.ink, 12f).apply { background = kit.shape(kit.surfaceCanvas, kit.radius); setPadding(kit.dp(12), kit.dp(10), kit.dp(12), kit.dp(10)) }, c.full().apply { setMargins(kit.dp(12), kit.dp(4), kit.dp(12), kit.dp(12)) }) }
    }

    private fun summarize(end: JSONObject): String {
        val s = start ?: return ""
        val f = end.optJSONArray("fps")?.let { a -> (0 until a.length()).map { a.getInt(it) } }.orEmpty().takeLast(((System.currentTimeMillis() - t0) / 1000).toInt().coerceAtLeast(1))
        val lt0 = s.optJSONArray("lt"); val lt1 = end.optJSONArray("lt")
        return "Session ${(System.currentTimeMillis() - t0) / 1000.0}s\nFrames: avg ${if (f.isEmpty()) "–" else f.average().toInt().toString()} fps, min ${f.minOrNull() ?: "–"}\nLong tasks: +${(lt1?.optInt(0) ?: 0) - (lt0?.optInt(0) ?: 0)} (${(lt1?.optInt(1) ?: 0) - (lt0?.optInt(1) ?: 0)} ms)\nLayout shift: +%.3f".format(java.util.Locale.US, end.optDouble("cls") - s.optDouble("cls")) + "\nDOM nodes: ${s.optInt("dom")} → ${end.optInt("dom")}"
    }

    override fun tick() { c.json("perf()") { (it as? JSONObject)?.let { j -> render(j) } } }
    override fun onHide() { c.call("fpsStop()") }
    override fun build(): View { val l = c.vlist(); body = l; c.call("fpsStart()"); tick(); return c.scroll(l) }
}

// =====================================================================================================================
// Memory
// =====================================================================================================================
class MemoryPanel(private val c: DevCtx, private val host: DevHost) : DevCtx.Panel() {
    private var body: LinearLayout? = null
    private val kit get() = c.kit
    private fun mb(b: Long) = if (b <= 0) "n/a" else "%.1f MB".format(java.util.Locale.US, b / 1_048_576.0)

    private fun bar(label: String, used: Long, total: Long) = LinearLayout(c.context).apply {
        orientation = LinearLayout.VERTICAL; setPadding(kit.dp(12), kit.dp(6), kit.dp(12), kit.dp(6))
        addView(LinearLayout(c.context).apply { addView(kit.text(label, 12f, kit.mute), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)); addView(kit.tnum(kit.text("${mb(used)} / ${mb(total)}", 12f, kit.ink))) })
        addView(object : View(c.context) { val p = Paint(); override fun onDraw(cv: Canvas) { p.color = kit.surfacePill; cv.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 6f, 6f, p); p.color = kit.accent; if (total > 0) cv.drawRoundRect(0f, 0f, width * (used.toFloat() / total).coerceIn(0f, 1f), height.toFloat(), 6f, 6f, p) } }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(8)).apply { topMargin = kit.dp(4) })
    }

    private fun render(j: JSONObject?) {
        val b = body ?: return; b.removeAllViews()
        val (tabs, awake, thumbs) = host.tabCounts()
        b.addView(c.h("JavaScript heap (this page)"))
        if (j != null && j.optLong("heapUsed") > 0) { b.addView(bar("Used of allocated", j.optLong("heapUsed"), j.optLong("heapTotal"))); b.addView(c.kv("Limit", mb(j.optLong("heapLimit")))) } else b.addView(kit.text("This WebView does not expose performance.memory for this page.", 12f, kit.faint).apply { setPaddingRelative(kit.dp(12), 0, 0, 0) })
        b.addView(c.h("Document"))
        j?.let { b.addView(c.kv("DOM nodes", j.optInt("dom").toString())); b.addView(c.kv("Iframes", j.optInt("iframes").toString())); b.addView(c.kv("Scripts", j.optInt("scripts").toString())) }
        b.addView(c.h("Browser"))
        b.addView(c.kv("Tabs", "$tabs open · $awake awake · ${tabs - awake} sleeping")); b.addView(c.kv("WebViews alive", awake.toString())); b.addView(c.kv("Thumbnail cache", mb(thumbs)))
        val rt = Runtime.getRuntime(); b.addView(c.kv("App heap (Java)", mb(rt.totalMemory() - rt.freeMemory()) + " of " + mb(rt.maxMemory())))
        b.addView(c.bar(kit.smallButton("Sleep inactive tabs", primary = true) { val n = host.sleepInactive(); android.widget.Toast.makeText(c.context, "$n tab(s) put to sleep", android.widget.Toast.LENGTH_SHORT).show(); tick() }, c.gap(8), kit.smallButton("Trim cache") { host.trimCache(); tick() }))
        b.addView(kit.text("WebView does not report memory per tab. Sleeping a tab frees its renderer.", 11f, kit.faint).apply { setPadding(kit.dp(12), 0, kit.dp(12), kit.dp(10)) })
    }
    override fun tick() { c.json("perf()") { render(it as? JSONObject) } }
    override fun build(): View { val l = c.vlist(); body = l; render(null); tick(); return c.scroll(l) }
}

// =====================================================================================================================
// Application
// =====================================================================================================================
class AppPanel(private val c: DevCtx) : DevCtx.Panel() {
    private var sub = 0
    private var box: android.widget.FrameLayout? = null
    private val kit get() = c.kit
    private val names = listOf("Local storage", "Session storage", "Cookies", "IndexedDB", "Cache storage", "Service workers", "Manifest")

    private fun kvRows(l: LinearLayout, a: JSONArray, kind: String) {
        if (a.length() == 0) l.addView(kit.empty("lock", "Nothing stored", "This page has no entries here."))
        for (i in 0 until a.length()) { val p = a.getJSONArray(i); val k = p.getString(0); val v = p.getString(1)
            l.addView(LinearLayout(c.context).apply { gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(kit.dp(10), c.rowPad, kit.dp(8), c.rowPad)
                addView(c.mono(k, c.SYN_ATTR, 12f).apply { width = kit.dp(140) }); addView(c.mono(v, kit.ink, 12f).apply { maxLines = 3; setPadding(0, 0, 0, 0) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(kit.smallButton("Edit") { edit(kind, k, v) }); addView(c.gap(4)); addView(kit.smallButton("✕", danger = true) { c.call(if (kind == "cookie") "cdel(${JSONObject.quote(k)})" else "sdel('$kind',${JSONObject.quote(k)})") { show() } }.apply { contentDescription = "Delete" }) }); l.addView(c.divider()) }
        l.addView(kit.smallButton("+ Add entry") { edit(kind, "", "") }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = kit.dp(12); topMargin = kit.dp(10); bottomMargin = kit.dp(10) })
    }

    private fun edit(kind: String, k: String, v: String) {
        val (kf, kk) = kit.field("Key", k, "key"); val (vf, vv) = kit.field("Value", v, "value")
        kit.sheet(if (k.isEmpty()) "Add entry" else "Edit entry", LinearLayout(c.context).apply { orientation = LinearLayout.VERTICAL; addView(kf); addView(vf) }, "Save") {
            val key = kk.text.toString().trim(); if (key.isEmpty()) false else { c.call(if (kind == "cookie") "cset(${JSONObject.quote(key)},${JSONObject.quote(vv.text.toString())})" else "sset('$kind',${JSONObject.quote(key)},${JSONObject.quote(vv.text.toString())})") { show() }; true }
        }.show()
    }

    private fun show() {
        val b = box ?: return; b.removeAllViews()
        val col = LinearLayout(c.context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(c.bar(kit.smallButton("Clear site data", danger = true) {
            kit.sheet("Clear site data?", kit.text("Deletes local and session storage, cookies, caches, IndexedDB and service workers for this site.", 13f, kit.mute), "Clear") { c.call("clearAll()") { c.ui.postDelayed({ show() }, 600) }; true }.show()
        }, c.gap(8), kit.text("HttpOnly cookies are hidden from page scripts and are not listed.", 11f, kit.faint)), c.full())
        col.addView(c.chips(names, sub) { sub = it; show() })
        val l = c.vlist(); col.addView(c.scroll(l), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)); b.addView(col)
        when (sub) {
            0, 1 -> c.json("store_('${if (sub == 0) "local" else "session"}')") { (it as? JSONArray)?.let { a -> kvRows(l, a, if (sub == 0) "local" else "session") } }
            2 -> c.json("cookies()") { (it as? JSONArray)?.let { a -> kvRows(l, a, "cookie") } }
            else -> { c.call("scan()"); c.ui.postDelayed({ c.json("scan_()") { o -> val s = o as? JSONObject ?: JSONObject(); l.removeAllViews()
                when (sub) {
                    3 -> { val a = s.optJSONArray("idb"); if (a == null || a.length() == 0) l.addView(kit.empty("lock", "No IndexedDB databases", "")) else for (i in 0 until a.length()) a.getJSONObject(i).let { d -> l.addView(c.kv(d.getString("n"), "v${d.optInt("v")} · stores: " + (d.optJSONArray("s")?.let { x -> (0 until x.length()).joinToString { j -> x.getString(j) } } ?: "–"))) } }
                    4 -> { val a = s.optJSONArray("caches"); if (a == null || a.length() == 0) l.addView(kit.empty("lock", "No caches", "")) else for (i in 0 until a.length()) a.getJSONObject(i).let { d -> l.addView(c.kv(d.getString("n"), "${d.optInt("c")} entries")) } }
                    5 -> { val a = s.optJSONArray("sw"); if (a == null || a.length() == 0) l.addView(kit.empty("lock", "No service workers", "")) else for (i in 0 until a.length()) a.getJSONObject(i).let { d -> l.addView(LinearLayout(c.context).apply { gravity = Gravity.CENTER_VERTICAL; addView(c.kv(d.getString("scope"), d.optString("state")), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)); val idx = i; addView(kit.smallButton("Unregister", danger = true) { c.call("swUnreg($idx)") { show() } }); addView(c.gap(8)) }) } }
                    else -> { val m = s.optJSONObject("manifest"); if (m == null) l.addView(kit.empty("lock", "No web app manifest", "This page does not link a manifest.json.")) else { l.addView(c.kv("URL", m.optString("u"))); l.addView(c.mono(m.optString("t")).apply { setTextIsSelectable(true) }) } }
                } } }, 900) }
        }
    }
    override fun onNavigation() { c.ui.postDelayed({ if (box?.isAttachedToWindow == true) show() }, 800) }
    override fun build(): View { val b = android.widget.FrameLayout(c.context); box = b; show(); return b }
}

// =====================================================================================================================
// Security
// =====================================================================================================================
class SecurityPanel(private val c: DevCtx, private val host: DevHost) : DevCtx.Panel() {
    private var body: LinearLayout? = null
    private val kit get() = c.kit
    private fun date(ms: Long) = if (ms <= 0) "–" else java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.US).format(java.util.Date(ms))

    private fun render(j: JSONObject?) {
        val b = body ?: return; b.removeAllViews()
        val t = c.tab; val url = t?.url.orEmpty(); val h = runCatching { java.net.URI(url).host }.getOrNull().orEmpty()
        val https = url.startsWith("https://")
        b.addView(c.h("Connection"))
        b.addView(c.kv("Protocol", if (https) "HTTPS" else if (url.startsWith("http://")) "HTTP (not secure)" else "–", if (https) c.OK else c.WARN))
        t?.certificate()?.let { ci ->
            b.addView(c.h("Certificate")); b.addView(c.kv("Issued to", ci.issuedTo)); b.addView(c.kv("Issued by", ci.issuedBy)); b.addView(c.kv("Valid from", date(ci.validFrom))); b.addView(c.kv("Valid until", date(ci.validUntil), if (ci.validUntil in 1 until System.currentTimeMillis()) c.ERR else kit.ink))
        } ?: b.addView(kit.text(if (https) "Certificate details are not available for this page." else "No certificate: the page is not served over HTTPS.", 12f, kit.faint).apply { setPadding(kit.dp(12), kit.dp(6), kit.dp(12), 0) })
        b.addView(c.h("Content"))
        val mixed = j?.optJSONArray("mixed")?.length() ?: 0
        b.addView(c.kv("Mixed content", if (!https) "n/a (page is not HTTPS)" else if (mixed == 0) "None found" else "$mixed insecure sub-resources", if (mixed == 0) c.OK else c.ERR))
        j?.optJSONArray("mixed")?.let { a -> for (i in 0 until minOf(a.length(), 5)) b.addView(c.mono(a.getString(i), c.ERR, 11f)) }
        val csp = j?.optString("csp").orEmpty()
        b.addView(c.kv("Content-Security-Policy", if (csp == "loading") "Checking…" else if (csp.isEmpty()) "None (not set)" else csp.take(400), if (csp.isEmpty()) c.WARN else kit.ink))
        j?.optJSONObject("hdrs")?.let { o -> o.keys().asSequence().sorted().forEach { k -> b.addView(c.kv(k, o.getString(k).take(160))) } }
        b.addView(c.h("This site on your device"))
        b.addView(c.kv("Shields", host.shieldsLabel(h))); b.addView(c.kv("Permissions", host.permissionsLabel(h)))
    }
    override fun tick() { c.json("sec()") { render(it as? JSONObject) } }
    override fun build(): View { val l = c.vlist(); body = l; render(null); tick(); c.ui.postDelayed({ tick() }, 1200); return c.scroll(l) }
}

// =====================================================================================================================
// Lighthouse
// =====================================================================================================================
class LighthousePanel(private val c: DevCtx) : DevCtx.Panel() {
    private var audits: List<DevLogic.Audit> = emptyList()
    private var scores: Map<DevLogic.Cat, Int?> = emptyMap()
    private var open = HashSet<String>()
    private var running = false
    private var box: LinearLayout? = null
    private val kit get() = c.kit

    private inner class Ring(val label: String, val score: Int?) : View(c.context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = kit.dp(6).toFloat(); strokeCap = Paint.Cap.ROUND }
        private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD; fontFeatureSettings = "tnum" }
        override fun onDraw(cv: Canvas) {
            val s = score; val col = if (s == null) kit.faint else if (s >= 90) c.OK else if (s >= 50) c.WARN else c.ERR
            val d = minOf(width.toFloat(), height - kit.dp(18).toFloat()); val ox = (width - d) / 2f; val pad = kit.dp(7).toFloat()
            val r = RectF(ox + pad, pad, ox + d - pad, d - pad)
            p.color = col and 0x00FFFFFF or 0x30000000; cv.drawArc(r, 0f, 360f, false, p)
            p.color = col; if (s != null) cv.drawArc(r, -90f, 360f * s / 100f, false, p)
            t.color = col; t.typeface = android.graphics.Typeface.DEFAULT_BOLD; t.textSize = d * .3f; cv.drawText(s?.toString() ?: "–", width / 2f, d / 2f + t.textSize / 3, t)
            t.color = kit.mute; t.typeface = android.graphics.Typeface.DEFAULT; t.textSize = kit.dp(11).toFloat(); cv.drawText(label, width / 2f, height - kit.dp(3).toFloat(), t)
        }
    }

    private fun render() {
        val b = box ?: return; b.removeAllViews()
        b.addView(c.bar(kit.smallButton(if (running) "Running…" else "Run audit", primary = true) { run() }, c.gap(10), kit.text("Runs real checks on this page: timing, accessibility, best practices and SEO.", 11.5f, kit.mute).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }), c.full())
        if (audits.isEmpty()) { b.addView(kit.empty("shield", "No audit yet", "Let the page finish loading, then press Run audit.")); return }
        val rings = LinearLayout(c.context).apply { setPadding(kit.dp(8), kit.dp(4), kit.dp(8), kit.dp(8)) }
        DevLogic.Cat.entries.forEach { rings.addView(Ring(it.label, scores[it]), LinearLayout.LayoutParams(0, kit.dp(100), 1f)) }
        b.addView(rings, c.full())
        DevLogic.Cat.entries.forEach { cat ->
            val a = audits.filter { it.cat == cat }; if (a.isEmpty()) return@forEach
            b.addView(c.h("${cat.label} · ${scores[cat] ?: "–"}"))
            a.sortedBy { it.status.ordinal.let { s -> -s } }.forEach { au ->
                val col = when (au.status) { DevLogic.Status.PASS -> c.OK; DevLogic.Status.WARN -> c.WARN; else -> c.ERR }
                val key = cat.name + au.id
                b.addView(kit.row(kit.text(when (au.status) { DevLogic.Status.PASS -> "●"; DevLogic.Status.WARN -> "▲"; else -> "■" }, 14f, col, true), au.title, if (key in open) au.detail else null, kit.text(au.status.name.lowercase(), 11f, col, true)) { if (key in open) open.remove(key) else open.add(key); render() }.apply { minimumHeight = kit.dp(44) })
                b.addView(c.divider())
            }
        }
    }

    private fun run() {
        if (running) return; running = true; render()
        c.json("lh()") { j ->
            running = false
            (j as? JSONObject)?.let { o -> val f = HashMap<String, Double>(); o.keys().forEach { k -> val v = o.get(k); f[k] = when (v) { is Boolean -> if (v) 1.0 else 0.0; is Number -> v.toDouble(); else -> return@forEach } }
                audits = DevLogic.audits(f); scores = DevLogic.score(audits) }
            render()
        }
    }
    override fun onNavigation() { audits = emptyList(); scores = emptyMap() }
    override fun build(): View { val l = c.vlist(); box = l; render(); return c.scroll(l) }
}

// =====================================================================================================================
// Recorder
// =====================================================================================================================
class RecorderPanel(private val c: DevCtx) : DevCtx.Panel() {
    private class Step(val k: String, val s: String, val v: String, val t: String) { var state = "" }
    private var acc = ArrayList<Step>()          // steps from earlier documents, and navigations
    private var live: List<Step> = emptyList()   // steps of the current document, pulled from the page agent
    private val all get() = acc + live
    var recording = false
        private set
    private var box: LinearLayout? = null
    private var replaying = false
    private val kit get() = c.kit

    /** A navigation while recording: keep what the old document recorded, note the navigation, start recording in the new document. */
    fun addNav(url: String) {
        if (!recording) return
        acc.addAll(live); live = emptyList(); acc.add(Step("nav", url, "", ""))
        c.ui.postDelayed({ c.call("recStart()") }, 300)
    }

    private fun pull(then: () -> Unit = {}) = c.json("recGet()") { o ->
        (o as? JSONObject)?.let { j -> val a = j.getJSONArray("steps"); live = (0 until a.length()).map { a.getJSONObject(it) }.map { Step(it.getString("k"), it.optString("s"), it.optString("v"), it.optString("t")) } }
        then()
    }

    private fun json() = JSONArray().also { a -> all.forEach { s -> a.put(JSONObject().put("type", s.k).apply { if (s.k == "nav") put("url", s.s) else { put("selector", s.s); if (s.v.isNotEmpty()) put("value", s.v); if (s.t.isNotEmpty()) put("label", s.t) } }) } }.toString(2)

    private fun render() {
        val b = box ?: return; b.removeAllViews()
        b.addView(c.bar(c.toggle({ if (recording) "■ Stop" else "● Record" }) {
            if (!recording) { recording = true; acc = arrayListOf(Step("nav", c.tab?.url.orEmpty(), "", "")); live = emptyList(); c.call("recStart()") }
            else { recording = false; pull { render() }; c.call("recStop()") }
            render() }, c.gap(6), kit.smallButton("▶ Replay") { replay() }, c.gap(6), kit.smallButton("Export JSON") { c.copy("recording JSON", json()) }, c.gap(6),
            kit.smallButton("Clear", danger = true) { acc = ArrayList(); live = emptyList(); if (recording) c.call("recStart()"); render() }), c.full())
        b.addView(kit.text(if (recording) "Recording clicks, typing, dropdown changes and navigations on this page…" else "Steps use stable selectors: id, data-testid, aria-label, name, then a short path.", 11.5f, kit.mute).apply { setPadding(kit.dp(12), 0, kit.dp(12), kit.dp(6)) })
        val steps = all
        if (steps.isEmpty()) { b.addView(kit.empty("play", "No steps yet", "Press Record, use the page, then Stop. Replay runs the steps again on the live page.")); return }
        steps.forEachIndexed { i, s -> b.addView(LinearLayout(c.context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(12), c.rowPad, kit.dp(12), c.rowPad)
            addView(kit.tnum(kit.text("${i + 1}", 12f, kit.faint)).apply { width = kit.dp(26) }); addView(kit.badge(s.k), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = kit.dp(8) })
            addView(c.mono(s.s + if (s.v.isNotEmpty()) "  =  ${s.v}" else "", kit.ink, 11.5f).apply { setPadding(0, 0, 0, 0); maxLines = 2 }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(kit.text(s.state, 12f, if (s.state == "✓") c.OK else c.ERR, true)) }); b.addView(c.divider()) }
    }

    private fun replay() {
        val steps = all
        if (replaying || steps.isEmpty()) return; replaying = true; steps.forEach { it.state = "" }; render()
        fun go(i: Int) {
            if (i >= steps.size) { replaying = false; render(); return }
            val s = steps[i]
            if (s.k == "nav") { if (i > 0 || s.s != c.tab?.url) c.tab?.loadUrl(s.s); c.ui.postDelayed({ s.state = "✓"; render(); go(i + 1) }, if (i == 0) 300 else 3500); return }
            val step = JSONObject().put("k", s.k).put("s", s.s).put("v", s.v)
            c.call("play($step)") { r -> s.state = if (r == "ok") "✓" else "✗ ${r ?: "missing"}"; render(); c.ui.postDelayed({ go(i + 1) }, 700) }
        }
        go(0)
    }

    override fun tick() { if (recording) pull { render() } }
    override fun build(): View { val l = c.vlist(); box = l; render(); return c.scroll(l) }
}
