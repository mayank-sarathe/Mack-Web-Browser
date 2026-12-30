package io.github.mackweb.browser.ui

import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ScrollView
import android.widget.TextView
import io.github.mackweb.browser.engine.DefaultBrowserPrompt

/**
 * The once-a-day default browser question ([DefaultBrowserPrompt]): a bottom sheet on a phone-width window, a centred card on a
 * wider one. It closes on Back or a tap outside, scrolls when the window is short or the font large, and lays itself out again
 * (same dialog, no second question) when the window or theme changes.
 */
class DefaultBrowserSheet(
    private val context: Context, private val kitNow: () -> Kit, private val onAccept: () -> Unit, private val onReadMore: () -> Unit,
) {
    private var dialog: Dialog? = null
    /** Space kept free under the phone sheet (the MackDex dock). */
    var extraBottomPx = 0

    private fun dp(v: Int) = context.dpPx(v)
    private fun isPhone() = context.resources.configuration.screenWidthDp < PHONE_BELOW_DP

    fun dismiss() { dialog?.dismiss() }

    fun show() {
        dialog?.dismiss()
        val d = Dialog(context)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = object : ScrollView(context) {
            override fun onConfigurationChanged(newConfig: Configuration) {
                super.onConfigurationChanged(newConfig)
                post { fill(d, this) } // posted: the chrome has switched its theme by then
            }
        }.apply { isVerticalScrollBarEnabled = false }
        d.setTitle(context.said(DefaultBrowserPrompt.TITLE)) // what TalkBack announces
        d.setContentView(root)
        fill(d, root)
        d.setCanceledOnTouchOutside(true)
        d.setOnDismissListener { if (dialog === d) dialog = null }
        dialog = d; d.show()
    }

    /** The content and the window's shape for the window as it is now. */
    private fun fill(d: Dialog, root: ScrollView) {
        val phone = isPhone()
        root.removeAllViews()
        root.addView(content(d, kitNow(), phone))
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val width = if (phone) WindowManager.LayoutParams.MATCH_PARENT else minOf(context.resources.displayMetrics.widthPixels - dp(48), dp(440))
            setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(if (phone) Gravity.BOTTOM else Gravity.CENTER)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND); setDimAmount(.45f)
            setWindowAnimations(if (phone) android.R.style.Animation_InputMethod else android.R.style.Animation_Dialog)
        }
    }

    private fun content(d: Dialog, kit: Kit, phone: Boolean) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(if (phone) 12 else 24), dp(24), dp(12) + if (phone) extraBottomPx else 0)
        val r = dp(24).toFloat(); val low = if (phone) 0f else r
        background = GradientDrawable().apply { setColor(kit.surfacePopover); cornerRadii = floatArrayOf(r, r, r, r, low, low, low, low); if (!phone) setStroke(1, kit.line) }
        if (phone) addView(View(context).apply { background = kit.shape(kit.faint, dp(2)) }, LayoutParams(dp(36), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(12) })
        addView(logo(kit), LayoutParams(dp(72), dp(72)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        addView(kit.text(context.said(DefaultBrowserPrompt.TITLE), 22f, kit.ink, bold = true).apply { gravity = Gravity.CENTER; isAccessibilityHeading = true; setPadding(0, dp(12), 0, 0) })
        addView(kit.text(context.said(DefaultBrowserPrompt.MESSAGE), 14f, kit.mute).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(12)) })
        DefaultBrowserPrompt.REASONS.forEach { (icon, label) -> addView(reason(kit, icon, context.said(label)), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)) }
        addView(button(kit, context.said(DefaultBrowserPrompt.READ_MORE), kit.accent, 14f, null) { d.dismiss(); onReadMore() }.apply { contentDescription = context.getString(R.string.read_more_mack) },
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(4) })
        addView(button(kit, context.said(DefaultBrowserPrompt.YES), kit.style.onAccent, 16f, kit.shape(kit.accent, dp(26))) { d.dismiss(); onAccept() }.apply { minHeight = dp(52) },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        addView(button(kit, context.said(DefaultBrowserPrompt.NO), kit.mute, 14f, null) { d.dismiss() }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
    }

    /** The transparent mark on a dark surface, the white-tile mark on a light one. Decorative: the headline says the name. */
    private fun logo(kit: Kit) = ImageView(context).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        if (kit.dark) setImageResource(R.drawable.brand_logo_dark)
        else {
            setImageResource(R.drawable.brand_logo); background = kit.shape(Color.WHITE, dp(18), kit.line); clipToOutline = true
        }
    }

    private fun reason(kit: Kit, icon: String, label: String) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6)); isFocusable = true; contentDescription = label
        addView(LinearLayout(context).apply { gravity = Gravity.CENTER; background = kit.shape(kit.accentSoft, dp(12)); addView(kit.icon(icon, kit.accent, 22)) }, LayoutParams(dp(40), dp(40)))
        addView(kit.text(label, 14f, kit.ink).apply { setPaddingRelative(dp(14), 0, 0, 0) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
    }

    private fun button(kit: Kit, label: String, color: Int, sp: Float, fill: GradientDrawable?, onClick: () -> Unit): TextView = kit.text(label, sp, color, bold = true).apply {
        gravity = Gravity.CENTER; minHeight = dp(48); minWidth = dp(48); setPadding(dp(16), dp(8), dp(16), dp(8))
        background = kit.ripple(fill, dp(26)); isClickable = true; isFocusable = true
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info); info.className = android.widget.Button::class.java.name
            }
        }
        setOnClickListener { onClick() }
    }

    private companion object { const val PHONE_BELOW_DP = 600 }
}
