package io.github.mackweb.browser.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils

/**
 * The shared pieces of the private-tab screens: the private area, its lock screen, settings and dialogs, on every window size.
 * Everything is coloured and shaped by [Kit], so the four layouts and Light / Dark need nothing here. Build a new one from
 * `theme.kit` on each render; never keep one across a theme change.
 */
class PrivateUi(val context: Context, val kit: Kit) {
    /** COMPACT: phone upright. SHORT: any window under 480 dp high (phone on its side). MEDIUM: tablet upright. EXPANDED: tablet on its side, desktop, external display. */
    enum class Size { COMPACT, SHORT, MEDIUM, EXPANDED }

    val size: Size
        get() = context.resources.configuration.let {
            when {
                it.screenHeightDp < 480 -> Size.SHORT
                it.screenWidthDp < 600 -> Size.COMPACT
                it.screenWidthDp < 840 -> Size.MEDIUM
                else -> Size.EXPANDED
            }
        }
    private val largeText: Boolean get() = context.resources.configuration.fontScale >= 1.3f

    // ---- tokens ----

    fun dp(v: Int) = kit.dp(v)
    /** Smallest touch target. */
    val touch get() = dp(48)
    /** Outer margin of a private screen. */
    val gutter get() = dp(if (size == Size.COMPACT || size == Size.SHORT) 12 else 24)
    val gap get() = dp(if (size == Size.SHORT) 6 else 8)
    /** Pills on the rounded layouts, square on the square one. */
    val buttonRadius get() = minOf(kit.radius * 2, dp(24))
    val cardRadius get() = kit.popRadius

    /** Private tab surfaces are dark in Light and in Dark: the same tone as the tab strip over a private page. */
    val surface get() = kit.style.privateStripBg
    val onSurface: Int = 0xFFF1F2F8.toInt()
    val onSurfaceMute get() = kit.style.privateTabText
    val surfaceLine: Int = 0x3DFFFFFF
    /** The accent, lightened until it reads on [surface]. */
    val surfaceAccent: Int get() = if (ColorUtils.calculateContrast(kit.accent, surface) >= 4.5) kit.accent else ColorUtils.blendARGB(kit.accent, Color.WHITE, .55f)

    /** Cards per row for [widthPx] of room: 2 on a phone, up to 6 on a wide screen, 1 when large text would cut every title. */
    fun columns(widthPx: Int): Int = if (largeText && widthPx < dp(480)) 1 else (widthPx / dp(if (size == Size.EXPANDED) 210 else 170)).coerceIn(2, 6)

    /** The background of a private tab card or row. [selected]: the tab in use. */
    fun cardBackground(selected: Boolean) = kit.ripple(GradientDrawable().apply {
        cornerRadius = cardRadius.toFloat(); setColor(surface); setStroke(if (selected) dp(2) else dp(1), if (selected) surfaceAccent else surfaceLine)
    }, cardRadius)

    // ---- pieces ----

    /** A round tinted emblem with an icon in it. Decoration only: TalkBack skips it. */
    fun emblem(icon: String = "private", sizeDp: Int = 56): View = kit.icon(icon, kit.accent, sizeDp).apply {
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        val p = dp(sizeDp / 4); setPadding(p, p, p, p)
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(kit.accentSoft) }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** The state of the private area, said in words and a colour (never colour alone). */
    enum class Status(@androidx.annotation.StringRes val label: Int, val icon: String) {
        UNLOCKED(R.string.status_unlocked, "check"), LOCKED(R.string.status_locked, "lock"), OFF(R.string.status_off, "info")
    }

    fun statusOf(on: Boolean, locked: Boolean) = if (!on) Status.OFF else if (locked) Status.LOCKED else Status.UNLOCKED

    fun statusChip(status: Status): TextView {
        val color = when (status) { Status.UNLOCKED -> kit.ok; Status.LOCKED -> kit.accent; Status.OFF -> kit.warn }
        return kit.text(context.getString(status.label), 12f, kit.ink, true, 1).apply {
            gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(dp(10), dp(4), dp(12), dp(4)); minHeight = dp(28)
            background = kit.shape((color and 0x00FFFFFF) or 0x24000000, buttonRadius, color, dp(1))
            setCompoundDrawablesRelative(Icons.get(status.icon, color).apply { setBounds(0, 0, dp(14), dp(14)) }, null, null, null)
            compoundDrawablePadding = dp(6)
            contentDescription = context.getString(R.string.private_status, context.getString(status.label))
        }
    }

    /** Emblem, heading, a line under it and the state. On a short window the emblem is left out to keep the tabs in sight. */
    fun header(title: String, sub: String?, status: Status? = null): View = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(4), dp(4), gap)
        if (size != Size.SHORT) addView(emblem("private", 44), LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) })
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(kit.text(title, if (size == Size.SHORT) 17f else 20f, kit.ink, true, 1).apply { isAccessibilityHeading = true })
        if (!sub.isNullOrEmpty()) col.addView(kit.text(sub, 12.5f, kit.mute, false, 2))
        addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (status != null) addView(statusChip(status), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = gap })
    }

    enum class Tone { PRIMARY, TONAL, TEXT, DANGER }

    /** A 48 dp button with an optional leading icon. The label wraps to two lines instead of being cut. */
    fun button(label: String, icon: String? = null, tone: Tone = Tone.TONAL, onClick: () -> Unit): TextView = TextView(context).apply {
        text = label; textSize = 14f; gravity = Gravity.CENTER; maxLines = 2; minHeight = touch; minimumHeight = touch; minWidth = touch
        setTypeface(typeface, Typeface.BOLD); setPadding(dp(16), dp(6), dp(16), dp(6))
        val fg = when (tone) { Tone.PRIMARY -> kit.style.onAccent; Tone.DANGER -> kit.danger; Tone.TEXT -> kit.accent; Tone.TONAL -> kit.ink }
        setTextColor(fg)
        val fill = when (tone) {
            Tone.PRIMARY -> kit.shape(kit.accent, buttonRadius)
            Tone.TONAL -> kit.shape(kit.surfacePill, buttonRadius)
            Tone.DANGER -> kit.shape(Color.TRANSPARENT, buttonRadius, kit.danger, dp(1))
            Tone.TEXT -> null
        }
        background = kit.ripple(fill, buttonRadius)
        if (icon != null) {
            // Beside a centred label: the icon goes inside the text, so it does not drift to the edge of a wide button.
            val d = Icons.get(icon, fg).apply { setBounds(0, 0, dp(18), dp(18)) }
            text = android.text.SpannableStringBuilder("  ").append(label).apply { setSpan(android.text.style.ImageSpan(d, android.text.style.ImageSpan.ALIGN_CENTER), 0, 1, 0) }
            contentDescription = label
        }
        isClickable = true; isFocusable = true; setOnClickListener { onClick() }
    }

    /** Buttons side by side in equal columns, wrapping to more rows when the window or the text size leaves no room. */
    fun actionFlow(): PrivateFlow = PrivateFlow(context, gap, dp(140))

    /** Icon, title and the current value, at least 56 dp high. Read as "title, value". */
    fun settingRow(icon: String, title: String, value: String?, danger: Boolean = false, onClick: () -> Unit): View = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(56); setPadding(dp(12), dp(8), dp(12), dp(8))
        addView(kit.icon(icon, if (danger) kit.danger else kit.mute, 22), LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(14) })
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(kit.text(title, 15f, if (danger) kit.danger else kit.ink))
        if (value != null) col.addView(kit.text(value, 13f, kit.mute))
        addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (!danger) addView(kit.icon("chevron", kit.faint, 18), LinearLayout.LayoutParams(dp(18), dp(18)))
        contentDescription = if (value == null) title else "$title, $value"
        background = kit.ripple(null); isClickable = true; isFocusable = true; setOnClickListener { onClick() }
    }

    /** A card of rows with hairlines between them. */
    fun group(rows: List<View>): LinearLayout = kit.card().apply {
        rows.forEachIndexed { i, r -> if (i > 0) addView(kit.hairline(48)); addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
    }

    /**
     * Pick-one cards, each a title with its explanation. [selected] -1: nothing is chosen for the user. A tap marks the card and calls
     * [onPick]. TalkBack reads them as radio buttons.
     */
    fun optionCards(options: List<Pair<String, String>>, selected: Int, onPick: (Int) -> Unit): LinearLayout {
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        var chosen = selected
        val paints = ArrayList<() -> Unit>()
        options.forEachIndexed { i, (title, note) ->
            val dot = android.widget.ImageView(context)
            val card = object : LinearLayout(context) {
                override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(info)
                    info.className = android.widget.RadioButton::class.java.name; info.isCheckable = true; info.isChecked = chosen == i
                }
            }
            card.gravity = Gravity.CENTER_VERTICAL; card.minimumHeight = dp(56); card.setPaddingRelative(dp(14), dp(10), dp(12), dp(10))
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            col.addView(kit.text(title, 14.5f, kit.ink, true))
            if (note.isNotEmpty()) col.addView(kit.text(note, 12.5f, kit.mute).apply { setPadding(0, dp(2), 0, 0) })
            card.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(dot, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(10) })
            card.contentDescription = if (note.isEmpty()) title else "$title. $note"
            card.isClickable = true; card.isFocusable = true
            card.setOnClickListener { chosen = i; paints.forEach { it() }; onPick(i) }
            paints += {
                val on = chosen == i
                card.background = kit.ripple(kit.shape(if (on) kit.accentSoft else kit.surfaceCard, cardRadius, if (on) kit.accent else kit.line, if (on) dp(2) else dp(1)), cardRadius)
                dot.setImageDrawable(if (on) Icons.get("check", kit.accent) else null)
            }
            box.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { if (i > 0) topMargin = gap })
        }
        paints.forEach { it() }
        return box
    }

    /** Emblem, title, one or two lines, and the way forward. */
    fun emptyState(title: String, body: String, action: View? = null): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        val v = dp(if (size == Size.SHORT) 12 else 48)
        setPadding(dp(24), v, dp(24), v)
        if (size != Size.SHORT) addView(emblem("private", 72), LinearLayout.LayoutParams(dp(72), dp(72)).apply { bottomMargin = dp(16) })
        addView(kit.text(title, 18f, kit.ink, true).apply { gravity = Gravity.CENTER; isAccessibilityHeading = true })
        addView(kit.text(body, 14f, kit.mute).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0); maxWidth = dp(360) })
        if (action != null) addView(action, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })
    }

    /** [content] centred and never wider than [maxDp]. */
    fun column(content: View, maxDp: Int = 480): View = object : android.widget.FrameLayout(context) {
        override fun onMeasure(w: Int, h: Int) {
            val width = MeasureSpec.getSize(w)
            val pad = ((width - dp(maxDp)) / 2).coerceAtLeast(gutter)
            if (paddingLeft != pad) setPadding(pad, paddingTop, pad, paddingBottom)
            super.onMeasure(w, h)
        }
    }.apply { addView(content, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)) }

    /**
     * The private settings container: a bottom sheet on an upright phone, a centred card elsewhere. Title and state stay on top,
     * [content] scrolls, the buttons stay at the bottom. Every button closes it first. The caller shows nothing else: it is shown here.
     */
    fun panel(title: String, status: Status?, content: View, buttons: List<StyledDialog.Btn>): Dialog {
        val sheet = size == Size.COMPACT
        val dialog = Dialog(context).apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(12))
            background = GradientDrawable().apply {
                setColor(kit.surfacePopover); setStroke(dp(1), kit.line)
                val r = cardRadius.toFloat(); val b = if (sheet) 0f else r
                cornerRadii = floatArrayOf(r, r, r, r, b, b, b, b)
            }
        }
        box.addView(header(title, null, status))
        box.addView(ScrollView(context).apply { addView(content) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val flow = actionFlow()
        buttons.forEach { b ->
            val tone = when (b.kind) { StyledDialog.Btn.Kind.PRIMARY -> Tone.PRIMARY; StyledDialog.Btn.Kind.DANGER -> Tone.DANGER; StyledDialog.Btn.Kind.PLAIN -> Tone.TONAL }
            flow.addView(button(b.label, null, tone) { dialog.dismiss(); b.action() })
        }
        box.addView(flow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        // The weighted scroll view needs a bounded height: as tall as its content, never taller than the window allows.
        val capped = object : android.widget.FrameLayout(context) {
            override fun onMeasure(w: Int, h: Int) {
                val max = (resources.displayMetrics.heightPixels * if (size == Size.SHORT) .96f else .86f).toInt()
                box.measure(w, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(minOf(box.measuredHeight, max), MeasureSpec.EXACTLY))
            }
        }
        capped.addView(box, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dialog.setContentView(capped)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val screen = context.resources.displayMetrics.widthPixels
            setLayout(if (sheet) screen else minOf(screen - dp(32), dp(if (size == Size.SHORT) 560 else 480)), WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(if (sheet) Gravity.BOTTOM else Gravity.CENTER); setDimAmount(.45f)
        }
        dialog.show()
        return dialog
    }
}

/** Equal columns that wrap: as many per row as fit at [minCell] wide (fewer when a child needs more). The last row shares the full width. */
class PrivateFlow(context: Context, private val gap: Int, private val minCell: Int) : ViewGroup(context) {
    private var perRow = 1
    private val rows = ArrayList<Int>() // height of each

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w) - paddingLeft - paddingRight
        val kids = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != GONE }
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        var need = minCell
        kids.forEach { it.measure(free, free); need = maxOf(need, it.measuredWidth) }
        perRow = ((width + gap) / (need + gap)).coerceIn(1, maxOf(1, kids.size))
        rows.clear()
        kids.chunked(perRow).forEach { row ->
            val cell = (width - gap * (row.size - 1)) / row.size
            var tall = 0
            row.forEach { it.measure(MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY), free); tall = maxOf(tall, it.measuredHeight) }
            row.forEach { it.measure(MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(tall, MeasureSpec.EXACTLY)) }
            rows += tall
        }
        val total = rows.sum() + gap * maxOf(0, rows.size - 1) + paddingTop + paddingBottom
        setMeasuredDimension(MeasureSpec.getSize(w), resolveSize(total, h))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val kids = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != GONE }
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        var y = paddingTop
        kids.chunked(perRow).forEachIndexed { i, row ->
            var x = paddingLeft
            row.forEach { c ->
                val left = if (rtl) r - l - x - c.measuredWidth else x
                c.layout(left, y, left + c.measuredWidth, y + c.measuredHeight)
                x += c.measuredWidth + gap
            }
            y += rows.getOrElse(i) { 0 } + gap
        }
    }
}
