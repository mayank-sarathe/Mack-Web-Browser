package io.github.mackweb.browser.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.mackweb.browser.engine.DevLogic
import io.github.mackweb.browser.engine.EngineTab
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** What developer tools need from the browser. */
interface DevHost {
    val currentTab: EngineTab?
    var remoteDebugging: Boolean
    fun close()
    fun tabCounts(): Triple<Int, Int, Long>   // total, awake, thumbnail cache bytes
    fun sleepInactive(): Int
    fun trimCache()
    fun shieldsLabel(host: String): String
    fun permissionsLabel(host: String): String
    fun docked(inset: Int, side: Int)         // page area shrinks by [inset] px at the bottom (0) or right (1)
    fun toggleDeviceMode()
}

/** Shared state and helpers for the developer-tools panels. */
class DevCtx(val context: Context, var kit: Kit, val host: DevHost, private val agent: String) {
    val ui = Handler(Looper.getMainLooper())
    val prefs = context.getSharedPreferences("devtools", Context.MODE_PRIVATE)
    val tab: EngineTab? get() = host.currentTab
    var navGen = 0

    // persisted settings
    var ignore: List<String>
        get() = prefs.getString("ignore", "").orEmpty().split('\n').filter { it.isNotBlank() }
        set(v) { prefs.edit().putString("ignore", v.joinToString("\n")).apply() }
    var throttle: Int
        get() = prefs.getInt("throttle", 0)
        set(v) { prefs.edit().putInt("throttle", v).apply(); tab?.let { applyConfig(it) } }
    var geo: Triple<Double, Double, Double>?
        get() = prefs.getString("geo", null)?.split(',')?.takeIf { it.size == 3 }?.let { Triple(it[0].toDouble(), it[1].toDouble(), it[2].toDouble()) }
        set(v) { prefs.edit().putString("geo", v?.let { "${it.first},${it.second},${it.third}" }).apply(); tab?.let { applyConfig(it) } }
    var verbose: Boolean
        get() = prefs.getBoolean("verbose", false)
        set(v) { prefs.edit().putBoolean("verbose", v).apply() }
    var compact: Boolean
        get() = prefs.getBoolean("compact", false)
        set(v) { prefs.edit().putBoolean("compact", v).apply() }
    var disableCache: Boolean
        get() = prefs.getBoolean("nocache", false)
        set(v) { prefs.edit().putBoolean("nocache", v).apply(); tab?.setDisableCache(v) }
    var devices: List<Triple<String, Int, Int>>
        get() = try { JSONArray(prefs.getString("devices", "[]")).let { a -> (0 until a.length()).map { a.getJSONObject(it).let { o -> Triple(o.getString("n"), o.getInt("w"), o.getInt("h")) } } } } catch (_: Exception) { emptyList() }
        set(v) { prefs.edit().putString("devices", JSONArray().also { a -> v.forEach { a.put(JSONObject().put("n", it.first).put("w", it.second).put("h", it.third)) } }.toString()).apply() }

    val rowPad get() = kit.dp(if (compact) 2 else 5)

    private fun decode(r: String?): String? { if (r == null) return null; return try { JSONTokener(r).nextValue() as? String } catch (_: Exception) { null } }

    /** Runs `window.__mdx.<expr>` in the page, installing the agent first when the page does not have it yet. */
    fun call(expr: String, cb: (String?) -> Unit = {}) {
        val t = tab ?: return cb(null)
        val js = "(function(){try{if(!window.__mdx||window.__mdx.v!==3)return 'NOAGENT';return String(window.__mdx.$expr)}catch(e){return 'ERR:'+e.message}})()"
        t.evaluate(js) { raw ->
            val r = decode(raw)
            if (r == "NOAGENT") { install(t) { t.evaluate(js) { r2 -> ui.post { cb(decode(r2)?.takeIf { it != "NOAGENT" }) } } } } else ui.post { cb(r) }
        }
    }

    fun json(expr: String, cb: (Any?) -> Unit) = call(expr) { r -> cb(try { if (r == null || r.startsWith("ERR:")) null else JSONTokener(r).nextValue() } catch (_: Exception) { null }) }

    fun install(t: EngineTab, done: () -> Unit = {}) { t.evaluate(agent) { applyConfig(t); done() } }

    fun applyConfig(t: EngineTab) {
        val th = DevLogic.THROTTLES[throttle]
        t.evaluate("window.__mdx&&__mdx.thr(${if (throttle == 0) "null" else "{lat:${th.latencyMs},kbps:${th.kbps},off:${th.offline}}"})") {}
        geo?.let { t.evaluate("window.__mdx&&__mdx.geo({lat:${it.first},lng:${it.second},acc:${it.third}})") {} }
        t.setDisableCache(disableCache)
    }

    fun copy(label: String, text: String) { (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(label, text)); android.widget.Toast.makeText(context, "Copied $label", android.widget.Toast.LENGTH_SHORT).show() }

    // ---- view helpers ----
    /** Code colours that stay readable on both the light and the dark panel. */
    val SYN_KEY get() = Color.parseColor(if (kit.dark) "#FFC792EA" else "#FF8B3FC4")
    val SYN_STR get() = Color.parseColor(if (kit.dark) "#FF8FD6A8" else "#FF1A7F4B")
    val SYN_ATTR get() = Color.parseColor(if (kit.dark) "#FFFFB86B" else "#FFB45309")
    val SYN_VAL get() = Color.parseColor(if (kit.dark) "#FF7DB4FF" else "#FF1A5FB4")
    val ERR get() = kit.danger
    val WARN get() = kit.warn
    val OK get() = kit.ok

    fun mono(t: CharSequence, color: Int = kit.ink, sp: Float = 11.5f) = TextView(context).apply {
        text = t; textSize = sp; setTextColor(color); typeface = Typeface.MONOSPACE; layoutDirection = View.LAYOUT_DIRECTION_LTR; setPadding(kit.dp(10), kit.dp(if (compact) 1 else 3), kit.dp(10), kit.dp(if (compact) 1 else 3)); fontFeatureSettings = "tnum"
    }

    fun vlist() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    fun scroll(v: View) = ScrollView(context).apply { addView(v); isVerticalScrollBarEnabled = true }
    fun hscroll(v: View) = HorizontalScrollView(context).apply { addView(v); isHorizontalScrollBarEnabled = false }
    fun bar(vararg v: View) = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(8), kit.dp(6), kit.dp(8), kit.dp(6)); v.forEach { addView(it) } }
    fun gap(w: Int = 8) = View(context).apply { layoutParams = LinearLayout.LayoutParams(kit.dp(w), 1) }
    fun fill() = View(context).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }
    fun divider() = View(context).apply { setBackgroundColor(kit.line); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1) }

    fun chips(labels: List<String>, selected: Int, onPick: (Int) -> Unit): View {
        val row = LinearLayout(context).apply { setPadding(kit.dp(8), 0, kit.dp(8), 0) }
        labels.forEachIndexed { i, l ->
            row.addView(kit.text(l, 12f, if (i == selected) kit.accent else kit.mute, i == selected).apply {
                // 48 dp to touch, drawn 28 dp high.
                gravity = Gravity.CENTER; minHeight = kit.dp(48); minimumHeight = kit.dp(48); minWidth = kit.dp(48); minimumWidth = kit.dp(48)
                insetBackground(kit.ripple(if (i == selected) kit.shape(kit.accentSoft, kit.dp(16)) else kit.shape(kit.surfacePill, kit.dp(16)), kit.dp(16)), kit.dp(10))
                setPadding(kit.dp(12), 0, kit.dp(12), 0)
                setOnClickListener { onPick(i) }; announceAs(selected = { i == selected })
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = kit.dp(6) })
        }
        return hscroll(row)
    }

    fun kv(k: String, v: String, vc: Int = kit.ink): View = LinearLayout(context).apply {
        setPadding(kit.dp(12), rowPad, kit.dp(12), rowPad)
        addView(kit.text(k, 12f, kit.mute).apply { width = kit.dp(120) })
        addView(kit.tnum(kit.text(v, 12.5f, vc)).apply { setTextIsSelectable(true) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

    fun h(title: String) = kit.text(title.uppercase(), 11f, kit.faint, true).apply { letterSpacing = .08f; setPadding(kit.dp(12), kit.dp(12), kit.dp(12), kit.dp(4)) }

    fun input(hint: String, value: String = "", lines: Int = 1) = EditText(context).apply {
        setText(value); this.hint = hint; textSize = 13f; typeface = Typeface.MONOSPACE; setTextColor(kit.ink); setHintTextColor(kit.faint); background = kit.shape(kit.surfacePill, kit.radius)
        setPadding(kit.dp(10), kit.dp(8), kit.dp(10), kit.dp(8)); if (lines == 1) setSingleLine() else { maxLines = lines; minLines = 1; isSingleLine = false }
        imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
        inputType = android.view.inputmethod.EditorInfo.TYPE_CLASS_TEXT or android.view.inputmethod.EditorInfo.TYPE_TEXT_FLAG_NO_SUGGESTIONS or (if (lines > 1) android.view.inputmethod.EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE else 0)
    }

    /** A small button whose label is recomputed after each tap (for on/off toggles). */
    fun toggle(labelOf: () -> String, click: () -> Unit): TextView { lateinit var b: TextView; b = kit.smallButton(labelOf()) { click(); b.text = labelOf() }; return b }

    fun full() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    fun weight(w: Float = 1f) = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w)

    /** A panel: its view, and an optional live refresh called once a second while visible. */
    abstract class Panel { abstract fun build(): View; open fun tick() {}; open fun onNavigation() {}; open fun onHide() {} }
}
