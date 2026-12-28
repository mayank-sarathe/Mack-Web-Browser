package io.github.mackweb.browser.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.ViewGroup
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView

internal fun Context.dpPx(v: Int): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

/** Round ripple for touch, hover and keyboard focus. */
internal fun pressFeedback(context: Context): Drawable {
    val tv = TypedValue()
    context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
    return context.getDrawable(tv.resourceId)!!.mutate()
}

/** A 48 dp icon button tinted from the theme; call [tintToolButton] again after a theme change. */
internal fun toolButton(context: Context, kit: Kit, icon: Int, description: String, onClick: (View) -> Unit) = ImageButton(context).apply {
    setImageResource(icon); contentDescription = description; background = pressFeedback(context)
    val p = context.dpPx(12); setPadding(p, p, p, p); scaleType = ImageView.ScaleType.FIT_CENTER
    layoutParams = android.widget.LinearLayout.LayoutParams(context.dpPx(48), context.dpPx(48))
    isFocusable = true; imageTintList = ColorStateList.valueOf(kit.ink)
    setOnClickListener(onClick)
}

internal fun tintToolButton(b: ImageButton, kit: Kit) { b.imageTintList = ColorStateList.valueOf(kit.ink) }
