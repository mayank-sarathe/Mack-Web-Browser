package io.github.mackweb.browser.ui

import android.content.res.Configuration
import android.os.Build
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.EditText
import android.widget.TextView
import io.github.mackweb.browser.engine.ConfigRedraw
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.math.roundToInt

/** What the screen and the user's settings say about how the chrome is drawn. */
fun lookOf(c: Configuration) = ConfigRedraw.Look(
    densityDpi = c.densityDpi, fontScale = c.fontScale, boldText = if (Build.VERSION.SDK_INT >= 31) c.fontWeightAdjustment else 0,
    languages = c.locales.toLanguageTags(), rtl = c.layoutDirection == View.LAYOUT_DIRECTION_RTL,
)

/**
 * Brings views that already exist to a new display size or font size without making them again, so typed text, scroll positions
 * and playing media stay. Sizes given in code are pixels, so they are multiplied by the change of density; text is turned back
 * into sp with the metrics it was set with ([old]) and set again with the new ones ([now]). Each view is done once, so the roots
 * given to [walk] may overlap.
 */
class Rescale(private val old: DisplayMetrics, private val now: DisplayMetrics) {
    private val sizeFactor = now.density / old.density
    @Suppress("DEPRECATION") private val textFactor = (now.scaledDensity / now.density) / (old.scaledDensity / old.density)
    private val done = Collections.newSetFromMap(IdentityHashMap<View, Boolean>())

    /** [keepPadding] for a view whose padding is the system's insets, which arrive again by themselves. */
    fun walk(v: View, keepPadding: Boolean = false) {
        if (!done.add(v)) return
        if (sizeFactor != 1f) sizes(v, keepPadding)
        when (v) {
            // A page lays itself out; only its text size is the app's to say. Engine tabs are given their zoom again afterwards.
            is WebView -> { if (textFactor != 1f) v.settings.textZoom = (v.settings.textZoom * textFactor).roundToInt(); return }
            is TextView -> text(v)
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
    }

    private fun px(value: Int) = ConfigRedraw.scaled(value, sizeFactor)

    private fun sizes(v: View, keepPadding: Boolean) {
        v.layoutParams?.let { lp ->
            if (lp.width > 1) lp.width = px(lp.width) // 1 px is a hairline and stays one
            if (lp.height > 1) lp.height = px(lp.height)
            if (lp is ViewGroup.MarginLayoutParams) {
                if (lp.isMarginRelative) { lp.marginStart = px(lp.marginStart); lp.marginEnd = px(lp.marginEnd) }
                else { lp.leftMargin = px(lp.leftMargin); lp.rightMargin = px(lp.rightMargin) }
                lp.topMargin = px(lp.topMargin); lp.bottomMargin = px(lp.bottomMargin)
            }
            v.layoutParams = lp
        }
        if (!keepPadding) {
            if (v.isPaddingRelative) v.setPaddingRelative(px(v.paddingStart), px(v.paddingTop), px(v.paddingEnd), px(v.paddingBottom))
            else v.setPadding(px(v.paddingLeft), px(v.paddingTop), px(v.paddingRight), px(v.paddingBottom))
        }
        if (v.minimumWidth > 0) v.minimumWidth = px(v.minimumWidth)
        if (v.minimumHeight > 0) v.minimumHeight = px(v.minimumHeight)
    }

    private fun text(v: TextView) {
        @Suppress("DEPRECATION")
        val sp = if (Build.VERSION.SDK_INT >= 34) TypedValue.deriveDimension(TypedValue.COMPLEX_UNIT_SP, v.textSize, old) else v.textSize / old.scaledDensity
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        if (sizeFactor == 1f) return
        if (v.minWidth > 0) v.minWidth = px(v.minWidth)
        if (v.minHeight > 0) v.minHeight = px(v.minHeight)
        if (v.maxWidth in 1 until Int.MAX_VALUE) v.maxWidth = px(v.maxWidth)
        v.compoundDrawablePadding = px(v.compoundDrawablePadding)
        val icons = v.compoundDrawablesRelative
        if (icons.any { it != null }) {
            icons.forEach { d -> d?.bounds?.let { b -> d.setBounds(px(b.left), px(b.top), px(b.right), px(b.bottom)) } }
            v.setCompoundDrawablesRelative(icons[0], icons[1], icons[2], icons[3])
        }
    }
}

/**
 * What the user has typed, for the parts of the chrome that are drawn again by rebuilding. Taken before, [restore] puts it into
 * the field that took a field's place (same hint, same order). A field that was kept is left alone.
 */
class TypedInput(private val roots: () -> List<View>) {
    private class Entry(val field: EditText, val text: String, val start: Int, val end: Int, val focused: Boolean)
    private val before: Map<String, Entry> = fields().mapValues { (_, f) -> Entry(f, f.text.toString(), f.selectionStart, f.selectionEnd, f.hasFocus()) }

    private fun fields(): Map<String, EditText> {
        val found = LinkedHashMap<String, EditText>()
        val seen = Collections.newSetFromMap(IdentityHashMap<View, Boolean>())
        val count = HashMap<String, Int>()
        fun visit(v: View) {
            if (!seen.add(v)) return
            if (v is EditText) { val hint = v.hint?.toString().orEmpty(); val n = count.merge(hint, 1, Int::plus); found["$hint#$n"] = v }
            else if (v is ViewGroup && v !is WebView) for (i in 0 until v.childCount) visit(v.getChildAt(i))
        }
        roots().forEach(::visit)
        return found
    }

    fun restore() {
        val after = fields()
        for ((key, was) in before) {
            val field = after[key] ?: continue
            if (was.focused && !field.hasFocus()) field.requestFocus()
            if (field !== was.field && field.text.toString() != was.text) field.setText(was.text)
            val length = field.text.length
            if (was.start >= 0 && was.end >= 0 && (field !== was.field || was.focused)) field.setSelection(minOf(was.start, length), minOf(was.end, length))
        }
    }
}
