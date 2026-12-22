package io.github.mackdex.browser.ui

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
    val ink = Color.parseColor("#FF1F2430")
    val mute = Color.parseColor("#FF667085")
    val faint = Color.parseColor("#FF98A0B3")
    val surface = Color.WHITE
    val canvas = Color.parseColor("#FFF5F7FB")
    val line get() = style.hairline
    val accent get() = style.accent
    val accentSoft get() = (style.accent and 0x00FFFFFF) or 0x1F000000
    val danger = Color.parseColor("#FFC5382F")
    val radius get() = dp(style.cardRadiusDp.toInt())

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
        orientation = LinearLayout.VERTICAL; background = shape(surface, radius, line); setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
        clipToOutline = true
    }

    fun hairline(inset: Int = 0) = View(context).apply {
        setBackgroundColor(line); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { marginStart = dp(inset) }
    }

    fun section(label: String) = text(label.uppercase(), 11f, faint, true).apply { letterSpacing = .08f; setPadding(dp(4), dp(18), dp(4), dp(8)) }

    fun letterBadge(host: String, sizeDp: Int = 28): View {
        val colors = intArrayOf(0xFF2F6BFF.toInt(), 0xFF8B5CF6.toInt(), 0xFFE0561F.toInt(), 0xFF0E9AA7.toInt(), 0xFFC2417A.toInt(), 0xFF5B8A1D.toInt())
        val c = colors[(host.hashCode() and 0x7fffffff) % colors.size]
        return TextView(context).apply {
            text = host.removePrefix("www.").take(1).uppercase().ifEmpty { "?" }; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            textSize = sizeDp * 0.42f; setTypeface(typeface, Typeface.BOLD)
            background = shape(c, dp((sizeDp * 0.28f).toInt()))
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        }
    }

    /** Leading visual + title + subtitle + optional trailing view; the whole row is the tap target. */
    fun row(lead: View?, title: String, sub: String? = null, trailing: View? = null, onClick: (() -> Unit)? = null): LinearLayout =
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(10), dp(8), dp(10)); minimumHeight = dp(52)
            if (lead != null) addView(lead, LinearLayout.LayoutParams(lead.layoutParams?.width ?: dp(24), lead.layoutParams?.height ?: dp(24)).apply { marginEnd = dp(12) })
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            col.addView(text(title, 14f, ink, false, 1))
            if (!sub.isNullOrEmpty()) col.addView(text(sub, 12f, mute, false, 1))
            addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (trailing != null) addView(trailing, LinearLayout.LayoutParams(trailing.layoutParams?.width ?: ViewGroup.LayoutParams.WRAP_CONTENT, trailing.layoutParams?.height ?: ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
            if (onClick != null) { background = ripple(null); isClickable = true; isFocusable = true; setOnClickListener { onClick() } }
        }

    fun toggleRow(title: String, sub: String?, on: Boolean, onChange: (Boolean) -> Unit, lead: View? = null): LinearLayout {
        val sw = Switch(context).apply {
            isChecked = on; setOnCheckedChangeListener { _, v -> onChange(v) }
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(accent, Color.parseColor("#FFB4BAC8")))
            trackTintList = ColorStateList(states, intArrayOf((accent and 0x00FFFFFF) or 0x66000000, Color.parseColor("#FFE1E4EC")))
        }
        return row(lead, title, sub, sw) { sw.toggle() }
    }

    fun smallButton(label: String, primary: Boolean = false, danger: Boolean = false, onClick: () -> Unit) = TextView(context).apply {
        text = label; textSize = 13f; gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0); minHeight = dp(34)
        setTypeface(typeface, Typeface.BOLD)
        val fg = when { primary -> Color.WHITE; danger -> this@Kit.danger; else -> accent }
        setTextColor(fg)
        background = ripple(if (primary) shape(accent, radius) else shape(Color.TRANSPARENT, radius, if (danger) this@Kit.danger else line), radius)
        isClickable = true; isFocusable = true; setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34))
    }

    /** Equal-width segments, one selected. Used for Standard / Strict / Off and the layout pickers. */
    fun segmented(options: List<String>, selected: Int, onPick: (Int) -> Unit): LinearLayout {
        val box = LinearLayout(context).apply { background = shape(Color.parseColor("#FFECEEF4"), radius); setPadding(dp(3), dp(3), dp(3), dp(3)) }
        val cells = ArrayList<TextView>()
        fun paint(sel: Int) = cells.forEachIndexed { i, t ->
            val on = i == sel
            t.background = if (on) shape(Color.WHITE, (radius * .8f).toInt(), line) else null
            t.elevation = if (on) dp(1).toFloat() else 0f
            t.setTextColor(if (on) accent else mute); t.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
        }
        options.forEachIndexed { i, o ->
            val t = TextView(context).apply {
                text = o; gravity = Gravity.CENTER; textSize = 13f; setPadding(dp(6), dp(9), dp(6), dp(9)); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                isClickable = true; isFocusable = true; setOnClickListener { paint(i); onPick(i) }
            }
            cells += t; box.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        paint(selected)
        return box
    }

    fun searchField(hint: String, onChange: (String) -> Unit) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; background = shape(Color.parseColor("#FFEEF1F6"), radius); setPadding(dp(10), 0, dp(10), 0)
        addView(icon("search", mute, 18), LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
        addView(EditText(context).apply {
            this.hint = hint; textSize = 14f; setSingleLine(); background = null; setTextColor(ink); setHintTextColor(faint)
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { onChange(s?.toString().orEmpty()) }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }, LinearLayout.LayoutParams(0, dp(40), 1f))
    }

    fun empty(iconName: String, title: String, body: String) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(24), dp(40), dp(24), dp(24))
        addView(icon(iconName, faint, 36), LinearLayout.LayoutParams(dp(36), dp(36)).apply { bottomMargin = dp(10) })
        addView(text(title, 15f, ink, true).apply { gravity = Gravity.CENTER })
        addView(text(body, 12.5f, mute).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, 0) })
    }

    fun avatar(name: String, color: Int, sizeDp: Int = 32) = TextView(context).apply {
        text = name.trim().take(1).uppercase().ifEmpty { "?" }; gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = sizeDp * .42f
        setTypeface(typeface, Typeface.BOLD); background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }
}
