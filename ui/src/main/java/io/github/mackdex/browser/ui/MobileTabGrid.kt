package io.github.mackdex.browser.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import io.github.mackdex.browser.engine.CardSwipe
import io.github.mackdex.browser.engine.EngineTab
import io.github.mackdex.browser.engine.GridMode
import io.github.mackdex.browser.engine.MapPages
import io.github.mackdex.browser.shields.ShieldsRequestFilter
import kotlin.math.abs

/**
 * Phone tab switcher: two-column cards with a favicon, title, pin/mute badge and a 44 dp close button over a live thumbnail
 * (a branded placeholder for the Start Page and `mackdex://` tabs), a Tabs / Groups / Guest pill strip, swipe a card away to close it
 * with an Undo snackbar, and a thumb-reach bottom bar (Close all, Group, + New tab, Done). Touch chrome only; [TabSwitcher] hosts it.
 */
class MobileTabGrid(
    private val context: Context, private val theme: ChromeTheme, private val model: TabsModel, private val chips: TabChips, private val thumbs: Thumbnails,
    private val actions: TabActions, private val tabs: TabController, private val session: ProfileSession, private val signals: UiSignals,
    private val done: () -> Unit,
) {
    private val kit get() = theme.kit
    private val style get() = theme.style
    private fun dp(v: Int) = context.dpPx(v)

    private var mode = GridMode.TABS
    private val pills = LinearLayout(context).apply { gravity = Gravity.CENTER; setPadding(dp(12), dp(10), dp(12), dp(6)) }
    private val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(4), dp(10), dp(12)) }
    private val scroll = ScrollView(context).apply { addView(body); isVerticalScrollBarEnabled = false }
    private val actionBar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(8)) }
    private val snack = TextView(context)
    private val snackRow = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; isVisible = false }
    private var hideSnack: Runnable? = null

    val view = FrameLayout(context).apply {
        isVisible = false
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(pills, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        col.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        col.addView(snackRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { setMargins(dp(16), dp(4), dp(16), dp(4)) })
        col.addView(actionBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(col, FrameLayout.LayoutParams(-1, -1))
                // the column width follows the window (rotation, split screen, phone vs tablet)
        addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (isVisible && (r - l) != (or - ol)) post { render() } }
        // keep the bottom bar clear of the navigation bar / gesture area
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            sysBottom = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()).bottom
            padActionBar(); insets
        }
    }
    private var sysBottom = 0
    /** Space kept free under the Close all / Group / New tab bar for the MackDex dock (same value as the bottom navigation bar). */
    var extraBottomPx = 0
        set(v) { if (field != v) { field = v; padActionBar() } }
    private fun padActionBar() = actionBar.setPadding(dp(8), dp(8), dp(8), dp(8) + sysBottom + extraBottomPx)

    fun restyle() { view.setBackgroundColor(kit.surfaceCanvas); if (view.isVisible) render() }

    fun render() {
        // The Guest pill follows the real session state.
        if (session.profiles.isGuest) mode = GridMode.GUEST else if (mode == GridMode.GUEST) mode = GridMode.TABS
        view.setBackgroundColor(kit.surfaceCanvas)
        renderPills(); renderBody(); renderBottom()
    }

    private fun renderPills() {
        pills.removeAllViews()
        val track = LinearLayout(context).apply { background = GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(kit.surfacePill) }; setPadding(dp(3), dp(3), dp(3), dp(3)) }
        GridMode.entries.forEach { m ->
            val sel = m == mode
            val label = if (m == GridMode.TABS) "Tabs (${model.visible().size})" else m.label
            track.addView(TextView(context).apply {
                text = label; gravity = Gravity.CENTER; textSize = 13f; maxLines = 1; contentDescription = label
                setTextColor(if (sel) kit.ink else kit.mute); if (sel) setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = if (sel) GradientDrawable().apply { cornerRadius = dp(19).toFloat(); setColor(kit.surfaceCard); setStroke(dp(1), kit.line) } else null
                setOnClickListener { pick(m) }
            }, LayoutParams(0, dp(38), 1f))
        }
        pills.addView(track, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    private fun pick(m: GridMode) {
        if (m == mode) return
        when (m) {
            GridMode.GUEST -> AlertDialog.Builder(context).setTitle("Start a Guest session?")
                .setMessage("Your tabs are saved and come back when you leave Guest. Nothing browsed in Guest is kept.")
                .setPositiveButton("Start Guest") { _, _ -> session.browseAsGuest(); mode = GridMode.GUEST; render() }.setNegativeButton("Cancel", null).show()
            else -> {
                if (session.profiles.isGuest) session.switchProfile(session.profiles.leaveGuestTarget())
                mode = m; render()
            }
        }
    }

    private fun renderBody() {
        body.removeAllViews()
        val list = model.visible()
        if (mode == GridMode.GROUPS) {
            val groups = model.groups.all()
            if (groups.isEmpty()) body.addView(empty("No tab groups yet", "Tap Group below to put the current tab in a new group."))
            groups.forEach { g ->
                val members = list.filter { model.groups.groupOf(it.id) == g.id }
                if (members.isEmpty()) return@forEach
                body.addView(header(g.name, members.size, model.groups.color(g)))
                body.addView(grid(members))
            }
            val rest = list.filter { model.groups.groupOf(it.id) == null }
            if (rest.isNotEmpty() && groups.isNotEmpty()) { body.addView(header("Ungrouped", rest.size, kit.faint)); body.addView(grid(rest)) }
        } else {
            if (mode == GridMode.GUEST) body.addView(banner("Guest session \u00B7 nothing here is saved"))
            body.addView(grid(list))
        }
    }

    private fun header(name: String, n: Int, color: Int) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), dp(12), dp(6), dp(2))
        addView(View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) } }, LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(8) })
        addView(kit.text("$name \u00B7 $n", 13f, kit.ink, bold = true))
    }
    private fun banner(t: String) = kit.text(t, 12.5f, kit.mute).apply { setPadding(dp(6), dp(4), dp(6), dp(6)) }
    private fun empty(a: String, b: String) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(16), dp(48), dp(16), dp(48))
        addView(kit.text(a, 16f, kit.ink, bold = true).apply { gravity = Gravity.CENTER }); addView(kit.text(b, 13f, kit.mute).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) })
    }

    private fun grid(list: List<EngineTab>): View {
        val avail = (view.width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels) - dp(20)
        val cardW = (avail - dp(8) * 2 * COLS) / COLS
        val g = GridLayout(context).apply { columnCount = COLS }
        list.forEach { tab -> g.addView(card(tab, cardW), GridLayout.LayoutParams().apply { width = cardW; height = ViewGroup.LayoutParams.WRAP_CONTENT; setMargins(dp(8), dp(8), dp(8), dp(4)) }) }
        return g
    }

    private fun card(tab: EngineTab, cardW: Int): View {
        val sel = tab === model.current; val priv = tab.isPrivate; val pinned = model.isPinned(tab)
        val surface = if (priv) style.privateStripBg else kit.surfaceCard
        val ink = if (priv) style.privateTabText else kit.ink
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(2), dp(6), dp(8))
            background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(surface); setStroke(if (sel) dp(2) else 1, if (sel) kit.accent else kit.line) }
            elevation = dp(if (sel) 3 else 1).toFloat()
            setOnClickListener { actions.select(tab); done() }
        }
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), 0, 0, 0) }
        head.addView(chips.faviconView(tab, 18), LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(6) })
        head.addView(TextView(context).apply { text = chips.tabLabel(tab); maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textSize = 12.5f; setTypeface(typeface, android.graphics.Typeface.BOLD); setTextColor(ink) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (pinned) head.addView(TextView(context).apply { text = "\uD83D\uDCCC"; textSize = 12f; contentDescription = "Pinned" }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(18)))
        if (tab.isMuted) head.addView(kit.icon("mute", kit.mute, 14).apply { contentDescription = "Muted" }, LayoutParams(dp(18), dp(18)))
        head.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_close); background = pressFeedback(context); contentDescription = "Close tab"; setPadding(dp(14), dp(14), dp(14), dp(14)); setColorFilter(if (priv) style.privateTabText else kit.mute)
            setOnClickListener { closeWithUndo(tab) }
        }, LayoutParams(dp(44), dp(44)))
        card.addView(head, LayoutParams(-1, dp(44)))
        card.addView(preview(tab, priv), LayoutParams(-1, (cardW * 1.0f).toInt().coerceAtMost(dp(230))))
        attachSwipe(card, tab, cardW, pinned)
        return card
    }

    /** The same emblem the card header shows for the page (its favicon), so the preview and the header never disagree. */
    private fun internalEmblem(tab: EngineTab): View {
        tab.favicon?.let { bmp -> return ImageView(context).apply { setImageBitmap(bmp); scaleType = ImageView.ScaleType.FIT_CENTER } }
        val name = when (io.github.mackdex.browser.engine.InternalPage.parse(tab.url)) {
            io.github.mackdex.browser.engine.InternalPage.ABOUT -> "heart"; io.github.mackdex.browser.engine.InternalPage.SETTINGS -> "settings"
            io.github.mackdex.browser.engine.InternalPage.DOWNLOADS -> "download"; io.github.mackdex.browser.engine.InternalPage.HISTORY -> "history"
            else -> "star"
        }
        return kit.icon(name, kit.accent, 40)
    }

    private fun preview(tab: EngineTab, priv: Boolean): View {
        val thumb = thumbs.thumbFor(tab)
        val holder = FrameLayout(context).apply {
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(10).toFloat()) } }; clipToOutline = true
        }
        if (thumb != null) {
            holder.addView(ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageBitmap(thumb); if (tab.isSleeping) alpha = .55f }, FrameLayout.LayoutParams(-1, -1))
        } else {
            val internal = MapPages.isInternal(tab.url)
            holder.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf((kit.accent and 0x00FFFFFF) or 0x55000000, if (priv) style.privateStripBg else kit.surfacePill))
            holder.addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                if (internal) addView(internalEmblem(tab), LayoutParams(dp(52), dp(52)))
                else addView(TextView(context).apply { text = if (internal) "\u2726" else (ShieldsRequestFilter.hostOf(tab.url)?.removePrefix("www.")?.take(1)?.uppercase() ?: "?"); textSize = 34f; setTextColor(kit.accent); gravity = Gravity.CENTER })
                addView(kit.text(if (tab.isSleeping) "Sleeping" else if (internal) tab.title.ifBlank { "MackDex Browser" } else (ShieldsRequestFilter.hostOf(tab.url) ?: ""), 12f, kit.mute).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(8), dp(4), dp(8), 0) })
            }, FrameLayout.LayoutParams(-1, -1))
        }
        return holder
    }

    /** Horizontal swipe on a card slides it away; far enough closes it (not for pinned tabs, which spring back with a hint). */
    private fun attachSwipe(card: View, tab: EngineTab, cardW: Int, pinned: Boolean) {
        var downX = 0f; var downY = 0f; var dragging = false
        val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
        card.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = ev.rawX; downY = ev.rawY; dragging = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX; val dy = ev.rawY - downY
                    if (!dragging && abs(dx) > slop * 2 && abs(dx) > abs(dy) * 1.5f) { dragging = true; v.parent?.requestDisallowInterceptTouchEvent(true) }
                    if (dragging) { v.translationX = if (pinned) dx * .25f else dx; v.alpha = 1f - (abs(v.translationX) / (cardW * 1.2f)).coerceAtMost(.7f) }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                    val dx = ev.rawX - downX
                    if (ev.actionMasked == MotionEvent.ACTION_UP && CardSwipe.shouldClose(dx, cardW.toFloat(), pinned)) {
                        v.animate().translationX(if (dx > 0) cardW * 1.3f else -cardW * 1.3f).alpha(0f).setDuration(140).withEndAction { closeWithUndo(tab) }.start()
                    } else {
                        v.animate().translationX(0f).alpha(1f).setDuration(160).start()
                        if (pinned && abs(dx) > cardW * CardSwipe.DISMISS_FRACTION) signals.toast("Pinned tab. Unpin it first to close it")
                    }
                    dragging = false; return@setOnTouchListener true
                }
            }
            dragging
        }
    }

    private fun closeWithUndo(tab: EngineTab) {
        val restorable = !tab.isPrivate && !session.profiles.isGuest && !MapPages.isInternal(tab.url)
        actions.close(tab)
        render()
        showSnack(if (restorable) "Tab closed" else "Tab closed", if (restorable) "Undo" else null) { actions.reopenClosed(); render() }
    }

    private fun showSnack(text: String, action: String?, onAction: () -> Unit) {
        hideSnack?.let { signals.ui.removeCallbacks(it) }
        snackRow.removeAllViews()
        snackRow.background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(0xF2202733.toInt()) }
        snackRow.setPadding(dp(16), 0, dp(6), 0)
        snackRow.addView(TextView(context).apply { this.text = if (action != null) "$text \u00B7" else text; setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER_VERTICAL }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)))
        if (action != null) snackRow.addView(TextView(context).apply {
            this.text = action; setTextColor(0xFF8AB4FF.toInt()); textSize = 14f; setTypeface(typeface, android.graphics.Typeface.BOLD); gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0)
            background = pressFeedback(context); contentDescription = action
            setOnClickListener { snackRow.isVisible = false; onAction() }
        }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)))
        snackRow.isVisible = true
        hideSnack = Runnable { snackRow.isVisible = false }.also { signals.ui.postDelayed(it, 6000) }
    }

    private fun renderBottom() {
        actionBar.removeAllViews()
        fun text(label: String, onClick: () -> Unit) = TextView(context).apply {
            text = label; textSize = 13.5f; setTextColor(kit.ink); gravity = Gravity.CENTER; maxLines = 1; setPadding(dp(10), 0, dp(10), 0)
            background = pressFeedback(context); isClickable = true; setOnClickListener { onClick() }
        }
        actionBar.addView(text("Close all") { confirmCloseAll() }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(44)))
        actionBar.addView(text("Group") { groupCurrent() }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(44)))
        actionBar.addView(View(context), LayoutParams(0, 1, 1f))
        actionBar.addView(TextView(context).apply {
            text = "+ New tab"; textSize = 14f; setTextColor(Color.WHITE); setTypeface(typeface, android.graphics.Typeface.BOLD); gravity = Gravity.CENTER; setPadding(dp(18), 0, dp(18), 0)
            background = GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(kit.accent) }; isClickable = true
            setOnClickListener { actions.open(null, private = session.profiles.isGuest); done() }
        }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(44)).apply { marginStart = dp(4); marginEnd = dp(4) })
        actionBar.addView(text("Done") { done() }.apply { setTypeface(typeface, android.graphics.Typeface.BOLD) }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(44)))
    }

    private fun confirmCloseAll() {
        val n = model.visible().size
        AlertDialog.Builder(context).setTitle("Close all $n tabs?").setMessage("Pinned tabs close too. You can reopen recent ones from the tab menu.")
            .setPositiveButton("Close all") { _, _ -> tabs.closeAll(); actions.open(null, private = session.profiles.isGuest); done() }.setNegativeButton("Cancel", null).show()
    }

    private fun groupCurrent() {
        val cur = model.current ?: return
        if (model.groups.groupOf(cur.id) == null) { val g = model.groups.create(cur.id); signals.toast("Created ${g.name}"); signals.refreshStrip() }
        mode = GridMode.GROUPS; render()
    }

    private companion object { const val COLS = 2 }
}
