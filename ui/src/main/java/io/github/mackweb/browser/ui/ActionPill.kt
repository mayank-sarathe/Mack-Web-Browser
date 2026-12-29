package io.github.mackweb.browser.ui

import android.view.ViewGroup
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupWindow

/** A small floating message near the bottom with up to two actions (Open, Share). One at a time; it fades after a few seconds. */
class ActionPill(private val context: Context, private val theme: ChromeTheme, private val ui: Handler, private val root: () -> View?) {
    private var popup: PopupWindow? = null
    private val hide = Runnable { dismiss() }
    private val kit get() = theme.kit

    fun dismiss() { ui.removeCallbacks(hide); popup?.dismiss(); popup = null }

    fun show(text: String, actions: List<Pair<String, () -> Unit>>, millis: Long = 7000) {
        val anchor = root() ?: return
        dismiss()
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; background = kit.popover(); elevation = kit.dp(8).toFloat()
            setPaddingRelative(kit.dp(16), kit.dp(6), kit.dp(8), kit.dp(6))
        }
        row.addView(kit.text(text, 14f, kit.ink, false, 1).apply { setPaddingRelative(0, 0, kit.dp(14), 0) })
        actions.forEach { (label, run) ->
            row.addView(kit.smallButton(label, primary = true) { dismiss(); run() }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = kit.dp(4) })
        }
        val p = PopupWindow(row, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, false).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); isOutsideTouchable = false; isTouchable = true; elevation = kit.dp(8).toFloat()
        }
        popup = p
        runCatching { p.showAtLocation(anchor, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, kit.dp(84)) }
        ui.postDelayed(hide, millis)
    }
}
