package io.github.mackweb.browser.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The listening card: a mic that grows with the voice and the words as they are heard; after a failure, what went wrong with
 * the ways on. It only draws. [gone] runs however the card goes: a button, Back, a tap outside, or [dismiss].
 */
internal class VoiceSheet(private val context: Context, private val kit: Kit, private val tapMic: () -> Unit, gone: () -> Unit) {
    private val dialog = Dialog(context).apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }
    private val title = kit.text(context.getString(R.string.listening), 20f, kit.ink, true).apply {
        gravity = Gravity.CENTER; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val words: TextView = kit.text("", 17f, kit.ink).apply { gravity = Gravity.CENTER; maxLines = 3; minLines = 2 }
    private val halo = View(context).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(kit.accentSoft) }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val mic = FrameLayout(context).apply {
        background = kit.ripple(null, kit.dp(48))
        contentDescription = context.getString(R.string.stop_listening); isClickable = true; isFocusable = true
        setOnClickListener { tapMic() }; announceAs()
        addView(halo, FrameLayout.LayoutParams(kit.dp(72), kit.dp(72), Gravity.CENTER))
        addView(kit.icon("mic", kit.accent, 32), FrameLayout.LayoutParams(kit.dp(32), kit.dp(32), Gravity.CENTER))
    }
    private val buttons = LinearLayout(context).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }

    init {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; background = kit.popover()
            setPadding(kit.dp(24), kit.dp(22), kit.dp(24), kit.dp(16))
        }
        box.addView(title, row(0))
        box.addView(mic, LinearLayout.LayoutParams(kit.dp(96), kit.dp(96)).apply { topMargin = kit.dp(12) })
        box.addView(words, row(12))
        box.addView(buttons, row(12))
        // Scrolls rather than loses its buttons: a phone on its side, or very large text.
        dialog.setContentView(android.widget.ScrollView(context).apply { addView(box) })
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(minOf(context.resources.displayMetrics.widthPixels - kit.dp(32), kit.dp(440)), WindowManager.LayoutParams.WRAP_CONTENT)
        }
        dialog.setOnDismissListener { gone() }
        buttons(Choice(context.getString(R.string.cancel)) {})
    }

    val isShowing get() = dialog.isShowing

    /** False when the screen it belongs to is gone. */
    fun show(): Boolean {
        if (GoogleProfileAuth.activityOf(context)?.isDestroyed != true) dialog.show()
        return dialog.isShowing
    }

    fun dismiss() = dialog.dismiss()

    fun heard(text: String) { words.text = text }

    fun level(loudness: Float) {
        halo.scaleX = 1f + loudness * 0.3f; halo.scaleY = halo.scaleX
    }

    class Choice(val label: String, val primary: Boolean = false, val action: () -> Unit)

    /** Listening is over without a search: [what] happened, with what was [heard] left on screen. */
    fun failed(what: String, heard: String, vararg choices: Choice) {
        title.text = what; words.text = heard
        level(0f); mic.visibility = View.GONE
        buttons(*choices)
    }

    /** Each choice closes the card and then acts. */
    private fun buttons(vararg choices: Choice) {
        buttons.removeAllViews()
        choices.forEachIndexed { i, c ->
            val button = kit.smallButton(c.label, c.primary, false) { dialog.dismiss(); c.action() }
                .apply { minHeight = kit.dp(48); minimumHeight = kit.dp(48) }
            buttons.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { if (i > 0) marginStart = kit.dp(10) })
        }
    }

    private fun row(top: Int) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(top) }
}
