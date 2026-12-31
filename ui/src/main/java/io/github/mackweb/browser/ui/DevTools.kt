package io.github.mackweb.browser.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.mackweb.browser.engine.DevLogic
import io.github.mackweb.browser.engine.EngineTab
import org.json.JSONArray
import org.json.JSONObject

/**
 * Desktop-class developer tools, docked at the bottom, on the right, or maximised, with a draggable splitter.
 * A small JavaScript agent (res/raw/devagent.js) runs inside the page for the DOM, network detail, storage, performance,
 * audits and recorder; native hooks add console messages and Shields-blocked requests.
 */
class DevTools(private val context: Context, kit: Kit, private val host: DevHost) {
    enum class Dock { BOTTOM, RIGHT, MAX }
    enum class Tab(val label: String) { ELEMENTS("Elements"), CONSOLE("Console"), SOURCES("Sources"), NETWORK("Network"), PERF("Performance"), MEMORY("Memory"), APP("Application"), SECURITY("Security"), LIGHTHOUSE("Lighthouse"), RECORDER("Recorder") }

    val ctx = DevCtx(context, kit, host, devAgentScript(context))
    private var kit: Kit
        get() = ctx.kit
        set(v) { ctx.kit = v }
    var dock = Dock.BOTTOM
    private var frac = 0.45f
    var isOpen = false
        private set
    private var current = Tab.ELEMENTS
    private var showSettings = false

    val console = ConsolePanel(ctx)
    val network = NetworkPanel(ctx)
    val elements = ElementsPanel(ctx) { console.focusEval() }
    private val panels: Map<Tab, DevCtx.Panel> by lazy { mapOf(
        Tab.ELEMENTS to elements, Tab.CONSOLE to console, Tab.SOURCES to SourcesPanel(ctx, host), Tab.NETWORK to network, Tab.PERF to PerfPanel(ctx), Tab.MEMORY to MemoryPanel(ctx, host),
        Tab.APP to AppPanel(ctx), Tab.SECURITY to SecurityPanel(ctx, host), Tab.LIGHTHOUSE to LighthousePanel(ctx), Tab.RECORDER to RecorderPanel(ctx)) }
    val recorder get() = panels[Tab.RECORDER] as RecorderPanel
    private var settingsPanel: SettingsDrawer? = null

    /** The grip is 14 dp thin: a finger may also start to drag it from the 34 dp of the dock beside it, where a tap still reaches the buttons. */
    val root: LinearLayout = object : LinearLayout(context) {
        private val drag = HandleDrag(ViewConfiguration.get(context).scaledTouchSlop, ViewConfiguration.getLongPressTimeout().toLong())
        /** From the finger to the dock's grip edge, so that taking hold does not make the dock jump. */
        private var offX = 0f
        private var offY = 0f
        private fun follow(e: MotionEvent) = drag.follow(e, horizontal = dock == Dock.RIGHT) {
            offX = if (dock == Dock.RIGHT && layoutDirection == View.LAYOUT_DIRECTION_RTL) e.x - width else e.x; offY = e.y
            besideGrip(e.x, e.y)
        }
        override fun onInterceptTouchEvent(e: MotionEvent): Boolean = follow(e)
        @android.annotation.SuppressLint("ClickableViewAccessibility") // only drags are taken: there is no click to perform
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val dragging = follow(e)
            if (dragging) { parent?.requestDisallowInterceptTouchEvent(true); resizeTo(e.rawX - offX, e.rawY - offY) }
            return dragging || drag.watching || super.onTouchEvent(e)
        }
    }.apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; elevation = 6f * context.resources.displayMetrics.density }
    private val content = FrameLayout(context)
    private val tick = object : Runnable { override fun run() { if (isOpen) { (if (showSettings) null else panels[current])?.tick(); ctx.ui.postDelayed(this, 1000) } } }

    fun restyle(k: Kit) { kit = k; if (isOpen) render() }
    fun onConsole(tab: EngineTab, lvl: String, msg: String, source: String, line: Int) = console.add(tab, lvl, msg, source, line)
    fun onRequest(tab: EngineTab, method: String, url: String, kind: String, blocked: Boolean, status: Int) = network.native(tab, method, url, kind, blocked, status)
    fun forget(tab: EngineTab) { console.forget(tab); network.forget(tab) }

    fun onNavigation(tab: EngineTab) {
        ctx.navGen++
        if (tab === host.currentTab) { console.onNavigation(); network.onNavigation(); panels.values.forEach { it.onNavigation() } }
        if (recorder.recording) recorder.addNav(tab.url)
        if (isOpen && tab === host.currentTab) ctx.install(tab)
    }
    fun onPageFinished(tab: EngineTab) { if (isOpen && tab === host.currentTab) ctx.install(tab) }

    fun open(tab: Tab? = null) {
        if (tab != null) current = tab
        isOpen = true; root.visibility = View.VISIBLE; layoutDock(); render()
        ctx.tab?.let { ctx.install(it) }
        ctx.ui.removeCallbacks(tick); ctx.ui.postDelayed(tick, 1000)
    }

    fun close() { isOpen = false; root.visibility = View.GONE; ctx.call("pick(false)"); ctx.call("hl(null)"); host.docked(0, 0); host.close() }

    /** Context menu "Inspect element": the page stashed the element under the pointer before the dock changed the page's size. */
    fun inspectStashed() { open(Tab.ELEMENTS); elements.inspectStashed() }

    fun startPicker() { open(Tab.ELEMENTS); elements.startPick() }

    private fun layoutDock() {
        val parent = root.parent as? ViewGroup ?: return
        val pw = parent.width.takeIf { it > 0 } ?: return; val ph = parent.height
        val lp = root.layoutParams as FrameLayout.LayoutParams
        // A window smaller than the dock's least size (picture-in-picture, a split window) gives it what there is.
        when (dock) {
            Dock.BOTTOM -> { lp.width = ViewGroup.LayoutParams.MATCH_PARENT; lp.height = (ph * frac).toInt().coerceAtLeast(kit.dp(160)).coerceAtMost((ph * .85f).toInt()); lp.gravity = Gravity.BOTTOM; host.docked(lp.height, 0) }
            Dock.RIGHT -> { lp.height = ViewGroup.LayoutParams.MATCH_PARENT; lp.width = (pw * frac).toInt().coerceAtLeast(kit.dp(280)).coerceAtMost((pw * .8f).toInt()); lp.gravity = Gravity.END; host.docked(lp.width, 1) }
            Dock.MAX -> { lp.width = ViewGroup.LayoutParams.MATCH_PARENT; lp.height = ViewGroup.LayoutParams.MATCH_PARENT; lp.gravity = Gravity.TOP; host.docked(0, 0) }
        }
        root.layoutParams = lp
    }

    /**
     * Within 48 dp of the dock's grip edge, past the grip itself. A bottom dock takes this all along its top, where only the header's
     * buttons lie; a right dock only around the grip's mark, so that the panel below scrolls sideways as before.
     */
    private fun besideGrip(x: Float, y: Float): Boolean = when (dock) {
        Dock.BOTTOM -> y >= kit.dp(14) && y <= kit.dp(48)
        Dock.RIGHT -> (if (root.layoutDirection == View.LAYOUT_DIRECTION_RTL) root.width - x else x).let { it >= kit.dp(14) && it <= kit.dp(48) } && kotlin.math.abs(y - root.height / 2f) <= kit.dp(24)
        Dock.MAX -> false
    }

    /** Puts the dock's grip edge at the screen point ([x], [y]). */
    private fun resizeTo(x: Float, y: Float) {
        val parent = root.parent as? ViewGroup ?: return
        val loc = IntArray(2); parent.getLocationOnScreen(loc)
        val across = (x - loc[0]) / parent.width
        val fraction = if (dock != Dock.RIGHT) 1f - (y - loc[1]) / parent.height else if (parent.layoutDirection == View.LAYOUT_DIRECTION_RTL) across else 1f - across
        frac = fraction.coerceIn(.2f, .8f); layoutDock()
    }

    /** Called by the browser when its size changes. */
    fun onResize() { if (isOpen) layoutDock() }

    private fun render() {
        panels[current]?.onHide()
        root.removeAllViews(); root.setBackgroundColor(kit.surfaceCard)
        root.orientation = if (dock == Dock.RIGHT) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        val grip = splitter()
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        if (dock != Dock.MAX && dock == Dock.BOTTOM) root.addView(grip)
        if (dock == Dock.RIGHT) root.addView(grip)
        // header
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(kit.surfaceCanvas); setPaddingRelative(kit.dp(6), kit.dp(2), kit.dp(4), kit.dp(2)) }
        head.addView(iconBtn("pick", "Select element (Ctrl+Shift+C)") { startPicker() })
        head.addView(iconBtn("device", "Device mode (Ctrl+Shift+M)") { host.toggleDeviceMode() })
        val tabs = LinearLayout(context)
        Tab.entries.forEach { t ->
            val on = t == current && !showSettings
            tabs.addView(kit.text(t.label, 13f, if (on) kit.accent else kit.mute, on).apply {
                setPadding(kit.dp(11), kit.dp(9), kit.dp(11), kit.dp(9)); background = kit.ripple(if (on) kit.shape(kit.accentSoft, kit.dp(8)) else null, kit.dp(8))
                setOnClickListener { showSettings = false; current = t; render(); ctx.tab?.let { ctx.install(it) } }
                gravity = Gravity.CENTER; minHeight = kit.dp(48); minWidth = kit.dp(48); announceAs(selected = { on })
            })
        }
        head.addView(ctx.hscroll(tabs), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(iconBtn("gear", "DevTools settings") { showSettings = !showSettings; render() })
        head.addView(iconBtn(when (dock) { Dock.BOTTOM -> "dockr"; Dock.RIGHT -> "maxi"; Dock.MAX -> "dockb" }, "Dock: ${when (dock) { Dock.BOTTOM -> "right"; Dock.RIGHT -> "maximize"; Dock.MAX -> "bottom" }}") {
            dock = when (dock) { Dock.BOTTOM -> Dock.RIGHT; Dock.RIGHT -> Dock.MAX; Dock.MAX -> Dock.BOTTOM }; layoutDock(); render()
        })
        head.addView(iconBtn("close", "Close developer tools") { close() })
        col.addView(head, ctx.full())
        col.addView(ctx.divider())
        content.removeAllViews()
        (content.parent as? ViewGroup)?.removeView(content)
        col.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(col, if (dock == Dock.RIGHT) LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f) else LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        content.addView(if (showSettings) (SettingsDrawer(ctx, host).also { settingsPanel = it }.build()) else panels.getValue(current).build(), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun iconBtn(icon: String, desc: String, click: () -> Unit) = kit.icon(icon, kit.mute, 18).apply {
        setPadding(kit.dp(15), kit.dp(15), kit.dp(15), kit.dp(15)); background = kit.ripple(null, kit.dp(18)); contentDescription = desc; setOnClickListener { click() }; announceAs()
        layoutParams = LinearLayout.LayoutParams(kit.dp(48), kit.dp(48))
    }

    /** Drag handle: top edge when docked at the bottom, left edge when docked on the right. */
    private fun splitter(): View {
        val vertical = dock == Dock.RIGHT
        val v = object : View(context) {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = kit.faint }
            override fun onDraw(c: Canvas) { val w = width.toFloat(); val h = height.toFloat(); if (vertical) c.drawRoundRect(w / 2 - 1.5f * kit.dp(1), h / 2 - kit.dp(14), w / 2 + 1.5f * kit.dp(1), h / 2 + kit.dp(14), 4f, 4f, p) else c.drawRoundRect(w / 2 - kit.dp(14), h / 2 - 1.5f * kit.dp(1), w / 2 + kit.dp(14), h / 2 + 1.5f * kit.dp(1), 4f, 4f, p) }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                val parent = root.parent as? ViewGroup ?: return false
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { parent.requestDisallowInterceptTouchEvent(true); return true }
                    MotionEvent.ACTION_MOVE -> { resizeTo(e.rawX, e.rawY); return true }
                }
                return true
            }
        }
        v.setBackgroundColor(kit.surfaceCanvas); v.contentDescription = "Drag to resize developer tools"
        v.layoutParams = if (vertical) LinearLayout.LayoutParams(kit.dp(14), ViewGroup.LayoutParams.MATCH_PARENT) else LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(14))
        return v
    }

    fun handleKey(code: Int, ctrl: Boolean, shift: Boolean): Boolean = false
}

/** The in-page DevTools agent: the document-start capture first (a no-op when it already ran), then the agent that reads it. */
fun devAgentScript(context: Context): String = listOf(R.raw.devcapture, R.raw.devagent).joinToString("\n") { context.resources.openRawResource(it).bufferedReader().use { r -> r.readText() } }

/**
 * The network capture a tab runs before the page's own scripts, so requests made while loading reach the Network panel. The engine
 * installs it only while developer tools are open ([io.github.mackweb.browser.engine.EngineTab.setRequestLogging]): a page loaded
 * before that shows its load-time requests after a reload.
 */
fun earlyPageScripts(context: Context): List<String> = listOf(context.resources.openRawResource(R.raw.devcapture).bufferedReader().use { it.readText() })
