package io.github.mackdex.browser.ui

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import io.github.mackdex.browser.shields.ShieldsMode

/** What the first-run tour changes. Every step is a real setting, and all can be skipped. */
interface OnboardingHost {
    var desktopDefault: Boolean
    var shieldsDefault: ShieldsMode
    fun openMeetings()
    fun finished()
}

/** Three skippable steps: Desktop mode, Privacy Shields, Meetings and screen sharing. */
class Onboarding(private val context: Context, private var kit: Kit, private val host: OnboardingHost) {
    val root = FrameLayout(context).apply { visibility = View.GONE; setBackgroundColor(kit.scrim); isClickable = true }
    private var step = 0
    val isOpen get() = root.visibility == View.VISIBLE

    fun restyle(k: Kit) { kit = k; root.setBackgroundColor(k.scrim) }
    fun show() { step = 0; root.visibility = View.VISIBLE; render() }
    fun hide() { root.visibility = View.GONE }

    private fun render() {
        root.removeAllViews()
        val card = kit.card(20).apply { elevation = kit.dp(10).toFloat(); background = kit.shape(kit.surfacePopover, kit.popRadius, kit.line) }
        val dots = LinearLayout(context).apply { gravity = Gravity.CENTER }
        repeat(3) { i -> dots.addView(View(context).apply { background = kit.shape(if (i == step) kit.accent else kit.surfaceHover, kit.dp(4)) }, LinearLayout.LayoutParams(kit.dp(if (i == step) 22 else 8), kit.dp(8)).apply { marginStart = kit.dp(3); marginEnd = kit.dp(3) }) }
        card.addView(dots, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = kit.dp(16) })
        val (icon, title, body) = when (step) {
            0 -> Triple("monitor", "Websites, the desktop way", "Open full desktop sites by default, like a laptop browser. You can switch any single site, any time, from the address bar.")
            1 -> Triple("shield", "Privacy Shields", "Blocks ads and trackers before they load, upgrades links to HTTPS and strips tracking parameters. Choose how firm it should be.")
            else -> Triple("meet", "Meetings and screen sharing", "Join video calls and share a tab or screen from the sidebar. Nothing is shared until you pick it and confirm.")
        }
        if (step == 0) card.addView(android.widget.ImageView(context).apply {
            setImageResource(R.drawable.brand_logo); setBackgroundColor(android.graphics.Color.WHITE) // the logo's white tile in Light and Dark
            outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, v.width * .24f) } }; clipToOutline = true
        }, LinearLayout.LayoutParams(kit.dp(56), kit.dp(56)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = kit.dp(10) })
        else card.addView(kit.icon(icon, kit.accent, 40), LinearLayout.LayoutParams(kit.dp(40), kit.dp(40)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = kit.dp(10) })
        card.addView(kit.text(title, 19f, kit.ink, true).apply { gravity = Gravity.CENTER })
        card.addView(kit.text(body, 13.5f, kit.mute).apply { gravity = Gravity.CENTER; setPadding(0, kit.dp(8), 0, kit.dp(14)) })
        when (step) {
            0 -> card.addView(kit.card().apply { addView(kit.toggleRow("Desktop mode by default", "Request the desktop version of sites", host.desktopDefault, { host.desktopDefault = it })) })
            1 -> {
                val modes = ShieldsMode.values()
                card.addView(kit.segmented(modes.map { it.label }, modes.indexOf(host.shieldsDefault)) { host.shieldsDefault = modes[it] })
                card.addView(kit.text("Standard blocks trackers and ads and keeps sites working. Strict also blocks third-party cookies.", 11.5f, kit.faint).apply { setPadding(kit.dp(4), kit.dp(8), kit.dp(4), 0) })
            }
            else -> card.addView(kit.smallButton("Open Meetings") { host.finished(); hide(); host.openMeetings() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(36)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        }
        val nav = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, kit.dp(18), 0, 0) }
        nav.addView(kit.text("Skip", 14f, kit.mute, true).apply { setPadding(kit.dp(10), kit.dp(8), kit.dp(10), kit.dp(8)); background = kit.ripple(null); setOnClickListener { host.finished(); hide() } })
        nav.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        if (step > 0) nav.addView(kit.smallButton("Back") { step--; render() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(36)).apply { marginEnd = kit.dp(8) })
        nav.addView(kit.smallButton(if (step == 2) "Done" else "Next", primary = true) { if (step == 2) { host.finished(); hide() } else { step++; render() } }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(36)))
        card.addView(nav)
        root.addView(card, FrameLayout.LayoutParams(kit.dp(420), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).also { lp -> root.addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ -> val w = r - l; if (w > 0) { val nw = minOf(kit.dp(420), (w * .92f).toInt()); if (lp.width != nw) { lp.width = nw; card.layoutParams = lp } } } })
    }
}
