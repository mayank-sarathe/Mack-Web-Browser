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
    // HIDE_OVERLAY_WINDOWS is declared by the app manifest; lint reads only this library's.
    @android.annotation.SuppressLint("MissingPermission", "ClickableViewAccessibility")
    fun show(
        context: Context, kit: Kit, title: String, message: String? = null, content: View? = null,
        positive: String, danger: Boolean = false, negative: String? = context.getString(R.string.cancel),
        /** Taps on the positive button earlier than this after the dialog appeared are ignored (they were meant for the page underneath). */
        guardMs: Long = 0, /** Runs whenever the dialog goes away without the positive button having been accepted. */ onDecline: (() -> Unit)? = null,
        /** True when the dialog is a consent: not dismissed by an outside tap, and Enter picks the safe button. */ consent: Boolean = false,
        /** False when [onPositive] may refuse (a form that fails validation): it then closes the dialog itself through the returned handle. */ autoClose: Boolean = true,
        /** Gets the positive button, for a form that enables it only once it is complete. */ positiveView: (View) -> Unit = {},
        /** Runs on a tap on the negative button only, not on Back or any other way the dialog goes. [onDecline] still runs, after it. */ onNegative: (() -> Unit)? = null,
        /** A third button that only closes the dialog, for when the negative one does something. */ cancel: String? = null,
        onPositive: () -> Unit,
    ): Dialog {
        val dialog = Dialog(context).apply { requestWindowFeature(android.view.Window.FEATURE_NO_TITLE) }
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(24), kit.dp(22), kit.dp(24), kit.dp(16)); background = kit.popover() }
        box.addView(kit.text(title, 20f, kit.ink, true).apply { isAccessibilityHeading = true })
        if (message != null) box.addView(kit.text(message, 14f, kit.mute).apply { setLineSpacing(0f, 1.15f); setPadding(0, kit.dp(10), 0, 0) })
        val config = context.resources.configuration
        val short = config.screenHeightDp < 480 // a phone on its side: the whole card scrolls, or the keyboard would push the buttons off
        if (content != null) box.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(12); if (content is android.widget.ScrollView && !short) weight = 1f }) // a tall form scrolls, the buttons stay
        // Large text on a narrow screen: one button under the other, so neither label is squeezed.
        val stack = config.fontScale >= 1.3f && config.screenWidthDp < 400 || cancel != null && config.screenWidthDp < 480
        val buttons = LinearLayout(context).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL; if (stack) orientation = LinearLayout.VERTICAL }
        val width = if (stack) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
        var accepted = false
        var shownAt = 0L
        fun plain(label: String, onClick: () -> Unit) = button(kit, label, onClick = onClick)
        val third = cancel?.let { c -> plain(c) { dialog.dismiss() } }
        if (third != null) buttons.addView(third, LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT))
        val no = negative?.let { n -> plain(n) { onNegative?.invoke(); dialog.dismiss() } }
        if (no != null) buttons.addView(no, LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT).apply { if (third != null) { topMargin = if (stack) kit.dp(8) else 0; marginStart = if (stack) 0 else kit.dp(10) } })
        // Only the button that starts with the focus takes it on touch: any other one would need two taps (the first only moves the focus).
        if (consent) (third ?: no)?.let { it.isFocusable = true; it.isFocusableInTouchMode = true }
        val yes = button(kit, positive, primary = !danger, danger = danger) {
            val age = android.os.SystemClock.uptimeMillis() - shownAt
            if (guardMs > 0 && age < guardMs) { android.util.Log.i("MackShare", "consent tap ignored by guard at $age ms"); return@button }
            if (guardMs > 0) android.util.Log.i("MackShare", "consent tap accepted at $age ms")
            accepted = true; if (autoClose) dialog.dismiss(); onPositive()
        }
        positiveView(yes)
        buttons.addView(yes, LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = if (stack) kit.dp(8) else 0; marginStart = if (stack) 0 else kit.dp(10) })
        box.addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(18) })
        val scroller = if (short) android.widget.ScrollView(context).apply { addView(box) } else null
        dialog.setContentView(scroller ?: box)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(minOf(context.resources.displayMetrics.widthPixels - kit.dp(32), kit.dp(440)), WindowManager.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
        }
        if (consent) dialog.setCanceledOnTouchOutside(false)
        dialog.setOnDismissListener { if (!accepted) onDecline?.invoke() }
        dialog.setOnShowListener {
            shownAt = android.os.SystemClock.uptimeMillis(); if (consent) (third ?: no)?.requestFocus()
            // Another app's window must not cover a consent. Only on the device's own screen: a desktop shell on an external one may draw its pointer as such a window.
            if (consent && box.display?.displayId == android.view.Display.DEFAULT_DISPLAY) {
                // Only what approves is held back, and it says why: refusing must always work.
                listOfNotNull(yes, no.takeIf { onNegative != null }).forEach { button ->
                    button.setOnTouchListener { _, ev ->
                        val covered = ev.flags and android.view.MotionEvent.FLAG_WINDOW_IS_OBSCURED != 0
                        if (covered && ev.actionMasked == android.view.MotionEvent.ACTION_UP)
                            android.widget.Toast.makeText(context, context.getString(R.string.overlay_blocking), android.widget.Toast.LENGTH_LONG).show()
                        covered
                    }
                }
                if (android.os.Build.VERSION.SDK_INT >= 31) dialog.window?.setHideOverlayWindows(true)
            }
            scroller?.post { scroller.scrollTo(0, 0) } // focusing the safe button must not scroll what is being asked out of sight
        }
        showIfAlive(context, dialog)
        return dialog
    }

    /**
     * A question that was waiting on the network can arrive after its activity is gone (Back, or a rebuild): showing it then would
     * crash. It is left unshown, which answers nothing: neither button runs.
     */
    private fun showIfAlive(context: Context, dialog: Dialog) {
        if (GoogleProfileAuth.activityOf(context)?.isDestroyed != true) dialog.show()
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
        box.addView(kit.text(title, 20f, kit.ink, true).apply { isAccessibilityHeading = true })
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
        fun make(b: Btn) = button(kit, b.label, primary = b.kind == Btn.Kind.PRIMARY, danger = b.kind == Btn.Kind.DANGER) { dialog.dismiss(); b.action() }
        if (buttons.size <= 2) {
            val row = LinearLayout(context).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
            buttons.forEachIndexed { i, b -> row.addView(make(b), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { if (i > 0) marginStart = kit.dp(8) }) }
            box.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(18) })
        } else {
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            buttons.forEachIndexed { i, b -> col.addView(make(b).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { if (i > 0) topMargin = kit.dp(8) }) }
            box.addView(col, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(18) })
        }
        val scroll = android.widget.ScrollView(context).apply { addView(box); isFillViewport = false }
        dialog.setContentView(scroll)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(minOf(context.resources.displayMetrics.widthPixels - kit.dp(32), kit.dp(440)), WindowManager.LayoutParams.WRAP_CONTENT)
        }
        showIfAlive(context, dialog)
        return dialog
    }

    /** A dialog button: 48 dp to touch, taller when its label needs two lines. */
    private fun button(kit: Kit, label: String, primary: Boolean = false, danger: Boolean = false, onClick: () -> Unit) =
        kit.smallButton(label, primary, danger, onClick).apply { minHeight = kit.dp(48); minimumHeight = kit.dp(48); setPadding(kit.dp(14), kit.dp(8), kit.dp(14), kit.dp(8)) }

    /** A rounded outlined single-line field in the same style as the file-name field. */
    fun field(context: Context, kit: Kit, hint: String, text: String = ""): android.widget.EditText = android.widget.EditText(context).apply {
        setText(text); this.hint = hint; setSingleLine(true); setTextColor(kit.ink); setHintTextColor(kit.faint); textSize = 16f
        background = kit.shape(Color.TRANSPARENT, kit.radius, kit.line); setPadding(kit.dp(14), kit.dp(10), kit.dp(14), kit.dp(10))
        minHeight = kit.dp(48); minimumHeight = kit.dp(48)
    }

    /** A check box styled for the dialog. */
    fun check(context: Context, kit: Kit, label: String) = android.widget.CheckBox(context).apply {
        text = label; setTextColor(kit.ink); textSize = 14f; buttonTintList = android.content.res.ColorStateList.valueOf(kit.accent)
        minHeight = kit.dp(48); minimumHeight = kit.dp(48)
    }
}
