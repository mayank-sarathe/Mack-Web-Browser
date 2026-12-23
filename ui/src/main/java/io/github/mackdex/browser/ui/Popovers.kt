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

/** The real Google product icons for the profile card: each service's own favicon, fetched over HTTPS, cached in memory only. */
object GoogleIcons {
    private val cache = java.util.concurrent.ConcurrentHashMap<String, android.graphics.Bitmap>()
    fun load(serviceUrl: String, done: (android.graphics.Bitmap) -> Unit) {
        cache[serviceUrl]?.let { done(it); return }
        Thread {
            runCatching {
                val host = android.net.Uri.parse(serviceUrl).host ?: return@runCatching
                val gs = "https://www.gstatic.com/images/branding/product/2x/"
                // Google's own product icons where the site favicon is just the generic G; the site favicon for the rest.
                val icon = when (host) {
                    "mail.google.com" -> gs + "gmail_2020q4_48dp.png"; "drive.google.com" -> gs + "drive_2020q4_48dp.png"
                    "calendar.google.com" -> gs + "calendar_2020q4_48dp.png"; "photos.google.com" -> gs + "photos_48dp.png"
                    "meet.google.com" -> gs + "meet_2020q4_48dp.png"; "chat.google.com" -> gs + "chat_2020q4_48dp.png"
                    else -> "https://www.google.com/s2/favicons?domain=$host&sz=128"
                }
                val c = (java.net.URL(icon).openConnection() as java.net.HttpURLConnection).apply { connectTimeout = 6000; readTimeout = 6000; instanceFollowRedirects = true }
                c.inputStream.use { android.graphics.BitmapFactory.decodeStream(it) }?.also { cache[serviceUrl] = it; done(it) }
            }
        }.apply { isDaemon = true }.start()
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
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(12), kit.dp(12), kit.dp(12), kit.dp(12)) }
        val a = book.active
        val acct = a.account

        // Identity: account name and email on top, then the account actions in one line.
        val head = kit.card(14).apply { background = kit.shape(kit.surfaceCard, kit.radius, kit.line); elevation = kit.dp(1).toFloat() }
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(kit.profileAvatar(a.name, a.color, book.avatarFile(a.id), 52, if (acct != null) kit.accent else 0), LinearLayout.LayoutParams(kit.dp(52), kit.dp(52)).apply { marginEnd = kit.dp(12) })
        val t = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val nameRow = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        nameRow.addView(kit.text(if (acct != null && acct.displayName.isNotBlank()) acct.displayName else a.name, 17f, kit.ink, true, 1), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (!book.isGuest) nameRow.addView(kit.icon("pencil", kit.mute, 18).apply {
            contentDescription = "Edit profile"; setPadding(kit.dp(8), kit.dp(8), kit.dp(8), kit.dp(8)); background = kit.ripple(null, kit.dp(20)); isClickable = true; isFocusable = true
            setOnClickListener { dismiss(); act.onEdit() }
        }, LinearLayout.LayoutParams(kit.dp(36), kit.dp(36)))
        t.addView(nameRow)
        t.addView(kit.text(when { book.isGuest -> "Guest \u00b7 nothing is saved"; acct != null -> acct.email; else -> "Not signed in \u00b7 local profile" }, 12.5f, kit.mute, false, 1))
        top.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(top)
        val actions = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, kit.dp(10), 0, 0) }
        if (acct == null && googleAvailable && !book.isGuest) {
            actions.addView(kit.smallButton("Sign in with Google", primary = true) { dismiss(); act.onSignIn() }, LinearLayout.LayoutParams(0, kit.dp(38), 1f))
        } else if (acct != null) {
            if (canSync) actions.addView(kit.smallButton("Sync") { dismiss(); act.onSync() }, LinearLayout.LayoutParams(0, kit.dp(38), 1f).apply { marginEnd = kit.dp(8) })
            actions.addView(kit.smallButton("Sign out", danger = true) { dismiss(); act.onSignOut() }, LinearLayout.LayoutParams(0, kit.dp(38), 1f))
        }
        if (actions.childCount > 0) head.addView(actions)
        if (acct != null && canSync) head.addView(kit.text(syncStatus, 11.5f, kit.faint, false, 1).apply { setPadding(0, kit.dp(6), 0, 0) })
        col.addView(head)

        // Other profiles: a switcher right under the identity, like Chrome's account list.
        val back = book.leaveGuestTarget()
        val others = book.all().filter { it.id != a.id && !(book.isGuest && it.id == back) }
        if (others.isNotEmpty() || book.isGuest) {
            val list = kit.card()
            if (book.isGuest) list.addView(kit.row(kit.icon("user", kit.ink), "Leave guest session", "Back to ${book.get(back)?.name ?: book.all().first().name}", null) { dismiss(); act.onSwitch(back) })
            others.forEachIndexed { i, p ->
                if (i > 0 || book.isGuest) list.addView(kit.hairline(52))
                list.addView(kit.row(kit.profileAvatar(p.name, p.color, book.avatarFile(p.id), 36, if (p.account != null) kit.accent else 0), p.name, p.account?.email ?: "Local profile", null) { dismiss(); act.onSwitch(p.id) })
            }
            col.addView(list, lp().apply { topMargin = kit.dp(10) })
        }

        // Google services: plain links that open in a tab. Letter badges, so nothing is fetched to draw them.
        col.addView(kit.section("Google").apply { setPadding(kit.dp(4), kit.dp(14), kit.dp(4), kit.dp(6)) })
        val services = listOf(
            Triple("Gmail", "https://mail.google.com/", 0xFFEA4335.toInt()), Triple("Maps", "https://maps.google.com/", 0xFF34A853.toInt()),
            Triple("YouTube", "https://www.youtube.com/", 0xFFFF0000.toInt()), Triple("Play", "https://play.google.com/", 0xFF01875F.toInt()),
            Triple("Drive", "https://drive.google.com/", 0xFFFBBC04.toInt()), Triple("Meet", "https://meet.google.com/", 0xFF00897B.toInt()),
            Triple("Calendar", "https://calendar.google.com/", 0xFF4285F4.toInt()), Triple("Photos", "https://photos.google.com/", 0xFFEA4335.toInt()),
            Triple("Gemini", "https://gemini.google.com/", 0xFF7B61FF.toInt()), Triple("News", "https://news.google.com/", 0xFF1A73E8.toInt()),
            Triple("Chat", "https://chat.google.com/", 0xFF1EA362.toInt()), Triple("Search", "https://www.google.com/", 0xFF4285F4.toInt()),
        )
        val sg = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        services.chunked(4).forEachIndexed { ri, row ->
            val r = LinearLayout(context)
            row.forEach { (label, url, c) ->
                val cell = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, kit.dp(6), 0, kit.dp(6))
                    background = kit.ripple(null, kit.dp(12)); isClickable = true; isFocusable = true; contentDescription = label
                    setOnClickListener { dismiss(); act.onTile("url:$url") }
                }
                // The real product icon, fetched each time the card opens; the letter badge shows until it arrives (or if offline).
                val badge = android.widget.FrameLayout(context).apply { background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(c) } }
                badge.addView(kit.text(label.take(1), 17f, Color.WHITE, true).apply { gravity = Gravity.CENTER }, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                val logo = android.widget.ImageView(context).apply { scaleType = android.widget.ImageView.ScaleType.FIT_CENTER; visibility = View.GONE }
                badge.addView(logo, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                GoogleIcons.load(url) { bmp -> logo.post { logo.setImageBitmap(bmp); logo.visibility = View.VISIBLE; badge.background = null; (badge.getChildAt(0) as? View)?.visibility = View.GONE } }
                cell.addView(badge, LinearLayout.LayoutParams(kit.dp(40), kit.dp(40)))
                cell.addView(kit.text(label, 11.5f, kit.ink, false, 1).apply { gravity = Gravity.CENTER; setPadding(0, kit.dp(4), 0, 0) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                r.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            sg.addView(r, lp())
        }
        col.addView(kit.card(4).apply { addView(sg) })

        // Shortcuts in one row.
        val quick = LinearLayout(context)
        listOf(Triple("key", "Passwords", "autofill"), Triple("history", "History", "history"), Triple("download", "Downloads", "downloads"), Triple("settings", "Settings", "settings")).forEachIndexed { ci, (ic, label, key) ->
            val cell = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(0, kit.dp(8), 0, kit.dp(8))
                background = kit.ripple(kit.shape(kit.surfaceCard, kit.radius, kit.line)); isClickable = true; isFocusable = true; contentDescription = label
                setOnClickListener { dismiss(); act.onTile(key) }
            }
            cell.addView(kit.icon(ic, kit.accent, 20), LinearLayout.LayoutParams(kit.dp(20), kit.dp(20)))
            cell.addView(kit.text(label, 11.5f, kit.ink, false, 1).apply { setPadding(0, kit.dp(3), 0, 0) })
            quick.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (ci > 0) marginStart = kit.dp(8) })
        }
        col.addView(quick, lp().apply { topMargin = kit.dp(10) })

        // Footer: three compact actions in one line.
        val foot = LinearLayout(context)
        fun chip(label: String, ic: String, i: Int, go: () -> Unit) {
            val cell = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(0, kit.dp(8), 0, kit.dp(8))
                background = kit.ripple(null, kit.dp(12)); isClickable = true; isFocusable = true; contentDescription = label
                setOnClickListener { dismiss(); go() }
            }
            cell.addView(kit.icon(ic, kit.ink, 20), LinearLayout.LayoutParams(kit.dp(20), kit.dp(20)))
            cell.addView(kit.text(label, 11.5f, kit.ink, false, 1).apply { setPadding(0, kit.dp(3), 0, 0) })
            foot.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        chip("Add profile", "userAdd", 0) { act.onAdd() }
        if (!book.isGuest) chip("Guest", "guest", 1) { act.onGuest() }
        chip("Manage", "user", 2) { act.onManage() }
        col.addView(foot, lp().apply { topMargin = kit.dp(6) })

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
