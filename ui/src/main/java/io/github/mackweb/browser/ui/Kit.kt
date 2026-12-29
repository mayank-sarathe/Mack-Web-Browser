package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.Contrast
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.view.inputmethod.EditorInfo

/**
 * MackDex's design language in one place: spacing, type scale, hairlines, rows, segmented controls, switches.
 * Every new surface (sidebar, menu, settings, profile card, developer tools, task manager) is built from this, so the four
 * layout styles only differ through [ChromeStyle] (accent, corner radius, hairline colour).
 */
class Kit(val context: Context, val style: ChromeStyle) {
    private val kind get() = style.kind
    val dark get() = style.dark

    // ---- MackDex design tokens: layered surfaces, text, hairlines. All of them come from [ChromeStyle], so Light/Dark/System is one switch. ----
    val ink = style.ink
    val mute = style.mute
    val faint = style.faint
    /** Page behind everything (settings body, sidebar). */
    val surfaceCanvas = style.canvas
    /** Toolbar, rail and panel headers. */
    val surfaceChrome = style.toolbarBg
    /** Cards and rows that sit on the canvas. */
    val surfaceCard = style.card
    /** Popovers float above everything: one step lighter than a card in dark mode, a faint tint in Windows 11 (Mica-like). */
    val surfacePopover = style.popover
    /** Chips, segmented tracks, search fields. */
    val surfacePill = style.pill
    val surfaceHover get() = (style.accent and 0x00FFFFFF) or 0x14000000
    val surface get() = surfaceCard
    val canvas get() = surfaceCanvas
    /** 1 dp hairline: ink at 12 % (20 % in Light on Windows 10, where the structure is drawn with lines; a little stronger in Dark). */
    val line = (ink and 0x00FFFFFF) or (if (kind == LayoutStyle.WIN10) 0x40000000 else if (dark) 0x2B000000 else 0x1F000000)
    val accent get() = style.accent
    val accentSoft get() = (style.accent and 0x00FFFFFF) or (if (dark) 0x33000000 else 0x1F000000)
    private fun readable(hex: String) = Contrast.readable(Color.parseColor(hex), listOf(style.canvas, style.card, style.popover))
    val danger = readable(if (dark) "#FFFF7B72" else "#FFC5382F")
    /** Status colours: a secure connection, and a warning. Tuned per theme so both stay readable. */
    val ok = readable(if (dark) "#FF4CC38A" else "#FF1E8E3E")
    val warn = readable(if (dark) "#FFFFB454" else "#FFC26A00")
    /** The heart in the toolbar and the Support page. */
    val heart = readable(if (dark) "#FFFF7A85" else "#FFE5484D")
    /** Dimmed backdrop behind full-screen panels. */
    val scrim = 0x80000000.toInt()
    /** Cards and rows: macOS rounded, Windows 11 medium, Windows 10 nearly square, ChromeOS generous. */
    val radius get() = dp(style.cardRadiusDp)
    /** Popover and dialog corner radius. */
    val popRadius get() = dp(style.popRadiusDp)
    /** Standard interactive row height: 44 dp pointer, same for touch. */
    val rowH get() = dp(44)

    /** Tabular figures so counters and coordinates do not jitter. */
    fun <T : TextView> tnum(t: T): T { t.fontFeatureSettings = "tnum"; return t }

    /** Popover enter: 140 ms fade plus a small scale from the edge it opens from. */
    fun animateIn(v: View, fromTop: Boolean = true) {
        v.alpha = 0f; v.scaleX = .96f; v.scaleY = .96f
        v.post { v.pivotX = v.width * .85f; v.pivotY = if (fromTop) 0f else v.height.toFloat(); v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(140).setInterpolator(android.view.animation.DecelerateInterpolator()).start() }
    }

    /** Elevated popover surface. */
    fun popover(): android.graphics.drawable.GradientDrawable = shape(surfacePopover, popRadius, line)

    fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()

    fun shape(fill: Int, radiusPx: Int = radius, stroke: Int = 0, strokeW: Int = 1) = GradientDrawable().apply {
        cornerRadius = radiusPx.toFloat(); setColor(fill); if (stroke != 0) setStroke(strokeW, stroke)
    }

    /** Hover / press / keyboard-focus feedback over [content]. */
    fun ripple(content: Drawable?, radiusPx: Int = radius): Drawable =
        RippleDrawable(ColorStateList.valueOf((style.accent and 0x00FFFFFF) or 0x26000000), content, shape(Color.WHITE, radiusPx))

    fun text(t: CharSequence, sp: Float = 14f, color: Int = ink, bold: Boolean = false, lines: Int = 0) = TextView(context).apply {
        text = t; textSize = sp; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        if (lines > 0) { maxLines = lines; ellipsize = TextUtils.TruncateAt.END }
    }

    fun icon(name: String, color: Int = ink, sizeDp: Int = 20) = ImageView(context).apply {
        setImageDrawable(Icons.get(name, color)); layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    fun card(pad: Int = 0): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; background = shape(surfaceCard, radius, line); setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
        clipToOutline = true
    }

    fun hairline(inset: Int = 0) = View(context).apply {
        setBackgroundColor(line); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { marginStart = dp(inset) }
    }

    fun section(label: String) = text(label.uppercase(), 11f, faint, true).apply { letterSpacing = .08f; setPadding(dp(4), dp(18), dp(4), dp(8)); isAccessibilityHeading = true }

    fun letterBadge(host: String, sizeDp: Int = 28): View {
        val colors = intArrayOf(0xFF2F6BFF.toInt(), 0xFF8B5CF6.toInt(), 0xFFE0561F.toInt(), 0xFF0E9AA7.toInt(), 0xFFC2417A.toInt(), 0xFF5B8A1D.toInt())
        val c = colors[(host.hashCode() and 0x7fffffff) % colors.size]
        return TextView(context).apply {
            text = host.removePrefix("www.").take(1).uppercase().ifEmpty { "?" }; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            textSize = sizeDp * 0.42f; setTypeface(typeface, Typeface.BOLD)
            background = shape(c, dp((sizeDp * 0.28f).toInt()))
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO // the name beside it says the site
        }
    }

    /** The site's real icon (cached, fetched in the background); a coloured letter only while there is none. */
    fun siteIcon(host: String, sizeDp: Int = 28, plate: Boolean = false): View {
        val h = host.removePrefix("www.")
        val colors = intArrayOf(0xFF2F6BFF.toInt(), 0xFF8B5CF6.toInt(), 0xFFE0561F.toInt(), 0xFF0E9AA7.toInt(), 0xFFC2417A.toInt(), 0xFF5B8A1D.toInt())
        val letter = LetterDrawable(h.take(1).uppercase().ifEmpty { "?" }, colors[(h.hashCode() and 0x7fffffff) % colors.size])
        return ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER; layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)); contentDescription = h
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO // the row, tile or heading it sits in says the site
            if (plate) { setPadding(dp(sizeDp / 8), dp(sizeDp / 8), dp(sizeDp / 8), dp(sizeDp / 8)); background = shape(0xFFFFFFFF.toInt(), dp((sizeDp * 0.28f).toInt())) }
            FaviconStore.shared?.bind(this, h, letter) ?: setImageDrawable(letter)
        }
    }

    /** The engine's logo as a drawable (bundled mark, or the cached site icon for a custom engine); null while a custom engine has none yet. */
    fun engineDrawable(e: io.github.mackweb.browser.engine.SearchEngine): Drawable? {
        BrandIcons.engine(context, e)?.let { return it }
        val host = Regex("^https?://([^/?#:]+)").find(e.template)?.groupValues?.get(1).orEmpty().removePrefix("www.")
        val store = FaviconStore.shared ?: return null
        store.request(host)
        return store.bitmap(host)?.let { android.graphics.drawable.BitmapDrawable(context.resources, it) }
    }

    /** A search engine's logo: the bundled brand mark for built-in engines, the site's icon for custom ones. */
    fun engineIcon(e: io.github.mackweb.browser.engine.SearchEngine, sizeDp: Int = 28): View {
        BrandIcons.engine(context, e)?.let { d -> return ImageView(context).apply { setImageDrawable(d); layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)); contentDescription = e.name } }
        val host = Regex("^https?://([^/?#:]+)").find(e.template)?.groupValues?.get(1).orEmpty().ifEmpty { e.name }
        return siteIcon(host, sizeDp)
    }

    /** Leading visual + title + subtitle + optional trailing view; the whole row is the tap target. */
    fun row(lead: View?, title: String, sub: String? = null, trailing: View? = null, onClick: (() -> Unit)? = null): LinearLayout =
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(dp(12), dp(10), dp(8), dp(10)); minimumHeight = dp(52)
            if (lead != null) addView(lead, LinearLayout.LayoutParams(lead.layoutParams?.width ?: dp(24), lead.layoutParams?.height ?: dp(24)).apply { marginEnd = dp(12) })
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            col.addView(text(title, 14f, ink, false, 1))
            if (!sub.isNullOrEmpty()) col.addView(text(sub, 12f, mute, false, 1))
            addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (trailing != null) addView(trailing, LinearLayout.LayoutParams(trailing.layoutParams?.width ?: ViewGroup.LayoutParams.WRAP_CONTENT, trailing.layoutParams?.height ?: ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
            if (onClick != null) { background = ripple(null); isClickable = true; isFocusable = true; setOnClickListener { onClick() }; announceAs() }
        }

    fun toggleRow(title: String, sub: String?, on: Boolean, onChange: (Boolean) -> Unit, lead: View? = null): LinearLayout {
        val sw = Switch(context).apply {
            isChecked = on; setOnCheckedChangeListener { _, v -> onChange(v) }
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(accent, faint))
            trackTintList = ColorStateList(states, intArrayOf((accent and 0x00FFFFFF) or 0x66000000, surfacePill))
        }
        sw.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO // the row is the switch: one stop, with the name and the state
        sw.isFocusable = false
        return row(lead, title, sub, sw) { sw.toggle() }.also {
            unclamp(it, sub)
            it.announceAs(Switch::class.java, checked = { sw.isChecked })
        }
    }

    /** A switch whose description has to be read in full wraps instead of ending in "…". */
    private fun unclamp(row: ViewGroup, sub: String?) {
        val col = (0 until row.childCount).map { row.getChildAt(it) }.filterIsInstance<LinearLayout>().firstOrNull() ?: return
        (0 until col.childCount).map { col.getChildAt(it) }.filterIsInstance<TextView>().filter { it.text == sub }
            .forEach { it.maxLines = Int.MAX_VALUE; it.ellipsize = null }
    }

    fun smallButton(label: String, primary: Boolean = false, danger: Boolean = false, onClick: () -> Unit) = TextView(context).apply {
        text = label; textSize = 13f; gravity = Gravity.CENTER; minHeight = dp(48); minimumHeight = dp(48); minWidth = dp(48); minimumWidth = dp(48)
        setTypeface(typeface, Typeface.BOLD)
        val fg = when { primary -> style.onAccent; danger -> this@Kit.danger; else -> accent }
        setTextColor(fg)
        // 48 dp to touch, drawn 34 dp high.
        insetBackground(ripple(if (primary) shape(accent, radius) else shape(Color.TRANSPARENT, radius, if (danger) this@Kit.danger else line), radius), dp(7))
        setPadding(dp(14), 0, dp(14), 0)
        isClickable = true; isFocusable = true; setOnClickListener { onClick() }; announceAs()
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    /** Equal-width segments, one selected. Used for Standard / Strict / Off and the layout pickers. */
    fun segmented(options: List<String>, selected: Int, onPick: (Int) -> Unit): LinearLayout {
        // Each segment is 48 dp to touch; the track and the picked segment are drawn lower, as before.
        val box = LinearLayout(context).apply { insetBackground(shape(surfacePill, radius), dp(3)); setPadding(dp(3), 0, dp(3), 0) }
        val cells = ArrayList<TextView>()
        fun paint(sel: Int) = cells.forEachIndexed { i, t ->
            val on = i == sel
            t.insetBackground(if (on) shape(surfaceCard, (radius * .8f).toInt(), line) else null, dp(6))
            t.elevation = if (on) dp(1).toFloat() else 0f
            t.setTextColor(if (on) accent else mute); t.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
        }
        options.forEachIndexed { i, o ->
            val t = TextView(context).apply {
                text = o; gravity = Gravity.CENTER; textSize = 13f; setPadding(dp(6), 0, dp(6), 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                minHeight = dp(48); minimumHeight = dp(48)
                isClickable = true; isFocusable = true
            }
            cells += t; box.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        var picked = selected
        cells.forEachIndexed { i, t ->
            t.announceAs(selected = { i == picked })
            t.setOnClickListener { picked = i; paint(i); onPick(i) }
        }
        paint(selected)
        return box
    }

    fun searchField(hint: String, onChange: (String) -> Unit) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; insetBackground(shape(surfacePill, radius), dp(4)); setPadding(dp(10), 0, dp(10), 0)
        addView(icon("search", mute, 18), LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
        addView(EditText(context).apply {
            this.hint = hint; textSize = 14f; setSingleLine(); background = null; setTextColor(ink); setHintTextColor(faint)
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { onChange(s?.toString().orEmpty()) }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
    }

    fun empty(iconName: String, title: String, body: String) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(24), dp(40), dp(24), dp(24))
        addView(icon(iconName, faint, 36), LinearLayout.LayoutParams(dp(36), dp(36)).apply { bottomMargin = dp(10) })
        addView(text(title, 15f, ink, true).apply { gravity = Gravity.CENTER })
        addView(text(body, 12.5f, mute).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, 0) })
    }

    fun avatar(name: String, color: Int, sizeDp: Int = 32) = TextView(context).apply {
        text = name.trim().take(1).uppercase().ifEmpty { "?" }; gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = sizeDp * .42f
        setTypeface(typeface, Typeface.BOLD); background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(monogramFill(color)) }
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }
}

/** A scroll container that never grows past [maxHeightPx], so tall popovers stay inside the visible window. */
class CappedScroll(context: Context) : android.widget.ScrollView(context) {
    var maxHeightPx = Int.MAX_VALUE
    init { isVerticalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER }
    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(minOf(maxHeightPx, View.MeasureSpec.getSize(h).takeIf { it > 0 } ?: Int.MAX_VALUE), View.MeasureSpec.AT_MOST))
    }
}

/** What a white initial is drawn on: the profile's colour, darkened where needed until the letter reaches 4.5:1. */
fun monogramFill(color: Int): Int = Contrast.readable(color, listOf(-1))

/** A circular avatar: the account photo when there is one, otherwise a gradient monogram. A ring marks a signed-in account. */
fun Kit.profileAvatar(name: String, color: Int, photo: java.io.File?, sizeDp: Int, ring: Int = 0): View {
    val bmp = photo?.takeIf { it.exists() && it.length() > 0 }?.let { try { android.graphics.BitmapFactory.decodeFile(it.path) } catch (_: Exception) { null } }
    val size = dp(sizeDp)
    val v = object : View(context) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val txt = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.WHITE; typeface = Typeface.DEFAULT_BOLD; textAlign = android.graphics.Paint.Align.CENTER }
        override fun onDraw(c: android.graphics.Canvas) {
            val w = width.toFloat(); val ringW = if (ring != 0) dp(2).toFloat() else 0f; val gap = if (ring != 0) dp(2).toFloat() else 0f
            val inset = ringW + gap; val r = w / 2f - inset
            if (ring != 0) { paint.shader = null; paint.style = android.graphics.Paint.Style.STROKE; paint.strokeWidth = ringW; paint.color = ring; c.drawCircle(w / 2, w / 2, w / 2 - ringW / 2, paint) }
            paint.style = android.graphics.Paint.Style.FILL
            if (bmp != null) {
                val sh = android.graphics.BitmapShader(bmp, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
                val m = android.graphics.Matrix(); val sc = (2 * r) / minOf(bmp.width, bmp.height); m.setScale(sc, sc); m.postTranslate(inset - (bmp.width * sc - 2 * r) / 2, inset - (bmp.height * sc - 2 * r) / 2)
                sh.setLocalMatrix(m); paint.shader = sh; c.drawCircle(w / 2, w / 2, r, paint)
            } else {
                val fill = monogramFill(color); val hsv = FloatArray(3); Color.colorToHSV(fill, hsv); hsv[2] *= .72f
                paint.shader = android.graphics.LinearGradient(inset, inset, w - inset, w - inset, fill, Color.HSVToColor(hsv), android.graphics.Shader.TileMode.CLAMP)
                c.drawCircle(w / 2, w / 2, r, paint)
                txt.textSize = r * 0.95f; c.drawText(name.trim().take(1).uppercase().ifEmpty { "?" }, w / 2, w / 2 - (txt.ascent() + txt.descent()) / 2, txt)
            }
        }
    }
    v.layoutParams = LinearLayout.LayoutParams(size, size)
    return v
}

/** Small rounded label such as `Google`, `Local`, `Pin`. */
fun Kit.badge(label: String, fg: Int = mute, bg: Int = surfacePill) = TextView(context).apply {
    text = label; textSize = 10.5f; setTextColor(fg); setTypeface(typeface, Typeface.BOLD); letterSpacing = .02f
    setPadding(dp(8), dp(2), dp(8), dp(2)); background = shape(bg, dp(20))
}

/** A styled modal card instead of a stock AlertDialog: title, body view, Cancel / OK. [onOk] returns false to keep the dialog open. */
fun Kit.sheet(title: String, body: View, ok: String = "OK", cancel: String? = context.getString(R.string.cancel), onOk: () -> Boolean): android.app.Dialog {
    val d = android.app.Dialog(context)
    d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
    val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(18), dp(20), dp(14)) }
    col.addView(text(title, 18f, ink, true).apply { setPadding(0, 0, 0, dp(12)); isAccessibilityHeading = true })
    col.addView(body)
    val foot = LinearLayout(context).apply { gravity = Gravity.END; setPadding(0, dp(16), 0, 0) }
    if (cancel != null) foot.addView(smallButton(cancel) { d.dismiss() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
    foot.addView(smallButton(ok, primary = true) { if (onOk()) d.dismiss() })
    col.addView(foot)
    d.setContentView(col)
    d.window?.apply { setBackgroundDrawable(popover()); setLayout(minOf(dp(400), (context.resources.displayMetrics.widthPixels * 0.92f).toInt()), ViewGroup.LayoutParams.WRAP_CONTENT); setDimAmount(.32f) }
    return d
}

/** A labelled text field for [sheet]. */
fun Kit.field(label: String, value: String = "", hint: String = ""): Pair<View, EditText> {
    val et = EditText(context).apply { id = View.generateViewId(); setText(value); this.hint = hint; textSize = 14f; setSingleLine(); setTextColor(ink); setHintTextColor(faint); setPadding(dp(12), 0, dp(12), 0)
        insetBackground(shape(surfacePill, radius), dp(2)); imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI; setSelectAllOnFocus(true) }
    val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(10)) }
    col.addView(text(label, 12f, mute, true).apply { setPaddingRelative(dp(2), 0, 0, dp(4)); labelFor = et.id })
    col.addView(et, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
    return col to et
}

/** A small name-entry card (new profile, rename). */
fun Kit.prompt(title: String, initial: String, ok: (String) -> Unit) {
    val (f, input) = field(context.getString(R.string.name), initial, context.getString(R.string.name))
    sheet(title, f, "OK") { ok(input.text.toString()); true }.show()
}
