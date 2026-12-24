package io.github.mackweb.browser.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout

/**
 * One look for Mack's small confirmation and input dialogs: the same rounded popover card, hairline border, title/body type and pill
 * buttons as "Choose where to download", instead of the raw system AlertDialog. Width fits a 360 dp phone and a 1280 dp tablet.
 */
object StyledDialog {
    fun show(
        context: Context, kit: Kit, title: String, message: String? = null, content: View? = null,
        positive: String, danger: Boolean = false, negative: String? = "Cancel",
        /** Taps on the positive button earlier than this after the dialog appeared are ignored (they were meant for the page underneath). */
        guardMs: Long = 0, /** Runs whenever the dialog goes away without the positive button having been accepted. */ onDecline: (() -> Unit)? = null,
        /** True when the dialog is a consent: not dismissed by an outside tap, and Enter picks the safe button. */ consent: Boolean = false,
        /** False when [onPositive] may refuse (a form that fails validation): it then closes the dialog itself through the returned handle. */ autoClose: Boolean = true,
        onPositive: () -> Unit,
    ): Dialog {
        val dialog = Dialog(context).apply { requestWindowFeature(android.view.Window.FEATURE_NO_TITLE) }
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(24), kit.dp(22), kit.dp(24), kit.dp(16)); background = kit.popover() }
        box.addView(kit.text(title, 20f, kit.ink, true))
        if (message != null) box.addView(kit.text(message, 14f, kit.mute).apply { setLineSpacing(0f, 1.15f); setPadding(0, kit.dp(10), 0, 0) })
        if (content != null) box.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(12) })
        val buttons = LinearLayout(context).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        var accepted = false
        var shownAt = 0L
        val no = negative?.let { n -> kit.smallButton(n) { dialog.dismiss() }.also { b -> if (consent) { b.isFocusable = true; b.isFocusableInTouchMode = true } } }
        if (no != null) buttons.addView(no, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(36)))
        buttons.addView(kit.smallButton(positive, primary = !danger, danger = danger) {
            val age = android.os.SystemClock.uptimeMillis() - shownAt
            if (guardMs > 0 && age < guardMs) { android.util.Log.i("MackDexShare", "consent tap ignored by guard at $age ms"); return@smallButton }
            if (guardMs > 0) android.util.Log.i("MackDexShare", "consent tap accepted at $age ms")
            accepted = true; if (autoClose) dialog.dismiss(); onPositive()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(36)).apply { marginStart = kit.dp(10) })
        box.addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(18) })
        dialog.setContentView(box)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(minOf(context.resources.displayMetrics.widthPixels - kit.dp(32), kit.dp(440)), WindowManager.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
        }
        if (consent) dialog.setCanceledOnTouchOutside(false)
        dialog.setOnDismissListener { if (!accepted) onDecline?.invoke() }
        dialog.setOnShowListener { shownAt = android.os.SystemClock.uptimeMillis(); if (consent) no?.requestFocus() }
        dialog.show()
        return dialog
    }

    /** One button of [choices]: [kind] decides how it is drawn. */
    class Btn(val label: String, val kind: Kind = Kind.PLAIN, val action: () -> Unit = {}) { enum class Kind { PRIMARY, DANGER, PLAIN } }

    /**
     * The same card with any number of buttons: two sit side by side on the right, three or more stack full width so long labels
     * ("Proceed anyway (unsafe)") never get squeezed on a 360 dp phone. Every button closes the dialog first.
     */
    fun choices(context: Context, kit: Kit, title: String, message: String? = null, content: View? = null, buttons: List<Btn>): Dialog {
        val dialog = Dialog(context).apply { requestWindowFeature(android.view.Window.FEATURE_NO_TITLE) }
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(24), kit.dp(22), kit.dp(24), kit.dp(16)); background = kit.popover() }
        box.addView(kit.text(title, 20f, kit.ink, true))
        if (message != null) box.addView(kit.text(message, 14f, kit.mute).apply { setLineSpacing(0f, 1.15f); setPadding(0, kit.dp(10), 0, 0) })
        if (content != null) {
            // Tall content scrolls on its own so the buttons stay on screen above the dock.
            val body = CappedScroll(context).apply {
                maxHeightPx = (context.resources.displayMetrics.heightPixels * .56f).toInt()
                (content.parent as? ViewGroup)?.removeView(content)
                addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            box.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(12) })
        }
        fun make(b: Btn) = kit.smallButton(b.label, primary = b.kind == Btn.Kind.PRIMARY, danger = b.kind == Btn.Kind.DANGER) { dialog.dismiss(); b.action() }
        if (buttons.size <= 2) {
            val row = LinearLayout(context).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
            buttons.forEachIndexed { i, b -> row.addView(make(b), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(36)).apply { if (i > 0) marginStart = kit.dp(8) }) }
            box.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(18) })
        } else {
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            buttons.forEachIndexed { i, b -> col.addView(make(b).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(40)).apply { if (i > 0) topMargin = kit.dp(8) }) }
            box.addView(col, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(18) })
        }
        val scroll = android.widget.ScrollView(context).apply { addView(box); isFillViewport = false }
        dialog.setContentView(scroll)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(minOf(context.resources.displayMetrics.widthPixels - kit.dp(32), kit.dp(440)), WindowManager.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
        return dialog
    }

    /** A rounded outlined single-line field in the same style as the file-name field. */
    fun field(context: Context, kit: Kit, hint: String, text: String = ""): android.widget.EditText = android.widget.EditText(context).apply {
        setText(text); this.hint = hint; setSingleLine(true); setTextColor(kit.ink); setHintTextColor(kit.faint); textSize = 16f
        background = kit.shape(Color.TRANSPARENT, kit.radius, kit.line); setPadding(kit.dp(14), kit.dp(10), kit.dp(14), kit.dp(10))
    }

    /** A check box styled for the dialog. */
    fun check(context: Context, kit: Kit, label: String) = android.widget.CheckBox(context).apply {
        text = label; setTextColor(kit.ink); textSize = 14f; buttonTintList = android.content.res.ColorStateList.valueOf(kit.accent)
    }
}
