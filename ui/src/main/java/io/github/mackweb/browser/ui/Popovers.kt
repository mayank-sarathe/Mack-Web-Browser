package io.github.mackweb.browser.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.text.SpannableString
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import io.github.mackweb.browser.engine.ShieldsPopupText
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import io.github.mackweb.browser.shields.ShieldsMode

/** The overflow menu: a card popover with left icons, right-aligned shortcut hints, section dividers and an inline zoom row. */
class MenuPopover(private val context: Context, private val kit: Kit) {
    private val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(6), kit.dp(6), kit.dp(6), kit.dp(6)) }
    private val footer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(6), 0, kit.dp(6), kit.dp(6)) }
    private var window: PopupWindow? = null

    fun dismiss() { window?.dismiss() }

    /** Items that stay visible below the scrolling list (Settings, Help), so a short window never hides them. */
    fun pinned(icon: String, label: String, hint: String? = null, onClick: () -> Unit) {
        if (footer.childCount == 0) footer.addView(View(context).apply { setBackgroundColor(kit.line) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { setMargins(kit.dp(2), 0, kit.dp(2), kit.dp(4)) })
        footer.addView(itemView(icon, label, hint, true, null, onClick, footer))
    }

    fun header(avatar: View, title: String, sub: String, onClick: () -> Unit) {
        column.addView(kit.row(avatar, title, sub, kit.icon("chevron", kit.faint, 16)) { dismiss(); onClick() })
        divider()
    }

    fun item(icon: String, label: String, hint: String? = null, enabled: Boolean = true, checked: Boolean? = null, onClick: () -> Unit) {
        column.addView(itemView(icon, label, hint, enabled, checked, onClick, column))
    }

    private fun itemView(icon: String, label: String, hint: String?, enabled: Boolean, checked: Boolean?, onClick: () -> Unit, into: LinearLayout): View =
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = kit.dp(48); setPadding(kit.dp(10), 0, kit.dp(10), 0)
            alpha = if (enabled) 1f else .4f
            addView(kit.icon(icon, kit.ink, 19), LinearLayout.LayoutParams(kit.dp(19), kit.dp(19)).apply { marginEnd = kit.dp(12) })
            addView(kit.text(label, 14f, kit.ink, false, 1), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (checked == true) addView(kit.icon("check", kit.accent, 16), LinearLayout.LayoutParams(kit.dp(16), kit.dp(16)).apply { marginStart = kit.dp(8) })
            if (hint != null) addView(kit.text(hint, 12f, kit.faint, false, 1).apply { setPaddingRelative(kit.dp(14), 0, 0, 0) })
            background = kit.ripple(null, kit.dp(8))
            isClickable = enabled; isFocusable = enabled; isEnabled = enabled
            if (enabled) setOnClickListener { dismiss(); onClick() } else isScreenReaderFocusable = true // still named, and said to be disabled
            announceAs(checked = checked?.let { c -> { c } })
        }

    /** A row of icon buttons (back, forward, reload, bookmark...). Disabled ones are dimmed. */
    fun iconRow(items: List<Triple<String, String, Pair<Boolean, () -> Unit>>>) {
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER; setPadding(0, kit.dp(2), 0, kit.dp(2)) }
        for ((icon, desc, st) in items) {
            row.addView(kit.icon(icon, kit.ink, 20).apply {
                contentDescription = desc; alpha = if (st.first) 1f else .35f; setPadding(kit.dp(10), kit.dp(10), kit.dp(10), kit.dp(10))
                background = kit.ripple(null, kit.dp(10)); isClickable = st.first; isFocusable = st.first
                if (st.first) setOnClickListener { dismiss(); st.second() }
                isEnabled = st.first; announceAs()
            }, LinearLayout.LayoutParams(0, kit.dp(48), 1f))
        }
        column.addView(row)
        divider()
    }

    /** Label, minus, percent, plus and a full-screen button, all in one line. [step] returns the new percent. */
    fun zoomRow(percent: Int, step: (Int) -> Int, reset: () -> Int, fullscreen: () -> Unit) {
        val pct = kit.text("$percent%", 13f, kit.ink, true).apply { gravity = Gravity.CENTER; minWidth = kit.dp(48); contentDescription = context.getString(R.string.reset_zoom)
            background = kit.ripple(null, kit.dp(8)); isClickable = true; isFocusable = true; minHeight = kit.dp(48); setOnClickListener { text = "${reset()}%" }; announceAs(); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        fun btn(icon: String, desc: String, click: () -> Unit) = kit.icon(icon, kit.ink, 18).apply {
            contentDescription = desc; setPadding(kit.dp(15), kit.dp(15), kit.dp(15), kit.dp(15)); background = kit.ripple(null, kit.dp(8)); isClickable = true; isFocusable = true; setOnClickListener { click() }; announceAs()
        }
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = kit.dp(40); setPaddingRelative(kit.dp(10), 0, kit.dp(6), 0) }
        row.addView(kit.text(context.getString(R.string.zoom), 14f, kit.ink), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(btn("zoomOut", context.getString(R.string.zoom_out)) { pct.text = "${step(-1)}%" }, LinearLayout.LayoutParams(kit.dp(48), kit.dp(48)))
        row.addView(pct, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(48)))
        row.addView(btn("zoomIn", context.getString(R.string.zoom_in)) { pct.text = "${step(+1)}%" }, LinearLayout.LayoutParams(kit.dp(48), kit.dp(48)))
        row.addView(View(context).apply { setBackgroundColor(kit.line) }, LinearLayout.LayoutParams(1, kit.dp(20)).apply { marginStart = kit.dp(6); marginEnd = kit.dp(4) })
        row.addView(btn("fullscreen", context.getString(R.string.full_screen_menu)) { dismiss(); fullscreen() }, LinearLayout.LayoutParams(kit.dp(48), kit.dp(48)))
        column.addView(row)
    }

    fun divider() { column.addView(View(context).apply { setBackgroundColor(kit.line) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { setMargins(kit.dp(8), kit.dp(5), kit.dp(8), kit.dp(5)) }) }

    /** A collapsible group ("More tools"). Starts closed; the chevron turns when open. */
    fun group(icon: String, label: String, build: LinearLayout.(MenuPopover) -> Unit) {
        val inner = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPaddingRelative(kit.dp(14), 0, 0, 0) }
        val chev = kit.icon("chevron", kit.faint, 16)
        val head = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = kit.dp(48); setPadding(kit.dp(10), 0, kit.dp(10), 0); background = kit.ripple(null, kit.dp(8)); isClickable = true; isFocusable = true; announceAs(); stateDescription = context.getString(R.string.expanded_no)
            addView(kit.icon(icon, kit.ink, 19), LinearLayout.LayoutParams(kit.dp(19), kit.dp(19)).apply { marginEnd = kit.dp(12) })
            addView(kit.text(label, 14f, kit.ink), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(chev, LinearLayout.LayoutParams(kit.dp(16), kit.dp(16)))
            setOnClickListener { val open = inner.visibility != View.VISIBLE; inner.visibility = if (open) View.VISIBLE else View.GONE; chev.setImageDrawable(Icons.get(if (open) "chevronDown" else "chevron", kit.faint)); stateDescription = if (open) context.getString(R.string.expanded_yes) else context.getString(R.string.expanded_no); if (open) column.post { (column.parent as? ScrollView)?.fullScroll(View.FOCUS_DOWN) } }
        }
        column.addView(head); column.addView(inner)
        inner.build(this)
    }

    fun inner(parent: LinearLayout, icon: String, label: String, hint: String? = null, enabled: Boolean = true, checked: Boolean? = null, onClick: () -> Unit) {
        parent.addView(itemView(icon, label, hint, enabled, checked, onClick, parent))
    }

    /** [anchor] is the menu button. In the touch layout the toolbar sits at the bottom, so the card opens upward. */
    fun show(host: View, anchor: View, touchLayout: Boolean, maxHeight: Int, bottomOffset: Int) {
        val w = minOf(kit.dp(320), ((host.width - host.paddingLeft - host.paddingRight) * 0.94f).toInt())
        val card = FrameCard(context, kit).also { it.addView(ScrollView(context).apply { addView(column); isVerticalScrollBarEnabled = false }); it.addView(footer) }
        val pw = PopupWindow(card, w, ViewGroup.LayoutParams.WRAP_CONTENT, true)
        pw.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); pw.elevation = kit.dp(12).toFloat(); pw.isOutsideTouchable = true
        pw.height = ViewGroup.LayoutParams.WRAP_CONTENT
        card.maxHeightPx = maxHeight
        window = pw
        if (touchLayout) {
            // Anchor from the browser view's own left edge, not the window's right edge: a side navigation rail (3-button nav in a rotated phone) would otherwise push the card off-screen.
            val at = IntArray(2); host.getLocationOnScreen(at)
            val rtl = host.layoutDirection == View.LAYOUT_DIRECTION_RTL // the menu sits at the end of the bar: the left, right to left
            pw.showAtLocation(host, Gravity.BOTTOM or Gravity.LEFT, if (rtl) at[0] + host.paddingLeft + kit.dp(8) else (at[0] + host.width - host.paddingRight - w - kit.dp(8)).coerceAtLeast(at[0] + host.paddingLeft), bottomOffset + kit.dp(4))
        }
        else pw.showAsDropDown(anchor, 0, kit.dp(4), Gravity.END)
    }

    /** Card frame: a scrolling list above a pinned footer, capped to [maxHeightPx] in total. */
    private class FrameCard(context: Context, kit: Kit) : LinearLayout(context) {
        var maxHeightPx = Int.MAX_VALUE
        init { orientation = VERTICAL; background = kit.popover(); clipToOutline = true; outlineProvider = android.view.ViewOutlineProvider.BACKGROUND }
        override fun onMeasure(w: Int, h: Int) {
            val list = getChildAt(0); val foot = getChildAt(1)
            foot.measure(w, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            list.measure(w, MeasureSpec.makeMeasureSpec((maxHeightPx - foot.measuredHeight).coerceAtLeast(0), MeasureSpec.AT_MOST))
            setMeasuredDimension(MeasureSpec.getSize(w), list.measuredHeight + foot.measuredHeight)
        }
    }
}

/** What the profile card needs from the browser. */
class ProfileActions(
    val onSwitch: (String) -> Unit, val onEdit: () -> Unit, val onAdd: () -> Unit, val onGuest: () -> Unit, val onManage: () -> Unit,
    val onSignIn: () -> Unit, val onSignOut: () -> Unit, val onSync: () -> Unit, val onTile: (String) -> Unit,
)

/**
 * The profile card under the toolbar avatar, modelled on Chrome's: identity (photo or monogram, name with an edit pencil, email or
 * "Not signed in", one Google button or the account status), the four shortcuts, the other profiles, and the footer (add profile,
 * guest, manage profiles). Every row does something visible.
 */
class ProfileCard(private val context: Context, private val kit: Kit) {
    private var window: PopupWindow? = null
    fun dismiss() { window?.dismiss() }

    private fun lp(w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT) = LinearLayout.LayoutParams(w, h)

    fun show(host: View, anchor: View, book: ProfileRepository, googleAvailable: Boolean, canSync: Boolean, syncStatus: String, touchLayout: Boolean, bottomOffset: Int, maxHeight: Int, act: ProfileActions) {
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(10), kit.dp(10), kit.dp(10), kit.dp(6)) }
        val a = book.active
        val acct = a.account

        // Identity: account name and email on top, then the account actions in one line.
        val head = kit.card(12).apply { background = kit.shape(kit.surfaceCard, kit.radius, kit.line); elevation = kit.dp(1).toFloat() }
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(kit.profileAvatar(a.name, a.color, book.avatarFile(a.id), 48, if (acct != null) kit.accent else 0), LinearLayout.LayoutParams(kit.dp(48), kit.dp(48)).apply { marginEnd = kit.dp(12) })
        val t = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val nameRow = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        nameRow.addView(kit.text(if (acct != null && acct.displayName.isNotBlank()) acct.displayName else a.name, 17f, kit.ink, true, 1), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (!book.isGuest) nameRow.addView(kit.icon("pencil", kit.mute, 18).apply {
            contentDescription = context.getString(R.string.edit_profile); setPadding(kit.dp(15), kit.dp(15), kit.dp(15), kit.dp(15)); background = kit.ripple(null, kit.dp(20)); isClickable = true; isFocusable = true
            setOnClickListener { dismiss(); act.onEdit() }; announceAs()
        }, LinearLayout.LayoutParams(kit.dp(48), kit.dp(48)))
        t.addView(nameRow)
        t.addView(kit.text(when { book.isGuest -> context.getString(R.string.guest_nothing_saved); acct != null -> acct.email; else -> context.getString(R.string.local_not_signed_in) }, 12.5f, kit.mute, false, 1))
        top.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(top)
        val actions = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, kit.dp(8), 0, 0) }
        if (acct == null && googleAvailable && !book.isGuest) {
            actions.addView(kit.smallButton(context.getString(R.string.sign_in_google), primary = true) { dismiss(); act.onSignIn() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        } else if (acct != null) {
            if (canSync) actions.addView(kit.smallButton(context.getString(R.string.sync_word)) { dismiss(); act.onSync() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = kit.dp(8) })
            actions.addView(kit.smallButton(context.getString(R.string.sign_out), danger = true) { dismiss(); act.onSignOut() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        if (actions.childCount > 0) head.addView(actions)
        if (acct != null && canSync) head.addView(kit.text(syncStatus, 11f, kit.faint, false, 1).apply { setPadding(0, kit.dp(4), 0, 0) })
        col.addView(head)

        // Other profiles: a switcher right under the identity, like Chrome's account list.
        val back = book.leaveGuestTarget()
        val others = book.all().filter { it.id != a.id && !(book.isGuest && it.id == back) }
        if (others.isNotEmpty() || book.isGuest) {
            val list = kit.card()
            if (book.isGuest) list.addView(kit.row(kit.icon("user", kit.ink), context.getString(R.string.leave_guest), context.getString(R.string.back_to_profile, book.get(back)?.name ?: book.all().first().name), null) { dismiss(); act.onSwitch(back) })
            others.forEachIndexed { i, p ->
                if (i > 0 || book.isGuest) list.addView(kit.hairline(52))
                list.addView(kit.row(kit.profileAvatar(p.name, p.color, book.avatarFile(p.id), 32, if (p.account != null) kit.accent else 0), p.name, p.account?.email ?: context.getString(R.string.local_profile), null) { dismiss(); act.onSwitch(p.id) })
            }
            col.addView(list, lp().apply { topMargin = kit.dp(8) })
        }

        // Google services: a four-column grid of bundled vector icons (nothing is fetched). Each tile opens the service in a tab.
        col.addView(kit.section(context.getString(R.string.google_services)).apply { setPadding(kit.dp(4), kit.dp(10), kit.dp(4), kit.dp(4)) })
        val sg = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        io.github.mackweb.browser.engine.GoogleServices.all.chunked(io.github.mackweb.browser.engine.GoogleServices.COLUMNS).forEach { row ->
            val r = LinearLayout(context)
            row.forEach { svc ->
                val cell = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, kit.dp(4), 0, kit.dp(3))
                    background = kit.ripple(null, kit.dp(12)); isClickable = true; isFocusable = true; contentDescription = svc.label
                    setOnClickListener { dismiss(); act.onTile("url:${svc.url}") }; announceAs()
                }
                cell.addView(android.widget.ImageView(context).apply { setImageDrawable(ServiceGlyphs.brand(context, svc.id, svc.color)) }, LinearLayout.LayoutParams(kit.dp(34), kit.dp(34)))
                cell.addView(kit.text(svc.label, 11f, kit.ink, false, 1).apply { gravity = Gravity.CENTER; setPadding(0, kit.dp(3), 0, 0) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                r.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            repeat(io.github.mackweb.browser.engine.GoogleServices.COLUMNS - row.size) { r.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f)) }
            sg.addView(r, lp())
        }
        col.addView(kit.card(2).apply { addView(sg) })

        // Add / Guest, then the management link.
        val foot = LinearLayout(context)
        fun chip(label: String, ic: String, go: () -> Unit) {
            val cell = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(kit.dp(6), kit.dp(8), kit.dp(6), kit.dp(8))
                background = kit.ripple(kit.shape(kit.surfaceCard, kit.radius, kit.line)); isClickable = true; isFocusable = true; contentDescription = label
                setOnClickListener { dismiss(); go() }; minimumHeight = kit.dp(48); announceAs()
            }
            cell.addView(kit.icon(ic, kit.ink, 18), LinearLayout.LayoutParams(kit.dp(18), kit.dp(18)).apply { marginEnd = kit.dp(8) })
            cell.addView(kit.text(label, 12.5f, kit.ink, false, 1))
            foot.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (foot.childCount > 0) marginStart = kit.dp(8) })
        }
        chip(context.getString(R.string.add_account_profile), "userAdd") { act.onAdd() }
        if (!book.isGuest) chip(context.getString(R.string.guest), "guest") { act.onGuest() }
        col.addView(foot, lp().apply { topMargin = kit.dp(8) })
        col.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER; setPadding(0, kit.dp(9), 0, kit.dp(9)); background = kit.ripple(null, kit.dp(10)); isClickable = true; isFocusable = true; contentDescription = context.getString(R.string.manage_profiles)
            addView(kit.icon("settings", kit.accent, 16), LinearLayout.LayoutParams(kit.dp(16), kit.dp(16)).apply { marginEnd = kit.dp(8) })
            addView(kit.text(context.getString(R.string.manage_profiles), 13f, kit.accent, true, 1))
            setOnClickListener { dismiss(); act.onManage() }; minimumHeight = kit.dp(48); announceAs()
        }, lp().apply { topMargin = kit.dp(2) })

        val scroll = CappedScroll(context).apply { addView(col); maxHeightPx = maxHeight }
        val card = android.widget.FrameLayout(context).apply {
            background = kit.shape(kit.surfaceCanvas, kit.popRadius, kit.line); clipToOutline = true; outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            addView(scroll)
        }
        val cardWidth = io.github.mackweb.browser.engine.ProfileCardSizing.width(host.width - host.paddingLeft - host.paddingRight, kit.dp(400))
        val pw = PopupWindow(card, cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT, true)
        pw.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); pw.elevation = kit.dp(16).toFloat(); pw.isOutsideTouchable = true
        window = pw
        if (touchLayout) {
            // Anchor from the browser view's own left edge, not the window's right edge: a side navigation rail (3-button nav in a rotated phone) would otherwise push the card off-screen.
            val at = IntArray(2); host.getLocationOnScreen(at)
            val rtl = host.layoutDirection == View.LAYOUT_DIRECTION_RTL
            pw.showAtLocation(host, Gravity.BOTTOM or Gravity.LEFT, if (rtl) at[0] + host.paddingLeft + kit.dp(8) else (at[0] + host.width - host.paddingRight - cardWidth - kit.dp(8)).coerceAtLeast(at[0] + host.paddingLeft), bottomOffset + kit.dp(4))
        }
        else pw.showAsDropDown(anchor, 0, kit.dp(4), Gravity.END)
        kit.animateIn(card, !touchLayout)
    }
}

/** What the Shields card shows and changes for one site. */
class ShieldsState(
    val host: String, val blockedHere: Int, val blockedToday: Int, val stripped: Int, val mode: ShieldsMode,
    val desktop: Boolean, val popups: Boolean,
    val globalMode: ShieldsMode = ShieldsMode.STANDARD, val favicon: android.graphics.Bitmap? = null,
    val sponsorOn: Boolean = false, val filterEngine: String = "",
    /** Whether banners are hidden on this site at a given mode: the switch follows the mode picked in the card. */
    val cookies: (ShieldsMode) -> Boolean = { it.strictLike },
    /** Whether fingerprinting protection is on here at a given mode; null on sites where it never is, which hides the switch. */
    val fingerprint: ((ShieldsMode) -> Boolean)? = null,
    /** Whether third-party cookies are blocked here at a given mode unless the site is allowed; where not, the switch is hidden. */
    val cookiesBlocked: (ShieldsMode) -> Boolean = { false },
    val thirdPartyAllowed: Boolean = false,
)

/** The per-site Shields switch: Shields down = Off for this site; Shields up again returns to the global default (Standard if that is Off). Pure. */
object ShieldsSwitch {
    fun isUp(mode: ShieldsMode) = mode != ShieldsMode.OFF
    fun modeAfterToggle(up: Boolean, globalDefault: ShieldsMode): ShieldsMode =
        if (!up) ShieldsMode.OFF else globalDefault.takeIf { it != ShieldsMode.OFF } ?: ShieldsMode.STANDARD
    /** Only a real change reloads the page. */
    fun needsReload(before: ShieldsMode, after: ShieldsMode) = before != after
}

/**
 * The per-site Shields card: header (icon, host, "Shields up/down for this site", Switch), the blocked-count pill, a collapsed
 * "Advanced options" block (mode, extras, all settings) and a muted footer. Anchored top-right on wide windows, a bottom sheet on phones.
 */
object ShieldsCard {
    private var shown: java.lang.ref.WeakReference<Dialog>? = null
    fun dismiss() { shown?.get()?.takeIf { it.isShowing }?.dismiss(); shown = null }

    fun show(context: Context, kit: Kit, st: ShieldsState, onMode: (ShieldsMode) -> Unit, onDesktop: (Boolean) -> Unit, onPopups: (Boolean) -> Unit, onSettings: () -> Unit, onSiteSettings: () -> Unit, onLearnMore: () -> Unit = onSettings, onCookies: (Boolean) -> Unit = {}, onFingerprint: (Boolean) -> Unit = {}, onThirdParty: (Boolean) -> Unit = {}) {
        var mode = st.mode
        val dialog = Dialog(context)
        shown = java.lang.ref.WeakReference(dialog)
        val dm = context.resources.displayMetrics
        val wide = dm.widthPixels / dm.density >= 600f && dm.widthPixels > dm.heightPixels
        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(16), kit.dp(16), kit.dp(16), kit.dp(14)) }
        val matchW = ViewGroup.LayoutParams.MATCH_PARENT; val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

        // header
        val icon: View = st.favicon?.let { b -> android.widget.ImageView(context).apply { setImageBitmap(b); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER; background = kit.shape(kit.surfacePill, kit.dp(10)); setPadding(kit.dp(6), kit.dp(6), kit.dp(6), kit.dp(6)) } }
            ?: kit.text(st.host.removePrefix("www.").firstOrNull()?.uppercase() ?: "\uD83C\uDF10", 17f, kit.accent, true).apply { gravity = Gravity.CENTER; background = kit.shape(kit.surfacePill, kit.dp(10)) }
        val hostText = kit.text(st.host, 17f, kit.ink, true, 1).apply { ellipsize = TextUtils.TruncateAt.MIDDLE; isAccessibilityHeading = true }
        val status = kit.text("", 13f, kit.mute, false, 1)
        val sw = android.widget.Switch(context).apply {
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = android.content.res.ColorStateList(states, intArrayOf(kit.accent, kit.faint))
            trackTintList = android.content.res.ColorStateList(states, intArrayOf((kit.accent and 0x00FFFFFF) or 0x66000000, kit.surfacePill))
            contentDescription = context.getString(R.string.shields_for, st.host)
        }
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(icon, LinearLayout.LayoutParams(kit.dp(40), kit.dp(40)).apply { marginEnd = kit.dp(12) })
        header.addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(hostText); addView(status) }, LinearLayout.LayoutParams(0, wrap, 1f))
        sw.minHeight = kit.dp(48); sw.minWidth = kit.dp(48)
        header.addView(sw, LinearLayout.LayoutParams(wrap, wrap).apply { marginStart = kit.dp(8) })
        root.addView(header, LinearLayout.LayoutParams(matchW, wrap).apply { bottomMargin = kit.dp(14) })

        // blocked-count pill
        val pill = kit.text("", 14f, kit.ink).apply { background = kit.shape(kit.surfacePill, kit.radius); setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(12)) }
        root.addView(pill, LinearLayout.LayoutParams(matchW, wrap).apply { bottomMargin = kit.dp(12) })
        // Outside "Advanced options": one tap when a site breaks without its cookies.
        val thirdPartyRow = kit.toggleRow(context.getString(R.string.allow_third_party), context.getString(R.string.allow_third_party_note), st.thirdPartyAllowed, onThirdParty, kit.icon("key", kit.mute))
        root.addView(thirdPartyRow, LinearLayout.LayoutParams(matchW, wrap))
        root.addView(kit.hairline())

        // advanced options (collapsed)
        var expanded = ShieldsPopupText.ADVANCED_DEFAULT_EXPANDED
        val chevron = kit.icon("chevron", kit.mute, 18)
        val advHead = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = kit.dp(48); isClickable = true; isFocusable = true; background = kit.ripple(null)
            contentDescription = context.getString(R.string.advanced_options)
            addView(kit.icon("gear", kit.mute, 20), LinearLayout.LayoutParams(kit.dp(20), kit.dp(20)).apply { marginEnd = kit.dp(12) })
            addView(kit.text(context.getString(R.string.advanced_options), 14f, kit.ink, true), LinearLayout.LayoutParams(0, wrap, 1f))
            addView(chevron, LinearLayout.LayoutParams(kit.dp(18), kit.dp(18)))
        }
        val adv = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPadding(0, 0, 0, kit.dp(6)) }
        val note = kit.text("", 12f, kit.mute).apply { setPadding(kit.dp(2), kit.dp(8), kit.dp(2), kit.dp(8)) }
        fun describe() { note.text = when (mode) {
            ShieldsMode.STANDARD -> context.getString(R.string.shields_standard_note)
            ShieldsMode.STRICT -> context.getString(R.string.shields_strict_short)
            ShieldsMode.MAXIMUM -> context.getString(R.string.shields_maximum_short)
            ShieldsMode.OFF -> context.getString(R.string.shields_down_note)
        } }
        val modes = ShieldsMode.entries.filter { it != ShieldsMode.OFF }
        val segHolder = android.widget.FrameLayout(context)
        var refreshRef: () -> Unit = {}
        fun buildSeg() {
            segHolder.removeAllViews()
            segHolder.addView(kit.segmented(modes.map { it.words(context) }, modes.indexOf(mode)) { i -> val m = modes[i]; mode = m; refreshRef(); onMode(m) })
        }
        adv.addView(kit.text(context.getString(R.string.mode_for_site), 12f, kit.mute).apply { setPaddingRelative(kit.dp(2), kit.dp(10), 0, kit.dp(6)) })
        adv.addView(segHolder); adv.addView(note)
        val cookieRow = android.widget.FrameLayout(context)
        val fingerprintRow = android.widget.FrameLayout(context)
        fun buildFingerprintRow() {
            fingerprintRow.removeAllViews()
            val on = st.fingerprint ?: return
            fingerprintRow.addView(kit.toggleRow(context.getString(R.string.fingerprint_protection), context.getString(R.string.fingerprint_short), on(mode), onFingerprint, kit.icon("shield", kit.mute)))
        }
        fun buildCookieRow() {
            cookieRow.removeAllViews()
            cookieRow.addView(kit.toggleRow(context.getString(R.string.hide_cookie_banners), context.getString(R.string.hide_cookie_short), st.cookies(mode), onCookies, kit.icon("popup", kit.mute)))
        }
        val extras = kit.card().apply {
            addView(cookieRow)
            addView(fingerprintRow)
            addView(kit.hairline(12))
            addView(kit.row(kit.icon("play", kit.mute), "SponsorBlock", if (st.sponsorOn) context.getString(R.string.sponsor_on) else context.getString(R.string.sponsor_off), null) { dialog.dismiss(); onSettings() })
            addView(kit.hairline(12))
            addView(kit.row(kit.icon("shield", kit.mute), context.getString(R.string.filter_lists), st.filterEngine.ifEmpty { context.getString(R.string.built_in_lists) }, null) { dialog.dismiss(); onSettings() })
            addView(kit.hairline(12))
            addView(kit.toggleRow(context.getString(R.string.desktop_site), context.getString(R.string.desktop_site_note), st.desktop, onDesktop, kit.icon("layout", kit.mute)))
            addView(kit.hairline(12))
            addView(kit.toggleRow(context.getString(R.string.allow_popups), context.getString(R.string.allow_popups_note), st.popups, onPopups, kit.icon("popup", kit.mute)))
            addView(kit.hairline(12))
            addView(kit.row(kit.icon("lock", kit.mute), context.getString(R.string.all_site_permissions), context.getString(R.string.all_site_permissions_note), null) { dialog.dismiss(); onSiteSettings() })
        }
        adv.addView(extras, LinearLayout.LayoutParams(matchW, wrap).apply { topMargin = kit.dp(10) })
        adv.addView(kit.row(kit.icon("settings", kit.accent), context.getString(R.string.open_shields_settings), null, null) { dialog.dismiss(); onSettings() }, LinearLayout.LayoutParams(matchW, wrap).apply { topMargin = kit.dp(6) })
        root.addView(advHead); root.addView(adv)
        root.addView(kit.hairline())

        // footer
        val footer = TextView(context).apply { textSize = 12f; gravity = Gravity.CENTER; setTextColor(kit.mute); setPadding(kit.dp(4), kit.dp(12), kit.dp(4), kit.dp(2)); movementMethod = android.text.method.LinkMovementMethod.getInstance(); highlightColor = Color.TRANSPARENT }
        root.addView(footer, LinearLayout.LayoutParams(matchW, wrap))

        fun refresh() {
            val up = ShieldsSwitch.isUp(mode)
            sw.setOnCheckedChangeListener(null); sw.isChecked = up
            sw.setOnCheckedChangeListener { _, v -> mode = ShieldsSwitch.modeAfterToggle(v, st.globalMode); onMode(mode); refresh() }
            // "Shields up for this site", with the word for up or down in bold wherever the language puts it.
            val word = context.getString(if (up) R.string.shields_up else R.string.shields_down)
            val line = context.getString(R.string.shields_status, word)
            val at = line.indexOf(word).coerceAtLeast(0)
            status.text = SpannableString(line).apply { setSpan(StyleSpan(Typeface.BOLD), at, at + word.length, 0); setSpan(ForegroundColorSpan(kit.ink), at, at + word.length, 0) }
            if (up) {
                val count = st.blockedHere.coerceAtLeast(0)
                val words = context.resources.getQuantityString(R.plurals.shields_blocked_rest, count, count)
                val n = count.toString()
                val from = words.indexOf(n).coerceAtLeast(0); val to = (from + n.length).coerceAtMost(words.length)
                pill.text = SpannableString(words).apply { setSpan(StyleSpan(Typeface.BOLD), from, to, 0); setSpan(ForegroundColorSpan(kit.accent), from, to, 0); setSpan(RelativeSizeSpan(1.25f), from, to, 0) }
                pill.setTextColor(kit.ink)
            } else { pill.text = context.getString(R.string.shields_off_note); pill.setTextColor(kit.mute) }
            buildCookieRow(); cookieRow.visibility = if (up) View.VISIBLE else View.GONE; buildFingerprintRow(); fingerprintRow.visibility = cookieRow.visibility; buildSeg(); segHolder.alpha = if (up) 1f else .45f
            describe()
            thirdPartyRow.visibility = if (up && st.cookiesBlocked(mode)) View.VISIBLE else View.GONE
            val msg = context.getString(if (up) R.string.shields_footer_up else R.string.shields_footer_down) + " "
            footer.text = SpannableString(msg + context.getString(R.string.learn_more)).apply {
                val s = msg.length; val e = length
                setSpan(UnderlineSpan(), s, e, 0); setSpan(ForegroundColorSpan(kit.ink), s, e, 0)
                setSpan(object : ClickableSpan() { override fun onClick(v: View) { dialog.dismiss(); onLearnMore() }; override fun updateDrawState(ds: android.text.TextPaint) { ds.isUnderlineText = true; ds.color = kit.ink } }, s, e, 0)
            }
        }
        fun applyExpanded() { adv.visibility = if (expanded) View.VISIBLE else View.GONE; chevron.setImageDrawable(Icons.get("chevronDown", kit.mute)); chevron.rotation = if (expanded) 180f else 0f; advHead.stateDescription = if (expanded) context.getString(R.string.expanded_yes) else context.getString(R.string.expanded_no) }
        advHead.announceAs()
        advHead.setOnClickListener { expanded = !expanded; applyExpanded() }
        refreshRef = { refresh() }; refresh(); applyExpanded()

        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val scroll = CappedScroll(context).apply { maxHeightPx = (dm.heightPixels * (if (wide) 0.86f else 0.86f)).toInt(); addView(root) }
        dialog.setContentView(scroll)
        dialog.window?.apply {
            setBackgroundDrawable(kit.popover().also { it.cornerRadius = kit.dp(20).toFloat() })
            setDimAmount(if (wide) 0.12f else 0.35f)
            if (wide) {
                setGravity(Gravity.TOP or Gravity.END)
                attributes = attributes.apply { x = kit.dp(72); y = kit.dp(104) }
                setLayout(kit.dp(380), wrap)
            } else {
                setGravity(Gravity.BOTTOM)
                attributes = attributes.apply { y = kit.dp(8) }
                setLayout(minOf(kit.dp(412), (dm.widthPixels * 0.94f).toInt()), wrap)
            }
        }
        dialog.show()
    }
}
