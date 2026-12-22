package io.github.mackdex.browser.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import io.github.mackdex.browser.shields.ShieldsMode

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
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = kit.dp(36); setPadding(kit.dp(10), 0, kit.dp(10), 0)
            alpha = if (enabled) 1f else .4f
            addView(kit.icon(icon, kit.ink, 19), LinearLayout.LayoutParams(kit.dp(19), kit.dp(19)).apply { marginEnd = kit.dp(12) })
            addView(kit.text(label, 14f, kit.ink, false, 1), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (checked == true) addView(kit.icon("check", kit.accent, 16), LinearLayout.LayoutParams(kit.dp(16), kit.dp(16)).apply { marginStart = kit.dp(8) })
            if (hint != null) addView(kit.text(hint, 12f, kit.faint, false, 1).apply { setPadding(kit.dp(14), 0, 0, 0) })
            background = kit.ripple(null, kit.dp(8))
            isClickable = enabled; isFocusable = enabled
            if (enabled) setOnClickListener { dismiss(); onClick() }
        }

    /** A row of icon buttons (back, forward, reload, bookmark...). Disabled ones are dimmed. */
    fun iconRow(items: List<Triple<String, String, Pair<Boolean, () -> Unit>>>) {
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER; setPadding(0, kit.dp(2), 0, kit.dp(2)) }
        for ((icon, desc, st) in items) {
            row.addView(kit.icon(icon, kit.ink, 20).apply {
                contentDescription = desc; alpha = if (st.first) 1f else .35f; setPadding(kit.dp(10), kit.dp(10), kit.dp(10), kit.dp(10))
                background = kit.ripple(null, kit.dp(10)); isClickable = st.first; isFocusable = st.first
                if (st.first) setOnClickListener { dismiss(); st.second() }
            }, LinearLayout.LayoutParams(0, kit.dp(44), 1f))
        }
        column.addView(row)
        divider()
    }

    /** Label, minus, percent, plus and a full-screen button, all in one line. [step] returns the new percent. */
    fun zoomRow(percent: Int, step: (Int) -> Int, reset: () -> Int, fullscreen: () -> Unit) {
        val pct = kit.text("$percent%", 13f, kit.ink, true).apply { gravity = Gravity.CENTER; minWidth = kit.dp(48); contentDescription = "Reset zoom"
            background = kit.ripple(null, kit.dp(8)); isClickable = true; setOnClickListener { text = "${reset()}%" } }
        fun btn(icon: String, desc: String, click: () -> Unit) = kit.icon(icon, kit.ink, 18).apply {
            contentDescription = desc; setPadding(kit.dp(9), kit.dp(9), kit.dp(9), kit.dp(9)); background = kit.ripple(null, kit.dp(8)); isClickable = true; isFocusable = true; setOnClickListener { click() }
        }
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = kit.dp(40); setPadding(kit.dp(10), 0, kit.dp(6), 0) }
        row.addView(kit.text("Zoom", 14f, kit.ink), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(btn("zoomOut", "Zoom out") { pct.text = "${step(-1)}%" }, LinearLayout.LayoutParams(kit.dp(36), kit.dp(36)))
        row.addView(pct, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(36)))
        row.addView(btn("zoomIn", "Zoom in") { pct.text = "${step(+1)}%" }, LinearLayout.LayoutParams(kit.dp(36), kit.dp(36)))
        row.addView(View(context).apply { setBackgroundColor(kit.line) }, LinearLayout.LayoutParams(1, kit.dp(20)).apply { marginStart = kit.dp(6); marginEnd = kit.dp(4) })
        row.addView(btn("fullscreen", "Full screen") { dismiss(); fullscreen() }, LinearLayout.LayoutParams(kit.dp(36), kit.dp(36)))
        column.addView(row)
    }

    fun divider() { column.addView(View(context).apply { setBackgroundColor(kit.line) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { setMargins(kit.dp(8), kit.dp(5), kit.dp(8), kit.dp(5)) }) }

    /** A collapsible group ("More tools"). Starts closed; the chevron turns when open. */
    fun group(icon: String, label: String, build: LinearLayout.(MenuPopover) -> Unit) {
        val inner = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPadding(kit.dp(14), 0, 0, 0) }
        val chev = kit.icon("chevron", kit.faint, 16)
        val head = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = kit.dp(36); setPadding(kit.dp(10), 0, kit.dp(10), 0); background = kit.ripple(null, kit.dp(8)); isClickable = true; isFocusable = true
            addView(kit.icon(icon, kit.ink, 19), LinearLayout.LayoutParams(kit.dp(19), kit.dp(19)).apply { marginEnd = kit.dp(12) })
            addView(kit.text(label, 14f, kit.ink), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(chev, LinearLayout.LayoutParams(kit.dp(16), kit.dp(16)))
            setOnClickListener { val open = inner.visibility != View.VISIBLE; inner.visibility = if (open) View.VISIBLE else View.GONE; chev.rotation = if (open) 90f else 0f; if (open) column.post { (column.parent as? ScrollView)?.fullScroll(View.FOCUS_DOWN) } }
        }
        column.addView(head); column.addView(inner)
        inner.build(this)
    }

    fun inner(parent: LinearLayout, icon: String, label: String, hint: String? = null, enabled: Boolean = true, checked: Boolean? = null, onClick: () -> Unit) {
        parent.addView(itemView(icon, label, hint, enabled, checked, onClick, parent))
    }

    /** [anchor] is the menu button. In the touch layout the toolbar sits at the bottom, so the card opens upward. */
    fun show(host: View, anchor: View, touchLayout: Boolean, maxHeight: Int, bottomOffset: Int) {
        val w = minOf(kit.dp(320), (host.width * 0.94f).toInt())
        val card = FrameCard(context, kit).also { it.addView(ScrollView(context).apply { addView(column); isVerticalScrollBarEnabled = false }); it.addView(footer) }
        val pw = PopupWindow(card, w, ViewGroup.LayoutParams.WRAP_CONTENT, true)
        pw.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); pw.elevation = kit.dp(12).toFloat(); pw.isOutsideTouchable = true
        pw.height = ViewGroup.LayoutParams.WRAP_CONTENT
        card.maxHeightPx = maxHeight
        window = pw
        if (touchLayout) pw.showAtLocation(host, Gravity.BOTTOM or Gravity.END, kit.dp(8), bottomOffset + kit.dp(4))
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
    val onSwitch: (String) -> Unit, val onNewLocal: () -> Unit, val onGuest: () -> Unit, val onManage: () -> Unit,
    val onSignIn: (Provider, Boolean) -> Unit, val onSignOut: () -> Unit, val onTile: (String) -> Unit,
    val onConnectWeb: (WebProvider) -> Unit = {}, val onDisconnectWeb: (WebProvider) -> Unit = {},
)

/**
 * The profile card under the toolbar avatar, on a 4 dp grid: identity banner (photo or monogram, name, provider pill, email), the account
 * actions, a 2 x 2 grid of shortcuts, the profile switcher. Signing in opens the provider's real page in a tab of this profile.
 */
class ProfileCard(private val context: Context, private val kit: Kit) {
    private var window: PopupWindow? = null
    fun dismiss() { window?.dismiss() }

    private fun lp(w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT) = LinearLayout.LayoutParams(w, h)

    private fun providerBadge(p: WebProvider, size: Int): View = android.widget.ImageView(context).apply {
        setImageDrawable(ProviderMarks.of(context, p, kit.dark)); setPadding(kit.dp(size / 5), kit.dp(size / 5), kit.dp(size / 5), kit.dp(size / 5))
        background = kit.shape(if (p == WebProvider.APPLE && kit.dark) 0xFF2A2A2E.toInt() else Color.WHITE, kit.dp(size / 3), kit.line)
        layoutParams = LinearLayout.LayoutParams(kit.dp(size), kit.dp(size))
    }

    fun show(host: View, anchor: View, book: ProfileBook, auth: AuthManager?, web: AccountSessionManager?, touchLayout: Boolean, bottomOffset: Int, maxHeight: Int, act: ProfileActions) {
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(12), kit.dp(12), kit.dp(12), kit.dp(12)) }
        val a = book.active
        val acct = a.account
        val signedProvider = WebProvider.entries.firstOrNull { it.label == acct?.provider }

        // Identity banner
        val head = kit.card(16).apply { background = kit.shape(kit.surfaceCard, kit.radius, kit.line); elevation = kit.dp(1).toFloat() }
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(kit.profileAvatar(a.name, a.color, book.avatarFile(a.id), 64, if (acct != null) kit.accent else 0), LinearLayout.LayoutParams(kit.dp(64), kit.dp(64)).apply { marginEnd = kit.dp(16) })
        val t = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        t.addView(kit.text(if (acct != null && acct.name.isNotBlank()) acct.name else a.name, 18f, kit.ink, true, 1))
        val pill = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, kit.dp(4), 0, 0) }
        pill.addView(kit.badge(when { book.isGuest -> "Guest"; acct != null -> acct.provider; else -> "Not signed in" }, if (acct != null) kit.accent else kit.mute, if (acct != null) kit.accentSoft else kit.surfacePill))
        t.addView(pill)
        if (acct != null && acct.email.isNotBlank()) t.addView(kit.text(acct.email, 12.5f, kit.mute, false, 1).apply { setPadding(0, kit.dp(4), 0, 0) })
        else t.addView(kit.text(if (book.isGuest) "Nothing is saved" else "Profile: ${a.name}", 12.5f, kit.mute, false, 1).apply { setPadding(0, kit.dp(4), 0, 0) })
        top.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(top)
        if (!book.isGuest) {
            val actions = LinearLayout(context).apply { setPadding(0, kit.dp(12), 0, 0) }
            actions.addView(kit.smallButton("Manage profiles", primary = true) { dismiss(); act.onManage() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(36)).apply { marginEnd = kit.dp(8) })
            if (acct != null) actions.addView(kit.smallButton("Sign out", primary = false) { dismiss(); act.onSignOut() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(36)))
            head.addView(actions)
        }
        col.addView(head)

        // Sign in / connected accounts
        // One Google entry only: with the Android account sheet configured, an unsigned profile gets that row below and no web Google row.
        val googleNative = auth?.available(Provider.GOOGLE) == true
        val webList = WebProvider.entries.filter { !(it == WebProvider.GOOGLE && googleNative && acct == null && web?.state(a.id, it) != WebSessionState.SESSION_ACTIVE) }
        if (!book.isGuest && web != null && webList.isNotEmpty()) {
            val connected = WebProvider.entries.filter { web.state(a.id, it) == WebSessionState.SESSION_ACTIVE }
            col.addView(kit.section(if (connected.isEmpty()) "Sign in" else "Accounts"))
            val box = kit.card()
            webList.forEachIndexed { i, p ->
                val on = p in connected
                val trailing: View? = if (on) kit.smallButton("Disconnect", danger = true) { dismiss(); act.onDisconnectWeb(p) } else null
                val r = kit.row(providerBadge(p, 32), if (on) "${p.label} account" else if (p == WebProvider.GOOGLE && googleNative) "Sign in on Google web" else "Sign in with ${p.label}", if (on) "Signed in · stays in this profile" else if (p == WebProvider.GOOGLE && googleNative) "Optional: Gmail, Meet and Docs open signed in here" else "Opens ${p.label}\u2019s sign-in page here", trailing) { dismiss(); act.onConnectWeb(p) }
                if (on) ((r.getChildAt(1) as? LinearLayout)?.getChildAt(1) as? TextView)?.setTextColor(kit.ok)
                if (i > 0) box.addView(kit.hairline(56)); box.addView(r)
            }
            col.addView(box)
        }

        // 2 x 2 shortcuts
        col.addView(kit.section("Quick access"))
        val grid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val items = listOf(Triple("key", "Passwords & Autofill", "autofill"), Triple("history", "History", "history"), Triple("download", "Downloads", "downloads"), Triple("settings", "Settings", "settings"))
        items.chunked(2).forEachIndexed { ri, pair ->
            val rowV = LinearLayout(context)
            pair.forEachIndexed { ci, (ic, label, key) ->
                val cell = LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(12), 0, kit.dp(8), 0)
                    background = kit.ripple(kit.shape(kit.surfaceCard, kit.radius, kit.line)); isClickable = true; isFocusable = true
                    setOnClickListener { dismiss(); act.onTile(key) }
                }
                cell.addView(kit.icon(ic, kit.accent, 20), LinearLayout.LayoutParams(kit.dp(20), kit.dp(20)).apply { marginEnd = kit.dp(8) })
                cell.addView(kit.text(label, 12.5f, kit.ink, false, 1), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                rowV.addView(cell, LinearLayout.LayoutParams(0, kit.dp(52), 1f).apply { if (ci > 0) marginStart = kit.dp(8) })
            }
            grid.addView(rowV, lp().apply { if (ri > 0) topMargin = kit.dp(8) })
        }
        col.addView(grid)

        // Switch profile
        col.addView(kit.section("Profiles"))
        val list = kit.card()
        if (book.isGuest) list.addView(kit.row(kit.icon("user", kit.ink), "Leave guest session", "Back to ${book.all().first().name}", null) { dismiss(); act.onSwitch(ProfileBook.DEFAULT) })
        book.all().forEachIndexed { i, p ->
            val active = p.id == book.activeId && !book.isGuest
            if (i > 0 || book.isGuest) list.addView(kit.hairline(52))
            list.addView(kit.row(kit.profileAvatar(p.name, p.color, book.avatarFile(p.id), 32, if (p.account != null) p.color else 0), p.name, if (active) "Current profile" else p.account?.let { "${it.provider} · ${it.email.ifBlank { it.name }}" } ?: "Not signed in",
                if (active) kit.icon("check", kit.accent, 18) else null) { dismiss(); if (!active) act.onSwitch(p.id) })
        }
        col.addView(list)

        // Native identity sign-in: only when a client ID is configured
        val anyIdentity = Provider.entries.any { auth?.available(it) == true }
        if (anyIdentity && acct == null) {
            col.addView(kit.section("Sign in with Android"))
            val accts = kit.card()
            val ready = Provider.entries.filter { auth?.available(it) == true }
            ready.forEachIndexed { i, p ->
                val wp = WebProvider.entries.first { it.label == p.label }
                accts.addView(kit.row(providerBadge(wp, 32), "Continue with ${p.label}", "Android account sheet", null) { dismiss(); act.onSignIn(p, false) })
                if (i < ready.lastIndex) accts.addView(kit.hairline(56))
            }
            col.addView(accts)
        }

        col.addView(kit.card().apply {
            addView(kit.row(kit.icon("userAdd", kit.ink), "Create local profile", null, null) { dismiss(); act.onNewLocal() })
            if (!book.isGuest) { addView(kit.hairline(52)); addView(kit.row(kit.icon("guest", kit.ink), "Browse as guest", "Cleared when you leave", null) { dismiss(); act.onGuest() }) }
        }, lp().apply { topMargin = kit.dp(12) })

        val scroll = CappedScroll(context).apply { addView(col); maxHeightPx = maxHeight }
        val card = android.widget.FrameLayout(context).apply {
            background = kit.shape(kit.surfaceCanvas, kit.popRadius, kit.line); clipToOutline = true; outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            addView(scroll)
        }
        val pw = PopupWindow(card, minOf(kit.dp(360), (host.width * 0.94f).toInt()), ViewGroup.LayoutParams.WRAP_CONTENT, true)
        pw.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); pw.elevation = kit.dp(16).toFloat(); pw.isOutsideTouchable = true
        window = pw
        if (touchLayout) pw.showAtLocation(host, Gravity.BOTTOM or Gravity.END, kit.dp(8), bottomOffset + kit.dp(4))
        else pw.showAsDropDown(anchor, 0, kit.dp(4), Gravity.END)
        kit.animateIn(card, !touchLayout)
    }
}

/** What the Shields card shows and changes for one site. */
class ShieldsState(
    val host: String, val blockedHere: Int, val blockedToday: Int, val stripped: Int, val mode: ShieldsMode,
    val desktop: Boolean, val popups: Boolean,
)

/** The per-site Shields card: counter, a master switch, Standard / Strict / Off, and two site toggles. No engine jargon here. */
object ShieldsCard {
    fun show(context: Context, kit: Kit, st: ShieldsState, onMode: (ShieldsMode) -> Unit, onDesktop: (Boolean) -> Unit, onPopups: (Boolean) -> Unit, onSettings: () -> Unit, onSiteSettings: () -> Unit) {
        var mode = st.mode
        val dialog = Dialog(context)
        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(20), kit.dp(18), kit.dp(20), kit.dp(10)) }
        root.addView(kit.text(st.host, 12.5f, kit.mute, false, 1))
        val big = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, kit.dp(4), 0, kit.dp(2)) }
        val count = kit.text(st.blockedHere.toString(), 44f, kit.accent, true)
        big.addView(count)
        big.addView(kit.text("trackers & ads\nblocked on this page", 13f, kit.ink).apply { setPadding(kit.dp(12), 0, 0, 0) })
        root.addView(big)
        root.addView(kit.text("${st.blockedToday} blocked today  ·  ${st.stripped} tracking links cleaned", 12f, kit.mute).apply { setPadding(0, 0, 0, kit.dp(12)) })
        val note = kit.text("", 12f, kit.mute).apply { setPadding(kit.dp(2), kit.dp(8), kit.dp(2), kit.dp(6)) }
        fun describe() {
            note.text = when (mode) {
                ShieldsMode.STANDARD -> "Blocks known ads and third-party trackers."
                ShieldsMode.STRICT -> "Also blocks social widgets, session replay and third-party cookies. Some sites may not work."
                ShieldsMode.OFF -> "Nothing is blocked on this site."
            }
            count.setTextColor(if (mode == ShieldsMode.OFF) kit.mute else kit.accent)
        }
        val sumSub = kit.text("", 12f, kit.mute, false, 1)
        val summary = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(12), kit.dp(10), kit.dp(12), kit.dp(10))
            addView(kit.icon("shield", kit.accent), LinearLayout.LayoutParams(kit.dp(24), kit.dp(24)).apply { marginEnd = kit.dp(12) })
            addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(kit.text("Block trackers & ads", 14f, kit.ink, true)); addView(sumSub) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        val refresh = { sumSub.text = if (mode == ShieldsMode.OFF) "Off for ${st.host}" else "On for ${st.host} · ${mode.label}" }
        root.addView(kit.card().apply { addView(summary) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = kit.dp(10) })
        val seg = segmented(kit, mode) { m -> mode = m; describe(); refresh(); onMode(m) }
        root.addView(seg); root.addView(note)
        val sites = kit.card().apply {
            addView(kit.toggleRow("Desktop site", "Ask this site for its desktop layout", st.desktop, onDesktop, kit.icon("layout", kit.mute)))
            addView(kit.hairline(12))
            addView(kit.toggleRow("Allow pop-ups", "Let this site open new windows", st.popups, onPopups, kit.icon("popup", kit.mute)))
        }
        root.addView(sites)
        val foot = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, kit.dp(10), 0, 0) }
        foot.addView(kit.smallButton("All site permissions") { dialog.dismiss(); onSiteSettings() })
        foot.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        foot.addView(kit.smallButton("Shields settings") { dialog.dismiss(); onSettings() })
        root.addView(foot)
        describe(); refresh()
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dialog.setContentView(ScrollView(context).apply { addView(root) })
        dialog.window?.apply {
            setBackgroundDrawable(kit.popover())
            setLayout(minOf(kit.dp(380), (context.resources.displayMetrics.widthPixels * 0.92f).toInt()), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
    }

    private fun segmented(kit: Kit, mode: ShieldsMode, onPick: (ShieldsMode) -> Unit) =
        kit.segmented(ShieldsMode.entries.map { it.label }, mode.ordinal) { onPick(ShieldsMode.entries[it]) }
}
