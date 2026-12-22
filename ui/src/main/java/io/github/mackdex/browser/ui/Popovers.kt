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

/** The profile card under the toolbar avatar: identity header, quick tiles, profile switcher, account sign-in. Local only: it says so. */
class ProfileCard(private val context: Context, private val kit: Kit) {
    private var window: PopupWindow? = null
    fun dismiss() { window?.dismiss() }

    fun show(host: View, anchor: View, book: ProfileBook, auth: AuthManager?, web: AccountSessionManager?, touchLayout: Boolean, bottomOffset: Int, maxHeight: Int, act: ProfileActions) {
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(12), kit.dp(12), kit.dp(12), kit.dp(14)) }
        val a = book.active
        val acct = a.account
        // Header card
        val head = kit.card(14).apply { background = kit.shape(kit.surfaceCard, kit.radius, kit.line); elevation = kit.dp(1).toFloat() }
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(kit.profileAvatar(a.name, a.color, book.avatarFile(a.id), 60, if (acct != null) kit.accent else 0), LinearLayout.LayoutParams(kit.dp(60), kit.dp(60)).apply { marginEnd = kit.dp(14) })
        val t = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        t.addView(kit.text(a.name, 18f, kit.ink, true, 1))
        val sub = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, kit.dp(3), 0, 0) }
        sub.addView(kit.badge(when { book.isGuest -> "Guest"; acct != null -> acct.provider; else -> "Local" }, if (acct != null) kit.accent else kit.mute, if (acct != null) kit.accentSoft else kit.surfacePill))
        if (acct != null && acct.email.isNotBlank()) sub.addView(kit.text(acct.email, 12f, kit.mute, false, 1).apply { setPadding(kit.dp(8), 0, 0, 0) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        t.addView(sub)
        top.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(top)
        head.addView(kit.text(when { book.isGuest -> "Guest session. Nothing is saved when you leave."; acct != null -> "Signed in · Local profile (Cloud sync not configured)"; else -> "Local profile · stays on this device" }, 11.5f, kit.mute).apply { setPadding(0, kit.dp(10), 0, 0) })
        val actions = LinearLayout(context).apply { setPadding(0, kit.dp(10), 0, 0) }
        if (acct != null) actions.addView(kit.smallButton("Sign out") { dismiss(); act.onSignOut() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(34)).apply { marginEnd = kit.dp(8) })
        actions.addView(kit.smallButton("Manage", primary = false) { dismiss(); act.onManage() })
        if (!book.isGuest) head.addView(actions)
        col.addView(head)

        // Quick tiles
        val tiles = LinearLayout(context).apply { setPadding(0, kit.dp(12), 0, 0) }
        listOf(Triple("key", "Passwords", "autofill"), Triple("history", "History", "history"), Triple("download", "Downloads", "downloads"), Triple("settings", "Settings", "settings")).forEachIndexed { i, (ic, label, key) ->
            val tile = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(0, kit.dp(10), 0, kit.dp(8))
                background = kit.ripple(kit.shape(kit.surfaceCard, kit.radius, kit.line)); isClickable = true; isFocusable = true
                setOnClickListener { dismiss(); act.onTile(key) }
            }
            tile.addView(kit.icon(ic, kit.accent, 22), LinearLayout.LayoutParams(kit.dp(22), kit.dp(22)).apply { bottomMargin = kit.dp(4) })
            tile.addView(kit.text(label, 11.5f, kit.ink, false, 1))
            tiles.addView(tile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = kit.dp(8) })
        }
        col.addView(tiles)

        // Switch profile
        col.addView(kit.section("Switch profile"))
        val list = kit.card()
        if (book.isGuest) list.addView(kit.row(kit.icon("user", kit.ink), "Leave guest session", "Back to ${book.all().first().name}", null) { dismiss(); act.onSwitch(ProfileBook.DEFAULT) })
        book.all().forEachIndexed { i, p ->
            val active = p.id == book.activeId && !book.isGuest
            if (i > 0 || book.isGuest) list.addView(kit.hairline(52))
            list.addView(kit.row(kit.profileAvatar(p.name, p.color, book.avatarFile(p.id), 32, if (p.account != null) p.color else 0), p.name, if (active) "Current profile" else p.account?.let { "${it.provider} · ${it.email.ifBlank { it.name }}" } ?: "Local",
                if (active) kit.icon("check", kit.accent, 18) else null) { dismiss(); if (!active) act.onSwitch(p.id) })
        }
        col.addView(list)

        // Web accounts: real sign-in pages, kept in this profile only
        if (!book.isGuest && web != null) {
            col.addView(kit.section("Web accounts"))
            col.addView(kit.text("Android keeps this browser\u2019s sessions apart from Gmail and your other apps, so each profile signs in once here.", 11.5f, kit.mute).apply { setPadding(kit.dp(4), 0, kit.dp(4), kit.dp(8)) })
            val webCard = kit.card()
            WebProvider.entries.forEachIndexed { i, p ->
                val st = web.state(a.id, p)
                val letter = TextView(context).apply { text = p.label.take(1); gravity = Gravity.CENTER; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD); textSize = 13f
                    background = kit.shape(p.brand, kit.dp(8)); layoutParams = LinearLayout.LayoutParams(kit.dp(28), kit.dp(28)) }
                val trailing: View? = if (st == WebSessionState.SESSION_ACTIVE) kit.smallButton("Disconnect", danger = true) { dismiss(); act.onDisconnectWeb(p) } else null
                val title = if (st == WebSessionState.NOT_CONNECTED) "Connect ${p.label} Account" else if (st == WebSessionState.SESSION_ACTIVE) "${p.label} account" else "Reconnect ${p.label} Account"
                val sub = web.pillText(a.id, p) ?: "Opens the real sign-in page; stays in this profile"
                val r = kit.row(letter, title, sub, trailing) { dismiss(); act.onConnectWeb(p) }
                if (st == WebSessionState.SESSION_ACTIVE) ((r.getChildAt(1) as? LinearLayout)?.getChildAt(1) as? TextView)?.setTextColor(kit.ok)
                if (i > 0) webCard.addView(kit.hairline(52)); webCard.addView(r)
            }
            col.addView(webCard)
        }

        // Accounts
        val anyIdentity = Provider.entries.any { auth?.available(it) == true }
        val accts = kit.card()
        if (anyIdentity) col.addView(kit.section(if (acct == null) "Sign in" else "Another account"))
        fun providerRow(p: Provider, newProfile: Boolean, last: Boolean) {
            val ok = auth?.available(p) == true
            val letter = TextView(context).apply { text = p.label.take(1); gravity = Gravity.CENTER; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD); textSize = 13f
                background = kit.shape(when (p) { Provider.GOOGLE -> 0xFF4285F4.toInt(); Provider.MICROSOFT -> 0xFF2F2F2F; Provider.APPLE -> 0xFF111111 }.toInt(), kit.dp(8)); layoutParams = LinearLayout.LayoutParams(kit.dp(28), kit.dp(28)) }
            val r = kit.row(letter, "Continue with ${p.label}", if (ok) "Local profile, no cloud sync" else "Add client ID in oauth.properties to enable", null) { if (ok) { dismiss(); act.onSignIn(p, newProfile) } else android.widget.Toast.makeText(context, "${p.label} sign-in needs a client ID in oauth.properties (see oauth.properties.example)", android.widget.Toast.LENGTH_LONG).show() }
            r.alpha = if (ok) 1f else .6f
            accts.addView(r); if (!last) accts.addView(kit.hairline(52))
        }
        val all = Provider.entries
        if (acct == null && !book.isGuest) all.forEachIndexed { i, p -> providerRow(p, false, i == all.lastIndex) }
        else if (acct != null) all.forEachIndexed { i, p -> providerRow(p, true, i == all.lastIndex) }
        else all.forEachIndexed { i, p -> providerRow(p, true, i == all.lastIndex) }
        if (anyIdentity) col.addView(accts)

        col.addView(kit.card().apply {
            (layoutParams as? LinearLayout.LayoutParams)
            addView(kit.row(kit.icon("userAdd", kit.ink), "Create local profile", null, null) { dismiss(); act.onNewLocal() })
            if (!book.isGuest) { addView(kit.hairline(52)); addView(kit.row(kit.icon("guest", kit.ink), "Browse as guest", "Cleared when you leave", null) { dismiss(); act.onGuest() }) }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(12) })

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
