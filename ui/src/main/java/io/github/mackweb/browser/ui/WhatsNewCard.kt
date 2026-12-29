package io.github.mackweb.browser.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import io.github.mackweb.browser.engine.GuideText

/**
 * The "New in this update" card: a small card in the bottom end corner, over the Start Page and not in its way. It is how someone who
 * finished the old tour hears about the setup guide ("Show me" opens it at its first choice); it is never shown twice for one version
 * and never to a new install. The items ship inside the app ([io.github.mackweb.browser.engine.WhatsNewItems]): nothing is fetched.
 */
class WhatsNewCard(private val context: Context, private var kit: Kit, private val onShowMe: () -> Unit, private val onDismissed: () -> Unit) {
    val root = FrameLayout(context).apply { visibility = View.GONE }
    val isOpen get() = root.visibility == View.VISIBLE
    private var items: List<String> = emptyList()
    private var offerGuide = true

    fun restyle(k: Kit) { kit = k; if (isOpen) build() }

    /** [offerGuide] adds "Show me"; without it the card only lists the notes (opened from Help by someone who knows the guide). */
    fun show(items: List<String>, offerGuide: Boolean) { this.items = items; this.offerGuide = offerGuide; root.visibility = View.VISIBLE; build() }

    /** "Not now", the close button, Escape and Back: gone, and not shown again for this version. */
    fun dismiss() { if (!isOpen) return; root.visibility = View.GONE; root.removeAllViews(); onDismissed() }

    private fun build() {
        root.removeAllViews()
        val dp = kit::dp
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setPaddingRelative(dp(18), dp(10), dp(10), dp(12)); elevation = dp(10).toFloat()
            background = kit.shape(kit.surfacePopover, dp(20), kit.line); isClickable = true // a tap on the card is not a tap on the page under it
            accessibilityPaneTitle = context.said(GuideText.NEW_TITLE)
        }
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(kit.text(context.said(GuideText.NEW_TITLE), 17f, kit.ink, true).apply { isAccessibilityHeading = true }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(FrameLayout(context).apply {
            contentDescription = context.said(GuideText.NEW_CLOSE); isClickable = true; isFocusable = true; background = kit.ripple(null, dp(24))
            addView(kit.icon("close", kit.mute, 20), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)); setOnClickListener { dismiss() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        card.addView(head)
        if (items.isEmpty()) card.addView(kit.text(context.said(GuideText.NEW_NONE), 14f, kit.mute).apply { setPaddingRelative(0, 0, dp(8), dp(4)) })
        items.map(context::said).forEach { line ->
            card.addView(LinearLayout(context).apply {
                setPaddingRelative(0, dp(4), dp(8), dp(4)); isScreenReaderFocusable = true; contentDescription = line
                addView(View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(kit.accent) } }, LinearLayout.LayoutParams(dp(6), dp(6)).apply { topMargin = dp(7); marginEnd = dp(10) })
                addView(kit.text(line, 14f, kit.ink).apply { setLineSpacing(0f, 1.15f); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })
        }
        val buttons = FlowRow(context).apply { setPaddingRelative(0, dp(8), dp(8), 0) }
        fun button(label: String, primary: Boolean, onClick: () -> Unit) = kit.text(label, 14.5f, if (primary) kit.style.onAccent else kit.ink, true).apply {
            gravity = Gravity.CENTER; minHeight = dp(48); minWidth = dp(64); setPadding(dp(16), dp(8), dp(16), dp(8)); isClickable = true; isFocusable = true
            background = kit.ripple(if (primary) kit.shape(kit.accent, dp(14)) else kit.shape(Color.TRANSPARENT, dp(14), kit.line), dp(14)); setOnClickListener { onClick() }
        }
        if (offerGuide) {
            buttons.addView(button(context.said(GuideText.NEW_LATER), false) { dismiss() })
            val go = button(context.said(GuideText.NEW_SHOW), true) { dismiss(); onShowMe() }
            buttons.addView(go); buttons.endChild = go
        } else { val ok = button(context.said(GuideText.NEW_CLOSE), false) { dismiss() }; buttons.addView(ok); buttons.endChild = ok }
        card.addView(buttons)
        root.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) { card.alpha = 0f; card.translationY = dp(12).toFloat(); card.animate().alpha(1f).translationY(0f).setDuration(220).start() }
    }
}
