package io.github.mackweb.browser.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.PopupMenu
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import io.github.mackweb.browser.engine.BookmarkFolder
import io.github.mackweb.browser.engine.BookmarkFolders
import io.github.mackweb.browser.engine.BookmarksBarBudget
import io.github.mackweb.browser.shields.ShieldsRequestFilter

/** What the bookmarks bar asks of the browser. */
interface BookmarksBarActions {
    fun openHere(url: String)
    fun openInNewTab(url: String)
    /** The finger or button went down on a bookmark (before the click): a chance to warm its connection. */
    fun pressed(url: String) {}
    fun allBookmarks()
    fun rename(url: String, title: String)
    fun remove(url: String)
    /** The bar itself changed a folder or moved a bookmark: anything else showing bookmarks should redraw. */
    fun changed() {}
}

/**
 * The bookmarks bar under the toolbar (desktop chrome): compact chips for the active profile's top-level folders and bookmarks,
 * a `»` chevron with a popover for the ones that do not fit, and an All Bookmarks button on the right. How many chips fit is measured from
 * the real chip widths and the real bar width ([BookmarksBarBudget]); there is no fixed width cut-off.
 */
class BookmarksBarView(
    private val context: Context, private val theme: ChromeTheme, private val store: () -> BrowserStore,
    private val actions: BookmarksBarActions,
) {
    private val kit get() = theme.kit
    private val style get() = theme.style
    private fun dp(v: Int) = context.dpPx(v)

    private val chipRow = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private val allButton = TextView(context)
    private val line = View(context)
    private val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(8), 0) }
    val view = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    private var sig = 0
    private var popup: PopupWindow? = null

    init {
        row.addView(chipRow, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        row.addView(allButton, LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)).apply { marginStart = dp(8) })
        view.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, dp(48)))
        view.addView(line, LayoutParams(LayoutParams.MATCH_PARENT, 1))
        view.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) view.post { refresh(true) } }
    }

    /** The saved tab groups, at the start of the bar. Set once by the composition root. */
    var groups: BookmarksBarGroups? = null
        set(v) { field = v; v?.let { row.addView(it.view, 0, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)) } }
    private var groupSig: Any? = null
    /** A group or its tabs changed: the bar is drawn again only when a chip would differ. */
    fun groupsChanged() { if (view.visibility == View.VISIBLE && groups?.signature() != groupSig) refresh(true) }

    /** The group chips get up to half the bar. */
    private fun fillGroups(): Int {
        groupSig = groups?.signature()
        val used = groups?.fill((view.width - row.paddingLeft - row.paddingRight) / 2) ?: 0
        return used
    }

    private fun skin() {
        view.setBackgroundColor(style.toolbarBg2)
        line.setBackgroundColor(kit.line)
        allButton.apply {
            text = context.getString(R.string.all_bookmarks); textSize = 12.5f; setTextColor(kit.ink); gravity = Gravity.CENTER; setPadding(dp(10), 0, dp(10), 0)
            contentDescription = context.getString(R.string.all_bookmarks); isClickable = true; isFocusable = true
            setCompoundDrawablesRelativeWithIntrinsicBounds(Icons.get("star", kit.mute).also { it.setBounds(0, 0, dp(16), dp(16)) }, null, null, null); compoundDrawablePadding = dp(6)
            insetBackground(kit.ripple(null, dp(8)), dp(10)); setOnClickListener { actions.allBookmarks() }; announceAs()
        }
    }

    /** Rebuilds the chips when the bookmarks, the bar width or the look changed. */
    fun refresh(force: Boolean) {
        val folders = store().folders()
        val list: List<Any> = BookmarkFolders.children(folders, "") + store().bookmarksIn("").take(MAX)
        val s = list.hashCode() * 31 + view.width * 7 + kit.accent + (if (kit.dark) 1 else 0) + groups?.signature().hashCode()
        if (!force && s == sig) return
        sig = s
        skin()
        chipRow.removeAllViews()
        if (view.width == 0) return
        val groupsWidth = fillGroups()
        if (list.isEmpty()) { chipRow.addView(kit.text(context.getString(R.string.bookmarks_bar_empty), 12f, kit.faint).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END }); return }
        val chips = list.map { if (it is BookmarkFolder) folderChip(it) else chip(it as BrowserStore.Entry) }
        val widths = chips.map { c -> c.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED); c.measuredWidth }
        allButton.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val avail = view.width - row.paddingLeft - row.paddingRight - allButton.measuredWidth - dp(8) - groupsWidth
        val gap = dp(4)
        val chevron = chevron(list, 0)
        chevron.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val n = BookmarksBarBudget.visibleCount(widths, avail, chevron.measuredWidth, gap)
        for (i in 0 until n) chipRow.addView(chips[i], LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)).apply { if (i > 0) marginStart = gap })
        if (n < list.size) chipRow.addView(chevron(list, n), LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)).apply { if (n > 0) marginStart = gap })
    }

    /** Number of chips shown right now and how many overflowed, for the layout readout and tests on the device. */
    val shownCount: Int get() = (0 until chipRow.childCount).count { chipRow.getChildAt(it).tag.let { t -> t is BrowserStore.Entry || t is BookmarkFolder } }
    val hasOverflow: Boolean get() = (0 until chipRow.childCount).any { chipRow.getChildAt(it).tag == OVERFLOW }

    private fun chip(e: BrowserStore.Entry): View {
        val host = ShieldsRequestFilter.hostOf(e.url).orEmpty()
        return chipFrame(e, icon(e.url, host), e.title.ifBlank { host.ifEmpty { e.url } }, e.title, e.title.ifBlank { e.url } + "\n" + e.url, { actions.openHere(e.url) }, { chipMenu(it, e) }).apply {
            setOnTouchListener { _, ev -> if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) actions.pressed(e.url); false }
        }
    }

    private fun folderChip(f: BookmarkFolder): View =
        chipFrame(f, kit.icon("folder", kit.mute, 16), f.name, context.getString(R.string.folder_named, f.name), f.name, { folderPopover(it, f.id) }, { folderMenu(it, f) })

    private fun chipFrame(item: Any, lead: View, label: String, description: String, tip: String, click: (View) -> Unit, menu: (View) -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(dp(8), 0, dp(10), 0); tag = item
        addView(lead, LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(6) })
        addView(TextView(context).apply { text = label; textSize = 12.5f; setTextColor(kit.ink); setSingleLine(); ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(150) })
        contentDescription = description; tooltipText = tip
        insetBackground(kit.ripple(null, dp(8)), dp(10)); isClickable = true; isFocusable = true
        setOnClickListener { click(it) }; announceAs()
        setOnLongClickListener { menu(it); true }
        setOnContextClickListener { menu(it); true }
        // Hover on a mouse or trackpad: a soft accent fill, like the other toolbar buttons.
        setOnHoverListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER -> v.insetBackground(kit.ripple(kit.shape(kit.accentSoft, dp(8)), dp(8)), dp(10))
                MotionEvent.ACTION_HOVER_EXIT -> v.insetBackground(kit.ripple(null, dp(8)), dp(10))
            }
            false
        }
    }

    private fun icon(url: String, host: String): View {
        return kit.siteIcon(host.ifEmpty { url }, 16)
    }

    private fun chevron(all: List<Any>, from: Int): View = TextView(context).apply {
        text = "\u00BB"; textSize = 16f; setTextColor(kit.ink); gravity = Gravity.CENTER; setPadding(dp(10), 0, dp(10), dp(2)); tag = OVERFLOW
        contentDescription = context.getString(R.string.more_bookmarks); tooltipText = context.getString(R.string.more_bookmarks); isClickable = true; isFocusable = true; insetBackground(kit.ripple(null, dp(8)), dp(10)); minWidth = dp(48)
        setOnClickListener { popover(it, all.drop(from)) }; announceAs()
    }

    /** What is inside one folder, under [anchor]; a folder inside it replaces the list, with a way back up. */
    private fun folderPopover(anchor: View, id: String) {
        val folders = store().folders()
        val here = folders.firstOrNull { it.id == id } ?: return
        val inside = store().bookmarksIn(id)
        val items: List<Any> = BookmarkFolders.children(folders, id) + inside.take(MAX_ROWS)
        popover(anchor, items, here, more = inside.size - MAX_ROWS)
    }

    private fun popover(anchor: View, items: List<Any>, folder: BookmarkFolder? = null, more: Int = 0) {
        popup?.dismiss()
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(6), dp(6), dp(6)) }
        lateinit var pw: PopupWindow
        if (folder != null && folder.parent.isNotEmpty()) col.addView(kit.row(kit.icon("back", kit.mute, 16), context.getString(R.string.back)) { folderPopover(anchor, folder.parent) })
        if (folder != null && items.isEmpty()) col.addView(kit.text(context.getString(R.string.empty_folder), 13f, kit.faint).apply { setPadding(dp(12), dp(10), dp(12), dp(10)) })
        items.forEach { item ->
            if (item is BookmarkFolder) {
                col.addView(kit.row(kit.icon("folder", kit.mute, 20), item.name) { folderPopover(anchor, item.id) }.apply {
                    setOnLongClickListener { folderMenu(this, item); true }; setOnContextClickListener { folderMenu(this, item); true }
                })
                return@forEach
            }
            val e = item as BrowserStore.Entry
            val host = ShieldsRequestFilter.hostOf(e.url).orEmpty()
            col.addView(kit.row(icon(e.url, host).also { it.layoutParams = LayoutParams(dp(20), dp(20)) }, e.title.ifBlank { host.ifEmpty { e.url } }, host) { pw.dismiss(); actions.openHere(e.url) }.apply {
                setOnLongClickListener { chipMenu(this, e); true }; setOnContextClickListener { chipMenu(this, e); true }
            })
        }
        if (more > 0) col.addView(kit.row(kit.icon("star", kit.mute, 16), context.getString(R.string.more_in_all_bookmarks, more)) { pw.dismiss(); actions.allBookmarks() })
        val scroll = ScrollView(context).apply { addView(col) }
        pw = PopupWindow(scroll, dp(320), ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            setBackgroundDrawable(GradientDrawable().apply { setColor(kit.surfacePopover); cornerRadius = kit.popRadius.toFloat(); setStroke(1, kit.line) })
            elevation = dp(10).toFloat(); isOutsideTouchable = true
        }
        val maxH = (view.rootView.height * 0.6f).toInt()
        pw.height = maxH.coerceAtLeast(dp(120))
        col.measure(View.MeasureSpec.makeMeasureSpec(dp(320), View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        if (col.measuredHeight + dp(12) < maxH) pw.height = ViewGroup.LayoutParams.WRAP_CONTENT
        popup = pw
        pw.showAsDropDown(anchor, 0, dp(4), Gravity.END) // the end of the list under the end of the chip, in both directions
    }

    private fun chipMenu(anchor: View, e: BrowserStore.Entry) {
        PopupMenu(context, anchor).apply {
            menu.add(0, 1, 0, context.getString(R.string.open_in_new_tab)); menu.add(0, 2, 1, context.getString(R.string.edit_ellipsis)); menu.add(0, 4, 2, context.getString(R.string.move_to_ellipsis)); menu.add(0, 3, 3, context.getString(R.string.remove))
            setOnMenuItemClickListener { m ->
                when (m.itemId) {
                    1 -> actions.openInNewTab(e.url); 2 -> actions.rename(e.url, e.title); 3 -> { popup?.dismiss(); actions.remove(e.url) }
                    4 -> { popup?.dismiss(); BookmarkDialogs.moveTo(context, kit, store().folders(), context.getString(R.string.move_to_folder), e.folder, { true }) { store().moveBookmark(e.url, it); actions.changed() } }
                }
                true
            }
        }.show()
    }

    private fun folderMenu(anchor: View, f: BookmarkFolder) {
        PopupMenu(context, anchor).apply {
            menu.add(0, 1, 0, context.getString(R.string.rename_ellipsis)); menu.add(0, 2, 1, context.getString(R.string.delete_ellipsis))
            setOnMenuItemClickListener { m ->
                popup?.dismiss()
                if (m.itemId == 1) BookmarkDialogs.renameFolder(context, kit, store(), f) { actions.changed() }
                else BookmarkDialogs.deleteFolder(context, kit, store(), f) { actions.changed() }
                true
            }
        }.show()
    }

    fun dismiss() { popup?.dismiss() }

    private companion object { const val MAX = 80; const val MAX_ROWS = 200; const val OVERFLOW = "overflow" }
}
