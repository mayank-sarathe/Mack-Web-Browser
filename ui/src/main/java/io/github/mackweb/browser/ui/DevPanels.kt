package io.github.mackweb.browser.ui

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
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.UrlPolicy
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
    fun profileName(tab: EngineTab): String
    /** True while this private tab is locked: the list then says nothing about its page. */
    fun hidden(tab: EngineTab): Boolean = false
    fun close()
}

/** Live table of tabs: state, blocked trackers, profile, plus End / Sleep. Refreshes once a second while visible. */
class TaskManager(private val context: Context, private var kit: Kit, private val host: TaskHost) {
    private val ui = Handler(Looper.getMainLooper())
    val root = FrameLayout(context).apply { visibility = View.GONE; setBackgroundColor(kit.scrim); isClickable = true; setOnClickListener { close() }; accessibilityPaneTitle = "Task manager" }
    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val summary = TextView(context)
    private val domCounts = HashMap<Int, Int>()
    private val tick = object : Runnable { override fun run() { if (root.visibility == View.VISIBLE) { fill(); ui.postDelayed(this, 1000) } } }

    fun restyle(k: Kit) { kit = k; root.setBackgroundColor(k.scrim) }
    val isOpen get() = root.visibility == View.VISIBLE

    fun open() {
        root.removeAllViews()
        // list and summary live on across opens: detach them from the previous card before re-adding.
        (list.parent as? ViewGroup)?.removeView(list); (summary.parent as? ViewGroup)?.removeView(summary)
        val card = kit.card().apply { elevation = kit.dp(8).toFloat(); isClickable = true }
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(kit.dp(16), kit.dp(12), kit.dp(8), kit.dp(6)) }
        head.addView(kit.icon("tasks", kit.accent, 20), LinearLayout.LayoutParams(kit.dp(20), kit.dp(20)).apply { marginEnd = kit.dp(10) })
        head.addView(kit.text("Task manager", 16f, kit.ink, true).apply { isAccessibilityHeading = true }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(kit.icon("close", kit.mute, 18).apply { setPadding(kit.dp(15), kit.dp(15), kit.dp(15), kit.dp(15)); background = kit.ripple(null, kit.dp(18)); contentDescription = "Close task manager"; setOnClickListener { close() }; announceAs() }, LinearLayout.LayoutParams(kit.dp(48), kit.dp(48)))
        card.addView(head)
        summary.apply { textSize = 12f; setTextColor(kit.mute); setPadding(kit.dp(16), 0, kit.dp(16), kit.dp(8)) }
        card.addView(summary)
        card.addView(kit.hairline())
        card.addView(ScrollView(context).apply { addView(list) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(card, FrameLayout.LayoutParams(kit.dp(640), kit.dp(420), Gravity.CENTER).apply { }.also { lp -> root.addOnLayoutChangeListener { v, l, t, r, b, _, _, _, _ ->
            val w = r - l; val h = b - t
            lp.width = minOf(kit.dp(680), (w * 0.94f).toInt()); lp.height = minOf(kit.dp(420), (h * 0.86f).toInt()); card.layoutParams = lp } })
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
        host.currentTab?.takeIf { !it.isSleeping }?.let { t -> t.evaluate("document.getElementsByTagName('*').length") { r -> r?.trim()?.toIntOrNull()?.let { domCounts[t.id] = it } } }
        list.removeAllViews()
        for (t in tabs) {
            val cur = t === host.currentTab
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(kit.dp(16), kit.dp(8), kit.dp(10), kit.dp(8)); if (cur) setBackgroundColor(kit.accentSoft) }
            val locked = host.hidden(t)
            val hostName = if (locked) io.github.mackweb.browser.engine.PrivateLock.HIDDEN_TITLE else runCatching { java.net.URI(t.url).host }.getOrNull().orEmpty().ifEmpty { "New tab" }
            val fav = if (locked) null else t.favicon
            if (fav != null) row.addView(android.widget.ImageView(context).apply { setImageBitmap(fav); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER; setPadding(kit.dp(3), kit.dp(3), kit.dp(3), kit.dp(3)); background = kit.shape(kit.surfacePill, kit.dp(8)) }, LinearLayout.LayoutParams(kit.dp(28), kit.dp(28)).apply { marginEnd = kit.dp(10) })
            else row.addView(kit.siteIcon(hostName, 28), LinearLayout.LayoutParams(kit.dp(28), kit.dp(28)).apply { marginEnd = kit.dp(10) })
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            col.addView(kit.text(if (locked) hostName else t.title.ifBlank { hostName }, 13.5f, kit.ink, true, 1))
            val dom = if (cur && !t.isSleeping) domCounts[t.id]?.let { " · $it DOM nodes" }.orEmpty() else ""
            col.addView(kit.text("$hostName$dom", 11.5f, kit.mute, false, 1).also { kit.tnum(it) })
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = kit.dp(8) })
            val profileName = if (t.isPrivate) "Private" else host.profileName(t)
            row.addView(kit.badge(profileName, if (t.isPrivate) Color.WHITE else kit.accent, if (t.isPrivate) Color.parseColor("#FF3A4254") else kit.accentSoft), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = kit.dp(10) })
            val dot = View(context).apply { background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(if (t.isSleeping) kit.faint else kit.ok) } }
            row.addView(dot, LinearLayout.LayoutParams(kit.dp(8), kit.dp(8)).apply { marginEnd = kit.dp(6) })
            row.addView(kit.text(if (t.isSleeping) "Sleeping" else if (cur) "Active" else "Awake", 12f, if (t.isSleeping) kit.faint else if (cur) kit.accent else kit.ok, true).apply { width = kit.dp(64) })
            row.addView(kit.tnum(kit.text("${host.blocked(t)} blocked", 12f, kit.mute)).apply { width = kit.dp(76) })
            if (!t.isSleeping && !cur) row.addView(kit.smallButton("Sleep") { host.sleep(t); fill() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = kit.dp(6) })
            row.addView(kit.smallButton("End", danger = true) { host.end(t); fill() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            row.setOnClickListener { host.select(t); close() }
            list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            list.addView(kit.hairline(16))
        }
    }
}
