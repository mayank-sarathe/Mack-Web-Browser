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
