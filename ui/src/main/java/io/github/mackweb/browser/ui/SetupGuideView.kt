package io.github.mackweb.browser.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.mackweb.browser.engine.GuideAction
import io.github.mackweb.browser.engine.GuideBlock
import io.github.mackweb.browser.engine.GuideEnv
import io.github.mackweb.browser.engine.GuideNav
import io.github.mackweb.browser.engine.GuideOption
import io.github.mackweb.browser.engine.GuideSession
import io.github.mackweb.browser.engine.GuideSetting
import io.github.mackweb.browser.engine.GuideStep
import io.github.mackweb.browser.engine.GuideText
import io.github.mackweb.browser.engine.GuideToggle
import io.github.mackweb.browser.engine.SetupGuide

/** What the setup guide reads and changes. Every setting goes to the store Settings itself uses, so a choice applies to the live browser at once. */
interface GuideHost {
    fun read(setting: GuideSetting): String
    fun write(setting: GuideSetting, value: String)
    /** One fresh reading of the window, the MackDex helper and the default-browser role. */
    fun env(): GuideEnv
    /** The step on screen, kept so a run interrupted by the system comes back to it; null when no guide is open. */
    var savedStep: String?
    /** The finish screen was reached: the guide counts as seen from here on. */
    fun reachedEnd()
    /** The guide went away, by any way out. */
    fun closed()
    /** Keeps [px] at the end edge of the browser free for the guide's panel (0 gives it back). */
    fun reserve(px: Int)
    /** While true the browser beside or behind the guide takes no focus and is hidden from the screen reader. */
    fun blockBrowser(on: Boolean)
    /** Marks the real shield button with a ring. False when that button is not on screen: the guide then shows its picture. */
    fun peekShield(on: Boolean): Boolean
    /** Android's own default-browser question. Called only from the user's tap on the button. */
    fun requestBrowserRole(done: (Boolean) -> Unit)
    fun importBookmarks(done: (BookmarkImporter.Result) -> Unit)
    fun openAbout()
    /** The usage counts switch: the same stored value Settings shows. */
    var usageOn: Boolean
    fun showUsageCounts()
    /** Android's own permission questions. Called only from the finish button. */
    fun requestSetupPermissions(wanted: List<GuideToggle>)
}

/**
 * The setup guide's view. On a phone it fills the window with its buttons at the bottom; in the desktop layout on a wide window it is a
 * panel on the end edge and the real browser stays visible beside it, so each choice is seen applying. Which steps there are and what
 * they say comes from [SetupGuide]; this class draws the blocks, keeps the focus and the screen reader in the right place, and
 * rebuilds itself when the theme, the window or the layout changes. It holds no text of its own.
 */
class SetupGuideView(private val context: Context, private var kit: Kit, private val host: GuideHost) {
    private inner class Root : FrameLayout(context) {
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w, h, oldw, oldh); if (isOpen) post { layoutChanged() } }
        /** Back from Android's question, the file picker or Android settings: the default-browser state may have changed. */
        override fun onWindowFocusChanged(hasWindowFocus: Boolean) { super.onWindowFocusChanged(hasWindowFocus); if (hasWindowFocus && isOpen) post { stateMayHaveChanged() } }
    }

    val root: FrameLayout = Root().apply { visibility = View.GONE }
    val isOpen get() = root.visibility == View.VISIBLE

    private val panel = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = ScrollView(context).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(content, ViewGroup.LayoutParams(MATCH, MATCH)) }
    private val footer = FlowRow(context)

    private var steps: List<GuideStep> = emptyList()
    private var index = 0
    private var welcome = true
    private var env = GuideEnv(touchChrome = true, sideTabs = false)
    private var session = GuideSession(host::read, host::write)
    private var sideForm = false
    private var insetStart = 0; private var insetTop = 0; private var insetEnd = 0; private var insetBottom = 0
    /** Room kept under the buttons for the MackDex dock. */
    var extraBottomPx = 0
        set(v) { if (field != v) { field = v; if (isOpen) applyForm() } }

    // what the user did on the way, so a redraw (theme, rotation) shows the same thing
    private var peekOpen = false
    private var peekLive = false
    private var askedDefault = false
    private var defaultResult: String? = null
    private var importResult: String? = null
    /** Permission switches the user turned off in this run. */
    private val switchedOff = HashSet<GuideToggle>()
    private val refreshers = ArrayList<() -> Unit>()
    private val titleId = View.generateViewId()
    private val skipAllId = View.generateViewId()

    init {
        panel.addView(header, LinearLayout.LayoutParams(MATCH, WRAP))
        panel.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        panel.addView(footer, LinearLayout.LayoutParams(MATCH, WRAP))
        root.addView(panel)
    }

    private fun dp(v: Int) = kit.dp(v)
    /** Android's font size at 150 % or more: three-across choices are stacked, so a one-word label is never broken in the middle. */
    private val bigText get() = context.resources.configuration.fontScale >= 1.5f
    private val rtl get() = root.layoutDirection == View.LAYOUT_DIRECTION_RTL
    private val step get() = steps[index]

    // ---- opening, closing, moving ----

    /** [welcome] is false when the guide is opened again from Help, Settings or a Start Page. [resumeId] is the step an interrupted run was on. */
    fun open(welcome: Boolean, resumeId: String? = null) {
        if (isOpen) return
        this.welcome = welcome; session = GuideSession(host::read, host::write)
        peekOpen = false; peekLive = false; askedDefault = false; defaultResult = null; importResult = null; switchedOff.clear()
        steps = emptyList(); index = 0; recompute()
        index = SetupGuide.resumeIndex(steps, resumeId)
        root.visibility = View.VISIBLE; root.isClickable = true // taps beside the panel do not reach the browser
        host.blockBrowser(true)
        applyForm(); session.enter(step); render(0, focusTitle = true)
    }

    private fun close() {
        if (!isOpen) return
        setPeek(false)
        root.visibility = View.GONE; root.isClickable = false
        host.reserve(0); host.blockBrowser(false)
        host.savedStep = null; host.closed()
    }

    private fun go(move: GuideNav.Move) {
        if (!isOpen) return
        val leaving = step
        val r = GuideNav.move(steps.size, index, move)
        if (r.restore) session.restore(leaving)
        setPeek(false)
        if (r.close) {
            // Only the finish button asks, with the switches on screen. Skip all, Escape and Back ask Android nothing.
            val wanted = if (move == GuideNav.Move.NEXT && leaving.id == SetupGuide.DONE) SetupGuide.permissionsWanted(env, switchedOff) else emptyList()
            close()
            if (wanted.isNotEmpty()) host.requestSetupPermissions(wanted)
            return
        }
        val dir = if (r.index > index) 1 else -1
        index = r.index; session.enter(step); render(dir, focusTitle = true)
    }

    /** Android Back and the Back button: the previous step, and out from the first. An open "Show me the shield" closes first. */
    fun back() { if (peekOpen) { setPeek(false); render(0, focusTitle = false) } else go(GuideNav.Move.BACK) }

    /** "Skip all", "Start browsing" and Escape: out, keeping what was chosen, with no question asked. */
    fun skipAll() = go(GuideNav.Move.SKIP_ALL)

    /** Keys while the guide is open. Escape leaves, Alt+Left goes back, Enter outside a button is the main button; the rest is ordinary focus movement. */
    fun onKey(event: KeyEvent): Boolean {
        if (!isOpen || event.action != KeyEvent.ACTION_DOWN) return false
        return when {
            event.keyCode == KeyEvent.KEYCODE_ESCAPE -> { if (peekOpen) back() else skipAll(); true }
            event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && event.isAltPressed -> { back(); true }
            (event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) && root.findFocus()?.isClickable != true -> { primary(); true }
            else -> false
        }
    }

    private fun primary() = go(GuideNav.Move.NEXT)

    // ---- following the theme, the window and the device ----

    fun restyle(k: Kit) { kit = k; if (isOpen) root.post { if (isOpen) { applyForm(); render(0, focusTitle = false) } } }

    fun setInsets(start: Int, top: Int, end: Int, bottom: Int) {
        if (start == insetStart && top == insetTop && end == insetEnd && bottom == insetBottom) return
        insetStart = start; insetTop = top; insetEnd = end; insetBottom = bottom
        if (isOpen) applyForm()
    }

    /** The window was resized or turned, or the phone and desktop layouts swapped: the steps and the form follow, the place is kept by step id. */
    fun layoutChanged() {
        if (!isOpen) return
        val before = steps.map { it.id } to sideForm
        val layoutStep = step.id == SetupGuide.TABS || step.id == SetupGuide.BAR
        recompute(); applyForm()
        if (before != (steps.map { it.id } to sideForm)) {
            setPeek(false) // the ring was on a button of the other form
            if (layoutStep) session.enter(step) // the other layout's step: what it opens with is its own setting
            render(0, focusTitle = false)
        }
    }

    private fun stateMayHaveChanged() {
        val was = env
        val now = host.env()
        if (now == was) return
        if (askedDefault && now.roleHeld && !was.roleHeld) defaultResult = t(GuideText.DEFAULT_YES)
        recompute(); render(0, focusTitle = false)
    }

    private fun recompute() {
        env = host.env()
        val id = steps.getOrNull(index)?.id
        // The row that was just answered stays on screen with its result instead of vanishing under the finger.
        steps = SetupGuide.steps(env.copy(roleHeld = env.roleHeld && !askedDefault), welcome)
        if (id != null) index = SetupGuide.resumeIndex(steps, id)
    }

    private fun widthDp(): Int {
        val w = root.width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels
        return (w / context.resources.displayMetrics.density).toInt()
    }

    private fun applyForm() {
        sideForm = SetupGuide.sidePanelForm(env.touchChrome, widthDp())
        val panelW = dp(SetupGuide.PANEL_WIDTH_DP)
        panel.layoutParams = if (sideForm) FrameLayout.LayoutParams(panelW + insetEnd, MATCH, Gravity.END) else FrameLayout.LayoutParams(MATCH, MATCH)
        val r = dp(24).toFloat()
        panel.background = GradientDrawable().apply {
            setColor(kit.surfaceCard)
            if (sideForm) { // one hairline and rounded inner corners; no scrim, the browser beside it is the preview
                setStroke(dp(1), kit.line)
                cornerRadii = if (rtl) floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f) else floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
            }
        }
        panel.elevation = if (sideForm) dp(12).toFloat() else 0f
        val side = if (sideForm) dp(20) else maxOf(dp(20), (root.width - dp(560)) / 2) // a tablet held upright keeps a readable column
        panel.setPaddingRelative(if (sideForm) 0 else insetStart, insetTop, insetEnd, insetBottom + extraBottomPx)
        header.setPaddingRelative(side, dp(4), side - dp(12), 0)
        content.setPaddingRelative(side, dp(8), side, dp(16))
        footer.setPaddingRelative(side - dp(12), dp(8), side - dp(12), dp(8))
        content.gravity = if (sideForm) Gravity.TOP else Gravity.CENTER_VERTICAL
        host.reserve(if (sideForm) panelW else 0)
    }

    // ---- drawing a step ----

    private fun render(dir: Int, focusTitle: Boolean) {
        val keep = if (focusTitle) null else root.findFocus()?.tag as? String
        val scrolledTo = scroll.scrollY
        refreshers.clear()
        host.savedStep = step.id
        if (step.id == SetupGuide.DONE) host.reachedEnd()
        val progress = SetupGuide.progress(steps, index)
        panel.accessibilityPaneTitle = progress?.let { t(GuideText.pane(it.first, it.second)) } ?: t(GuideText.DIALOG)

        header.removeAllViews(); header.minimumHeight = dp(56)
        if (progress != null) {
            val bars = LinearLayout(context).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
            for (i in 1..progress.second) bars.addView(View(context).apply { background = kit.shape(if (i <= progress.first) kit.accent else kit.surfacePill, dp(2)) }, LinearLayout.LayoutParams(0, dp(4), 1f).apply { marginEnd = dp(4) })
            header.addView(bars, LinearLayout.LayoutParams(0, WRAP, 1f))
            header.addView(kit.text(t(GuideText.progress(progress.first, progress.second)), 13f, kit.mute).apply { setPaddingRelative(dp(8), 0, dp(4), 0) })
            header.addView(textButton(t(GuideText.SKIP_ALL), kit.ink, t(GuideText.SKIP_ALL_A11Y), "skipAll") { skipAll() }.apply { id = skipAllId; nextFocusForwardId = titleId })
        }

        content.removeAllViews()
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        if (step.id == SetupGuide.WELCOME) column.addView(logo(), LinearLayout.LayoutParams(dp(56), dp(56)).apply { bottomMargin = dp(16) })
        val title = kit.text(t(step.title), 24f, kit.ink, true).apply {
            id = titleId; tag = "title"; isAccessibilityHeading = true; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            isFocusable = true; isFocusableInTouchMode = true; defaultFocusHighlightEnabled = false
        }
        column.addView(title)
        column.addView(kit.text(t(step.body), 15f, kit.mute).apply { setLineSpacing(0f, 1.15f); setPadding(0, dp(6), 0, dp(4)) })
        val hideTable = peekOpen && !peekLive && !sideForm // on a phone the table gives way to the picture, so the sentence under it is never cut off
        step.blocks.forEach { b -> if (!(hideTable && b is GuideBlock.Table)) block(b)?.let { column.addView(it, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) }) } }
        content.addView(column, LinearLayout.LayoutParams(MATCH, WRAP))

        footer.removeAllViews(); footer.endChild = null
        val main = filledButton(step.primary, step.primaryA11y, "primary") { primary() }
        when {
            step.id == SetupGuide.WELCOME -> footer.addView(textButton(t(GuideText.WELCOME_SKIP), kit.ink, null, "skipAll") { skipAll() })
            else -> {
                footer.addView(textButton(t(GuideText.BACK), kit.accent, null, "back") { back() })
                if (step.counted) footer.addView(textButton(t(GuideText.SKIP), kit.ink, t(GuideText.SKIP_A11Y), "skip") { go(GuideNav.Move.SKIP) })
            }
        }
        footer.addView(main); footer.endChild = main
        if (progress != null) main.nextFocusForwardId = skipAllId // Tab order: choices, Back, Skip, the main button, and Skip all last

        refresh()
        if (dir != 0 && ValueAnimator.areAnimatorsEnabled()) { // "Remove animations" in Android's settings: the step simply appears
            column.alpha = 0f; column.translationX = dp(16).toFloat() * dir * (if (rtl) -1 else 1)
            column.animate().alpha(1f).translationX(0f).setDuration(220).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }
        val target = keep?.let { panel.findViewWithTag<View>(it) }?.takeIf { it.isFocusable } ?: title
        target.requestFocus()
        // A new step starts at its top. A redraw of the same step (a result arrived, the theme changed) stays where the reader was.
        if (focusTitle) scroll.scrollTo(0, 0) else scroll.post { scroll.scrollTo(0, scrolledTo) }
        if (focusTitle) title.post { title.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) }
    }

    /** Every control shows what the stores hold now. Called after any choice, so nothing on screen is the guide's own memory. */
    private fun refresh() = refreshers.toList().forEach { it() }

    private fun choose(setting: GuideSetting, value: String) { if (session.choose(setting, value)) refresh() }

    private fun block(b: GuideBlock): View? = when (b) {
        is GuideBlock.Bullets -> bullets(b)
        is GuideBlock.Cards -> cards(b)
        is GuideBlock.Segments -> segments(b)
        is GuideBlock.Table -> table(b)
        is GuideBlock.Bars -> bars(b)
        is GuideBlock.Flow -> flow(b)
        is GuideBlock.StateLine -> iconLine("info", kit.mute, t(b.text), kit.ink, false).apply { background = kit.shape(kit.surfacePill, dp(12)); setPadding(dp(12), dp(10), dp(12), dp(10)) }
        is GuideBlock.ActionRow -> actionRow(b)
        is GuideBlock.Note -> when (b.tone) {
            GuideBlock.Tone.PROMISE -> iconLine("check", okText, t(b.text), kit.ink, true)
            GuideBlock.Tone.STRONG -> kit.text(t(b.text), 14f, kit.ink).apply { setLineSpacing(0f, 1.15f) }
            GuideBlock.Tone.CREDIT, GuideBlock.Tone.PLAIN -> kit.text(t(b.text), 13f, kit.mute).apply { setLineSpacing(0f, 1.15f) }
        }
        is GuideBlock.Peek -> peek(b)
        is GuideBlock.Switches -> switches(b)
        GuideBlock.Summary -> summary()
        is GuideBlock.Link -> link(b)
    }

    // ---- the pieces ----

    /** Green that keeps 4.5:1 on the panel in both themes. */
    private val okText get() = Color.parseColor(if (kit.dark) "#FF4CC38A" else "#FF16713A")

    /** The exact logo: the transparent mark on a dark surface, the white-tile mark on a light one. Never a letter. */
    private fun logo() = ImageView(context).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO // the title beside it already says the name
        if (kit.dark) setImageResource(R.drawable.brand_logo_clear)
        else {
            setImageResource(R.drawable.brand_logo); setBackgroundColor(Color.WHITE)
            outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, v.width * .24f) } }; clipToOutline = true
        }
    }

    private fun tone(name: String): Pair<Int, Int> = when (name) { // the feature colours of the design system: icon, then its container
        "share" -> if (kit.dark) 0xFFFF7A52.toInt() to 0xFF40241C.toInt() else 0xFFC2410C.toInt() to 0xFFFFE6DC.toInt()
        "turbo" -> if (kit.dark) 0xFFB197FC.toInt() to 0xFF2A2447.toInt() else 0xFF6D3FD6.toInt() to 0xFFEBE4FF.toInt()
        else -> if (kit.dark) 0xFF6EA0FF.toInt() to 0xFF1B2A47.toInt() else 0xFF1F5FE0.toInt() to 0xFFDFE9FF.toInt()
    }

    private fun bullets(b: GuideBlock.Bullets) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; background = kit.shape(kit.surfacePill, dp(18)); setPadding(dp(14), dp(6), dp(14), dp(6))
        b.items.forEach { item ->
            val (fg, bg) = tone(item.tone)
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, dp(10)); isScreenReaderFocusable = true; contentDescription = "${t(item.title)}. ${t(item.body)}" }
            row.addView(FrameLayout(context).apply { background = kit.shape(bg, dp(12)); addView(kit.icon(item.icon, fg, 22), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)) }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(14) })
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
            col.addView(kit.text(t(item.title), 15f, kit.ink, true)); col.addView(kit.text(t(item.body), 13f, kit.mute))
            row.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(row)
        }
    }

    /** The guide's words are written in English by the engine; this is what is shown. */
    private fun t(english: String) = context.said(english)

    private fun iconLine(icon: String, iconColor: Int, text: String, color: Int, bold: Boolean) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(kit.icon(icon, iconColor, 18), LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(10) })
        addView(kit.text(text, 13.5f, color, bold).apply { setLineSpacing(0f, 1.15f) }, LinearLayout.LayoutParams(0, WRAP, 1f))
    }

    private fun ring(radiusPx: Int): Drawable = GradientDrawable().apply { setColor(Color.TRANSPARENT); cornerRadius = radiusPx.toFloat(); setStroke(dp(2), kit.accent) }

    /** A 2 dp focus ring on anything the keyboard can reach. */
    private fun <T : View> T.focusRing(radiusPx: Int): T = apply {
        defaultFocusHighlightEnabled = false
        setOnFocusChangeListener { v, has -> v.foreground = if (has) ring(radiusPx) else null }
    }

    private fun textButton(label: String, color: Int, a11y: String?, tag: String, onClick: () -> Unit) = kit.text(label, 15f, color, true).apply {
        this.tag = tag; gravity = Gravity.CENTER; minHeight = dp(48); minWidth = dp(48); setPadding(dp(12), dp(8), dp(12), dp(8))
        background = kit.ripple(null, dp(14)); isClickable = true; isFocusable = true; if (a11y != null) contentDescription = a11y
        accessibilityDelegate = asButton; setOnClickListener { onClick() }
    }.focusRing(dp(14))

    private fun filledButton(label: String, a11y: String?, tag: String, onClick: () -> Unit) = kit.text(label, 15f, kit.style.onAccent, true).apply {
        this.tag = tag; gravity = Gravity.CENTER; minHeight = dp(48); minWidth = dp(72); setPadding(dp(20), dp(8), dp(20), dp(8))
        background = kit.ripple(kit.shape(kit.accent, dp(14)), dp(14)); isClickable = true; isFocusable = true; if (a11y != null) contentDescription = a11y
        accessibilityDelegate = asButton; setOnClickListener { onClick() }
    }.focusRing(dp(14))

    private fun softButton(label: String, icon: String?, tag: String, onClick: () -> Unit) = LinearLayout(context).apply {
        this.tag = tag; gravity = Gravity.CENTER; minimumHeight = dp(48); setPaddingRelative(dp(16), dp(8), dp(18), dp(8))
        background = kit.ripple(kit.shape(kit.surfaceCard, dp(14), kit.line), dp(14)); isClickable = true; isFocusable = true; contentDescription = label
        if (icon != null) addView(kit.icon(icon, kit.ink, 20), LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(10) })
        addView(kit.text(label, 14.5f, kit.ink, true))
        accessibilityDelegate = asButton; setOnClickListener { onClick() }
    }.focusRing(dp(14))

    private val asButton = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(v: View, info: AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(v, info); info.className = "android.widget.Button" }
    }
    private val asRadio = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(v: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(v, info); info.className = "android.widget.RadioButton"; info.isCheckable = true; info.isChecked = v.isSelected
        }
    }

    /**
     * One choice as a radio group: a tap or an arrow key selects and saves, Tab stops once on the selected option, and the screen reader
     * hears the group's name, the option, whether it is selected and its place. [paint] draws one option on or off.
     */
    private fun wireGroup(setting: GuideSetting, options: List<GuideOption>, cells: List<View>, desc: TextView?, fallback: String?, stacked: Boolean, paint: (Int, Boolean) -> Unit) {
        val sync = {
            val sel = options.indexOfFirst { it.value == host.read(setting) }
            cells.forEachIndexed { i, c ->
                val on = i == sel
                c.isSelected = on; paint(i, on); c.isFocusable = on || (sel < 0 && i == 0)
                c.stateDescription = "${if (on) t(GuideText.SELECTED) else t(GuideText.NOT_SELECTED)}, ${t(GuideText.position(i + 1, cells.size))}"
            }
            val line = options.getOrNull(sel)?.desc ?: fallback.takeIf { sel < 0 }
            val shown = line?.let(::t).orEmpty()
            if (desc != null && desc.text.toString() != shown) desc.text = shown
        }
        cells.forEachIndexed { i, c ->
            val o = options[i]
            c.tag = "opt:${setting.name}:${o.value}"; c.isClickable = true
            c.contentDescription = listOfNotNull("${t(setting.a11y)}: ${t(o.label)}", o.sub?.let(::t)).joinToString(". ")
            c.accessibilityDelegate = asRadio
            c.setOnClickListener { choose(setting, o.value) }
            c.setOnKeyListener { _, code, ev ->
                val step = when (code) { // left and right follow the reading direction; up and down when the options are stacked
                    KeyEvent.KEYCODE_DPAD_RIGHT -> if (stacked) 0 else if (rtl) -1 else 1
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (stacked) 0 else if (rtl) 1 else -1
                    KeyEvent.KEYCODE_DPAD_DOWN -> if (stacked) 1 else 0
                    KeyEvent.KEYCODE_DPAD_UP -> if (stacked) -1 else 0
                    else -> 0
                }
                if (ev.action != KeyEvent.ACTION_DOWN || ev.isAltPressed || step == 0) false
                else { val j = i + step; if (j in cells.indices) { choose(setting, options[j].value); cells[j].isFocusable = true; cells[j].requestFocus() }; true }
            }
        }
        refreshers += sync
    }

    private fun radioDot(on: Boolean): Drawable {
        val outer = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.TRANSPARENT); setStroke(dp(2), if (on) kit.accent else kit.mute) }
        if (!on) return outer
        return LayerDrawable(arrayOf(outer, GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(kit.accent) })).apply { val i = dp(5); setLayerInset(1, i, i, i, i) }
    }

    /** Picture cards. The pictures are drawn from the theme's colours ([GuideArt]) and hidden from the screen reader. */
    private fun cards(b: GuideBlock.Cards): View {
        val wrap = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val three = b.options.size > 2 // three across on a 360 dp phone: tighter cards, the dot above a one-word label
        val stacked = three && bigText
        val row = LinearLayout(context).apply { orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL }
        val cells = ArrayList<LinearLayout>(); val dots = ArrayList<View>()
        b.options.forEachIndexed { i, o ->
            val pad = if (three) 8 else 10
            val cell = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(pad), dp(pad), dp(pad), dp(12)) }.focusRing(dp(18))
            GuideArt.kindFor(b.setting, o.value)?.let { kind -> cell.addView(ArtView(context, GuideArt(kind, kit, rtl), kind.aspect, dp(if (kind.portrait) 132 else 400)), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(10) }) }
            val dot = View(context); dots += dot
            cell.addView(LinearLayout(context).apply {
                orientation = if (three && !stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL; gravity = if (three && !stacked) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
                addView(dot, LinearLayout.LayoutParams(dp(18), dp(18)).apply { if (three && !stacked) bottomMargin = dp(6) else marginEnd = dp(8) })
                addView(kit.text(t(o.label), if (three) 14f else 15f, kit.ink, true).apply { if (three && !stacked) gravity = Gravity.CENTER }, if (three && !stacked) LinearLayout.LayoutParams(MATCH, WRAP) else LinearLayout.LayoutParams(0, WRAP, 1f))
            })
            if (o.sub != null) cell.addView(kit.text(t(o.sub!!), 13f, kit.mute).apply { setPadding(0, dp(4), 0, 0) })
            cells += cell
            row.addView(cell, if (stacked) LinearLayout.LayoutParams(MATCH, WRAP).apply { if (i > 0) topMargin = dp(10) } else LinearLayout.LayoutParams(0, MATCH, 1f).apply { if (i > 0) marginStart = dp(10) })
        }
        wrap.addView(row)
        val desc = if (b.options.any { it.desc != null }) kit.text("", 14f, kit.ink).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE; setPadding(dp(2), dp(12), dp(2), 0) }.also { wrap.addView(it) } else null
        wireGroup(b.setting, b.options, cells, desc, null, stacked) { i, on ->
            cells[i].background = kit.ripple(kit.shape(if (on) kit.accentSoft else kit.surfacePill, dp(18), if (on) kit.accent else Color.TRANSPARENT, dp(2)), dp(18))
            dots[i].background = radioDot(on)
        }
        return wrap
    }

    /** A segmented control in a 48 dp track; labels wrap to a second line at large font sizes instead of being cut. */
    private fun segments(b: GuideBlock.Segments): View {
        val wrap = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        if (b.caption != null) wrap.addView(kit.text(t(b.caption!!), 14f, kit.ink, true).apply { setPaddingRelative(dp(2), 0, 0, dp(8)) })
        // At large font sizes a long single word ("Standard", "Maximum") does not fit a third of a phone: the segments are then stacked.
        val stacked = bigText && b.options.size > 2 && b.options.any { o -> t(o.label).split(' ').any { it.length > 6 } }
        val track = LinearLayout(context).apply { orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL; background = kit.shape(kit.surfacePill, dp(14)); setPadding(dp(2), dp(2), dp(2), dp(2)); minimumHeight = dp(48) }
        val cells = b.options.map { o ->
            kit.text(t(o.label), 14f, kit.ink).apply { gravity = Gravity.CENTER; minHeight = dp(48); maxLines = 2; setPadding(dp(4), dp(4), dp(4), dp(4)) }.focusRing(dp(12))
                .also { track.addView(it, if (stacked) LinearLayout.LayoutParams(MATCH, WRAP) else LinearLayout.LayoutParams(0, MATCH, 1f)) }
        }
        wrap.addView(track)
        val desc = kit.text("", 14f, kit.ink).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE; setLineSpacing(0f, 1.15f); setPadding(dp(2), dp(10), dp(2), 0) }
        wrap.addView(desc)
        wireGroup(b.setting, b.options, cells, desc, b.fallbackDesc, stacked) { i, on ->
            cells[i].background = kit.ripple(if (on) kit.shape(kit.accent, dp(12)) else null, dp(12))
            cells[i].setTextColor(if (on) kit.style.onAccent else kit.ink); cells[i].setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
        }
        return wrap
    }

    /** What the selected level does, in words: the state is never colour alone. */
    private fun table(b: GuideBlock.Table): View {
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val cells = b.rows.map { r ->
            col.addView(kit.hairline())
            val value = kit.text("", 14f, kit.mute, true)
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(2), dp(10), dp(2), dp(10)); isScreenReaderFocusable = true }
            row.addView(kit.text(t(r.label), 14f, kit.ink).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(12) })
            row.addView(value.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO })
            col.addView(row); Triple(r, row, value)
        }
        refreshers += {
            val v = host.read(b.setting)
            cells.forEach { (r, row, value) ->
                val cell = r.cells[v] ?: GuideText.SHIELDS_OFF // the engine's English: compared as it is, translated as it is shown
                value.text = t(cell); value.setTextColor(if (cell == GuideText.CELL_BLOCKED) okText else kit.mute)
                row.contentDescription = "${t(r.label)}: ${t(cell)}"
            }
        }
        return col
    }

    /** The measured Turbo times as bars; the selected speed is the accented one. Read to a screen reader as one sentence. */
    private fun bars(b: GuideBlock.Bars): View {
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; isScreenReaderFocusable = true; contentDescription = "${t(b.a11y)}. ${t(b.caption)}" }
        val max = b.rows.maxOf { it.seconds }.coerceAtLeast(1)
        val parts = b.rows.map { r ->
            val label = kit.tnum(kit.text(t(r.label), 13f, kit.ink)); val fill = View(context); val secs = kit.tnum(kit.text("${r.seconds} s", 13f, kit.mute))
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(5), 0, dp(5)); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
            row.addView(label, LinearLayout.LayoutParams(dp(72), WRAP))
            row.addView(LinearLayout(context).apply {
                addView(fill, LinearLayout.LayoutParams(0, dp(10), r.seconds.toFloat())); addView(View(context), LinearLayout.LayoutParams(0, 1, (max - r.seconds).toFloat()))
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
            row.addView(secs.apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(56), WRAP))
            col.addView(row); Triple(r, label, fill)
        }
        col.addView(kit.text(t(b.caption), 12.5f, kit.mute).apply { setLineSpacing(0f, 1.15f); setPadding(0, dp(6), 0, 0); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO })
        refreshers += {
            val v = host.read(b.setting)
            parts.forEach { (r, label, fill) -> val on = r.value == v; label.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL); fill.background = kit.shape(if (on) kit.accent else (kit.mute and 0x00FFFFFF) or 0x66000000, dp(5)) }
        }
        return col
    }

    private fun flow(b: GuideBlock.Flow) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; background = kit.shape(kit.surfacePill, dp(18)); setPadding(dp(14), dp(4), dp(14), dp(4))
        b.steps.forEachIndexed { i, s ->
            if (i > 0) addView(kit.hairline())
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12), 0, dp(12)); isScreenReaderFocusable = true; contentDescription = "${i + 1}. ${t(s)}"
                addView(kit.text("${i + 1}", 13f, kit.accent, true).apply { gravity = Gravity.CENTER; background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(kit.accentSoft) }; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(12) })
                addView(kit.text(t(s), 14.5f, kit.ink).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LinearLayout.LayoutParams(0, WRAP, 1f))
            })
        }
    }

    private fun actionRow(b: GuideBlock.ActionRow): View {
        val card = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; background = kit.shape(kit.surfacePill, dp(18)); setPadding(dp(16), dp(14), dp(16), dp(16)) }
        card.addView(kit.text(t(b.title), 15f, kit.ink, true))
        card.addView(kit.text(t(b.before), 13f, kit.mute).apply { setLineSpacing(0f, 1.15f); setPadding(0, dp(4), 0, dp(12)) })
        val result = if (b.action == GuideAction.DEFAULT_BROWSER) defaultResult else importResult
        val held = b.action == GuideAction.DEFAULT_BROWSER && env.roleHeld
        if (!held) card.addView(softButton(if (b.action == GuideAction.IMPORT_BOOKMARKS && importResult != null) t(GuideText.IMPORT_AGAIN) else t(b.button), null, "act:${b.action.name}") { act(b.action) }, LinearLayout.LayoutParams(WRAP, WRAP))
        if (result != null) card.addView(kit.text(result, 13.5f, kit.ink).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE; setLineSpacing(0f, 1.15f); setPadding(0, dp(if (held) 0 else 12), 0, 0) })
        return card
    }

    private fun act(action: GuideAction) = when (action) {
        // Only this tap asks. Whatever the answer, the guide does not ask again by itself.
        GuideAction.DEFAULT_BROWSER -> { askedDefault = true; host.requestBrowserRole { held -> defaultResult = if (held) t(GuideText.DEFAULT_YES) else t(GuideText.DEFAULT_NO); if (isOpen) { recompute(); render(0, focusTitle = false) } } }
        GuideAction.IMPORT_BOOKMARKS -> host.importBookmarks { r ->
            importResult = when (r) {
                BookmarkImporter.Result.Cancelled -> importResult
                BookmarkImporter.Result.Unreadable -> t(GuideText.IMPORT_UNREADABLE)
                BookmarkImporter.Result.Empty -> t(GuideText.IMPORT_EMPTY)
                is BookmarkImporter.Result.Done -> context.importDone(r.added, r.total, r.noRoom)
            }
            if (isOpen) render(0, focusTitle = false)
        }
        GuideAction.ABOUT -> { close(); host.openAbout() }
    }

    private fun setPeek(on: Boolean) {
        if (on == peekOpen) return
        peekOpen = on; peekLive = host.peekShield(on && sideForm) && on
    }

    /** "Show me the shield": the real button gets a ring when it is on screen beside the panel; otherwise a picture of the address bar. */
    private fun peek(b: GuideBlock.Peek): View {
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(softButton(t(if (peekOpen) b.hide else b.show), "shield", "peek") { setPeek(!peekOpen); render(0, focusTitle = false) }, LinearLayout.LayoutParams(WRAP, WRAP))
        if (peekOpen) {
            if (!peekLive) col.addView(ArtView(context, GuideArt(GuideArt.Kind.SHIELD, kit, rtl), GuideArt.Kind.SHIELD.aspect, dp(64)).apply { contentDescription = t(GuideText.SHIELDS_PEEK_A11Y) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
            col.addView(kit.text(t(if (peekLive) b.live else b.picture), 14f, kit.ink).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE; setLineSpacing(0f, 1.15f); setPadding(dp(2), dp(10), dp(2), 0) })
        }
        return col
    }

    private fun switches(b: GuideBlock.Switches): View {
        val card = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; background = kit.shape(kit.surfacePill, dp(18)); setPadding(dp(4), dp(4), dp(4), dp(4)) }
        b.rows.forEachIndexed { i, r ->
            if (i > 0) card.addView(kit.hairline())
            val usage = r.toggle == GuideToggle.USAGE
            card.addView(kit.toggleRow(t(r.title), t(r.line), if (usage) host.usageOn else r.toggle !in switchedOff, { on ->
                if (usage) host.usageOn = on else if (on) switchedOff.remove(r.toggle) else switchedOff.add(r.toggle)
            }).apply { tag = "switch:${r.toggle.name}" })
            if (usage) card.addView(textButton(t(GuideText.DONE_USAGE_SEE), kit.accent, null, "usageSee") { host.showUsageCounts() }, LinearLayout.LayoutParams(WRAP, WRAP))
        }
        return card
    }

    /** What is set now, read from the stores, and where each can be changed later. */
    private fun summary(): View {
        val card = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; background = kit.shape(kit.surfacePill, dp(18)); setPadding(dp(16), dp(4), dp(16), dp(4)) }
        SetupGuide.summary(env, host::read).forEachIndexed { i, r ->
            if (i > 0) card.addView(kit.hairline())
            card.addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, dp(10)); isScreenReaderFocusable = true; contentDescription = context.getString(R.string.guide_summary_a11y, t(r.label), t(r.value), t(r.where))
                val left = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
                left.addView(kit.text(t(r.label), 14f, kit.ink)); left.addView(kit.text(t(r.where), 12f, kit.mute))
                addView(left, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(12) })
                addView(kit.text(t(r.value), 14.5f, kit.ink, true).apply { gravity = Gravity.END; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LinearLayout.LayoutParams(WRAP, WRAP))
            })
        }
        return card
    }

    private fun link(b: GuideBlock.Link) = FlowRow(context).apply {
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(48)
            addView(kit.icon("heart", kit.heart, 16), LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(8) })
            addView(kit.text(t(b.text), 13f, kit.mute))
        })
        addView(textButton(t(b.label), kit.accent, null, "link:${b.action.name}") { act(b.action) })
    }

    private companion object { const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT; const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT }
}

/** Draws one [GuideArt] picture at its own proportions, as wide as it is given and never taller than [maxHeightPx]. Decoration: the screen reader skips it unless it is given a description. */
class ArtView(context: Context, private val art: Drawable, private val aspect: Float, private val maxHeightPx: Int) : View(context) {
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO }
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        setMeasuredDimension(w, minOf((w / aspect).toInt(), maxHeightPx))
    }
    override fun onDraw(c: Canvas) {
        val h = height; val w = minOf(width, (h * aspect).toInt()); val l = (width - w) / 2
        art.setBounds(l, 0, l + w, h); art.draw(c)
    }
}

/**
 * A row that wraps: children sit one after another from the start edge and move to a new line when the line is full, so three buttons
 * at 200 % font size are never cut off. [endChild] is pushed to the end edge of its line (the main button).
 */
class FlowRow(context: Context) : ViewGroup(context) {
    var endChild: View? = null
    private val gap = context.dpPx(8)
    private val lines = ArrayList<List<View>>()
    private val lineHeights = ArrayList<Int>()

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val avail = MeasureSpec.getSize(wSpec) - paddingLeft - paddingRight
        lines.clear(); lineHeights.clear()
        var line = ArrayList<View>(); var used = 0; var lineH = 0; var total = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i); if (v.visibility == GONE) continue
            v.measure(MeasureSpec.makeMeasureSpec(avail.coerceAtLeast(0), MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            val need = v.measuredWidth + if (line.isEmpty()) 0 else gap
            if (line.isNotEmpty() && used + need > avail) { lines += line; lineHeights += lineH; total += lineH + gap; line = ArrayList(); used = 0; lineH = 0 }
            used += v.measuredWidth + if (line.isEmpty()) 0 else gap
            line += v; lineH = maxOf(lineH, v.measuredHeight)
        }
        if (line.isNotEmpty()) { lines += line; lineHeights += lineH; total += lineH }
        setMeasuredDimension(MeasureSpec.getSize(wSpec), total + paddingTop + paddingBottom)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val w = r - l
        var y = paddingTop
        lines.forEachIndexed { i, line ->
            val h = lineHeights[i]; var x = paddingLeft
            line.forEach { v ->
                // the end child goes to the far edge of its line; everything is mirrored in a right-to-left layout
                val left = if (v === endChild) w - paddingRight - v.measuredWidth else x
                val top = y + (h - v.measuredHeight) / 2
                val ll = if (rtl) w - left - v.measuredWidth else left
                v.layout(ll, top, ll + v.measuredWidth, top + v.measuredHeight)
                x += v.measuredWidth + gap
            }
            y += h + gap
        }
    }
}
