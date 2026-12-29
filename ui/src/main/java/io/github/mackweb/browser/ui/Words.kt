package io.github.mackweb.browser.ui

import android.content.Context
import io.github.mackweb.browser.engine.AddressBarPosition
import io.github.mackweb.browser.engine.AddressPanel
import io.github.mackweb.browser.engine.BookmarksBarMode
import io.github.mackweb.browser.engine.ClearRange
import io.github.mackweb.browser.engine.ConnectionSecurity
import io.github.mackweb.browser.engine.CtxAction
import io.github.mackweb.browser.engine.CtxItem
import io.github.mackweb.browser.engine.DesktopBannerPolicy
import io.github.mackweb.browser.engine.DockClearance
import io.github.mackweb.browser.engine.GridMode
import io.github.mackweb.browser.engine.HistoryLogic
import io.github.mackweb.browser.engine.HomePageTarget
import io.github.mackweb.browser.engine.InternalPage
import io.github.mackweb.browser.engine.Coord
import io.github.mackweb.browser.engine.MobileNavItem
import io.github.mackweb.browser.engine.MobileTile
import io.github.mackweb.browser.engine.MobileUtility
import io.github.mackweb.browser.engine.PhoneTabView
import io.github.mackweb.browser.engine.ReaderTheme
import io.github.mackweb.browser.engine.TabBarPosition
import io.github.mackweb.browser.engine.TabPanelMode
import io.github.mackweb.browser.engine.TabPillAction
import io.github.mackweb.browser.engine.UploadOption
import io.github.mackweb.browser.engine.UrlPolicy
import io.github.mackweb.browser.shields.ShieldsMode

/*
 * The words for what the engine names in English. The engine is pure JVM, so it keeps its own English labels (tests and saved
 * values use them or the enum names); what the user reads is chosen here, from string resources.
 */

/** A tab's title as it is shown: the Start Page's own title is put into the user's language. [title] is never saved from this. */
fun Context.shownTitle(title: String, url: String): String = when {
    url == UrlPolicy.BLANK && (title.isBlank() || title == HomePageTarget.TITLE) -> getString(R.string.new_tab_title)
    title.isBlank() -> url
    else -> InternalPage.parse(url)?.takeIf { it.title == title }?.words(this) ?: title
}

/** A built-in workspace's name. The stored name stays in English. */
fun Context.workspaceName(name: String): String = when (name) {
    "Work" -> getString(R.string.workspace_work)
    "Meetings" -> getString(R.string.workspace_meetings)
    "Personal" -> getString(R.string.workspace_personal)
    else -> name
}

fun MobileNavItem.words(context: Context): String = context.getString(when (this) {
    MobileNavItem.HOME -> R.string.nav_home
    MobileNavItem.BOOKMARKS -> R.string.nav_bookmarks
    MobileNavItem.SEARCH -> R.string.nav_search
    MobileNavItem.TABS -> R.string.nav_tabs
    MobileNavItem.MENU -> R.string.nav_menu
})

fun MobileUtility.words(context: Context): String = context.getString(when (this) {
    MobileUtility.BACK -> R.string.util_back
    MobileUtility.FORWARD -> R.string.util_forward
    MobileUtility.RELOAD -> R.string.util_reload
    MobileUtility.BOOKMARK -> R.string.util_bookmark
    MobileUtility.SHARE -> R.string.util_share
    MobileUtility.SUPPORT -> R.string.util_support
})

fun MobileTile.words(context: Context): String = context.getString(when (this) {
    MobileTile.NEW_TAB -> R.string.tile_new_tab
    MobileTile.GUEST -> R.string.tile_guest
    MobileTile.HISTORY -> R.string.tile_history
    MobileTile.DOWNLOADS -> R.string.tile_downloads
    MobileTile.BOOKMARKS -> R.string.tile_bookmarks
    MobileTile.FIND -> R.string.tile_find
    MobileTile.DESKTOP_SITE -> R.string.tile_desktop_site
    MobileTile.SCREENSHOT -> R.string.tile_screenshot
    MobileTile.PRINT -> R.string.tile_print
    MobileTile.SHIELDS -> R.string.tile_shields
    MobileTile.CUSTOMIZE -> R.string.tile_customize
    MobileTile.SETTINGS -> R.string.tile_settings
    MobileTile.READER -> R.string.tile_reader
    MobileTile.SCRIPTS -> R.string.tile_scripts
    MobileTile.DEVICES -> R.string.tile_devices
})

fun TabPillAction.words(context: Context): String = context.getString(when (this) {
    TabPillAction.NEW_TAB -> R.string.pill_new_tab
    TabPillAction.NEW_GUEST_TAB -> R.string.pill_new_guest_tab
    TabPillAction.CLOSE_TAB -> R.string.pill_close_tab
})

fun GridMode.words(context: Context): String = context.getString(when (this) {
    GridMode.TABS -> R.string.grid_tabs
    GridMode.GROUPS -> R.string.grid_groups
    GridMode.GUEST -> R.string.grid_guest
})

fun PhoneTabView.words(context: Context): String = context.getString(when (this) {
    PhoneTabView.CARDS -> R.string.view_cards
    PhoneTabView.LIST -> R.string.view_list
})

fun ThemeChoice.words(context: Context): String = context.getString(when (this) {
    ThemeChoice.SYSTEM -> R.string.theme_system
    ThemeChoice.LIGHT -> R.string.theme_light
    ThemeChoice.DARK -> R.string.theme_dark
})

fun ShieldsMode.words(context: Context): String = context.getString(when (this) {
    ShieldsMode.STANDARD -> R.string.shields_standard
    ShieldsMode.STRICT -> R.string.shields_strict
    ShieldsMode.MAXIMUM -> R.string.shields_maximum
    ShieldsMode.OFF -> R.string.shields_off_mode
})

fun Perm.words(context: Context): String = context.getString(when (this) {
    Perm.ASK -> R.string.perm_ask
    Perm.ALLOW -> R.string.perm_allow
    Perm.BLOCK -> R.string.perm_block
})

fun AddressBarPosition.words(context: Context): String = context.getString(when (this) {
    AddressBarPosition.SPLIT -> R.string.bar_split
    AddressBarPosition.BOTTOM -> R.string.bar_bottom
    AddressBarPosition.TOP -> R.string.bar_top
})

/** [rtl]: the start side is then on the right. */
fun TabBarPosition.words(context: Context, rtl: Boolean = false): String = context.getString(when (this) {
    TabBarPosition.TOP -> R.string.tabpos_top_strip
    TabBarPosition.SIDE_START -> if (rtl) R.string.tabpos_right else R.string.tabpos_left
    TabBarPosition.SIDE_END -> if (rtl) R.string.tabpos_left else R.string.tabpos_right
})

fun TabPanelMode.words(context: Context): String = context.getString(when (this) {
    TabPanelMode.EXPANDED -> R.string.panel_expanded
    TabPanelMode.COMPACT -> R.string.panel_compact
    TabPanelMode.AUTO_HIDE -> R.string.panel_auto_hide
})

fun TabPanelMode.hintWords(context: Context): String = context.getString(when (this) {
    TabPanelMode.EXPANDED -> R.string.panel_expanded_hint
    TabPanelMode.COMPACT -> R.string.panel_compact_hint
    TabPanelMode.AUTO_HIDE -> R.string.panel_auto_hide_hint
})

fun BookmarksBarMode.words(context: Context): String = context.getString(when (this) {
    BookmarksBarMode.ALWAYS -> R.string.bmbar_always
    BookmarksBarMode.NEW_TAB -> R.string.bmbar_new_tab
    BookmarksBarMode.HIDE -> R.string.bmbar_hide
})

fun DockClearance.words(context: Context): String = context.getString(when (this) {
    DockClearance.AUTO -> R.string.dock_auto
    DockClearance.OFF -> R.string.dock_off
    DockClearance.ON -> R.string.dock_on
})

fun ClearRange.words(context: Context): String = context.getString(when (this) {
    ClearRange.HOUR -> R.string.range_hour
    ClearRange.DAY -> R.string.range_day
    ClearRange.WEEK -> R.string.range_week
    ClearRange.FOUR_WEEKS -> R.string.range_four_weeks
    ClearRange.ALL -> R.string.range_all
})

fun HistoryLogic.Bucket.words(context: Context): String = context.getString(when (this) {
    HistoryLogic.Bucket.TODAY -> R.string.bucket_today
    HistoryLogic.Bucket.YESTERDAY -> R.string.bucket_yesterday
    HistoryLogic.Bucket.LAST_7 -> R.string.bucket_last_7
    HistoryLogic.Bucket.EARLIER -> R.string.bucket_earlier
})

fun UploadOption.words(context: Context): String = context.getString(when (this) {
    UploadOption.TAKE_PHOTO -> R.string.upload_take_photo
    UploadOption.RECORD_VIDEO -> R.string.upload_record_video
    UploadOption.CHOOSE_FILE -> R.string.upload_choose_file
})

fun AddressPanel.Clip.words(context: Context): String = context.getString(when (this) {
    AddressPanel.Clip.LINK -> R.string.clip_link
    AddressPanel.Clip.TEXT -> R.string.clip_text
})

fun Coord.Source.words(context: Context): String = context.getString(when (this) {
    Coord.Source.PIN -> R.string.coord_pin
    Coord.Source.VIEW -> R.string.coord_view
    Coord.Source.PAGE -> R.string.coord_page
    Coord.Source.GPS -> R.string.coord_gps
})

fun ReaderTheme.words(context: Context): String = context.getString(when (this) {
    ReaderTheme.LIGHT -> R.string.reader_theme_light
    ReaderTheme.SEPIA -> R.string.reader_theme_sepia
    ReaderTheme.DARK -> R.string.reader_theme_dark
})

fun InternalPage.words(context: Context): String = context.getString(when (this) {
    InternalPage.SETTINGS -> R.string.page_settings
    InternalPage.ABOUT -> R.string.page_about
    InternalPage.DOWNLOADS -> R.string.page_downloads
    InternalPage.HISTORY -> R.string.page_history
    InternalPage.BOOKMARKS -> R.string.page_bookmarks
    InternalPage.SHIELDS -> R.string.page_shields
    InternalPage.SAVED -> R.string.page_saved
})

fun ConnectionSecurity.words(context: Context): String = when (this) {
    ConnectionSecurity.SECURE -> context.getString(R.string.security_secure)
    ConnectionSecurity.NOT_SECURE -> context.getString(R.string.security_not_secure)
    ConnectionSecurity.CERT_ERROR -> context.getString(R.string.security_cert_error)
    ConnectionSecurity.CERT_BYPASSED -> context.getString(R.string.security_cert_bypassed)
    ConnectionSecurity.INTERNAL -> context.getString(R.string.security_internal)
    ConnectionSecurity.NEUTRAL -> context.getString(R.string.security_neutral)
    ConnectionSecurity.NONE -> ""
}

fun DesktopBannerPolicy.Reason.words(context: Context): String = context.getString(when (this) {
    DesktopBannerPolicy.Reason.WORK_MODE, DesktopBannerPolicy.Reason.DESKTOP_LAYOUT -> R.string.banner_desktop_default
    DesktopBannerPolicy.Reason.SHARE -> R.string.banner_desktop_share
})

/** A page context menu row. [selection] and [engineName] are what "Search … for …" names. */
fun CtxItem.words(context: Context, selection: String?, engineName: String): String = when (action) {
    CtxAction.OPEN_LINK_TAB -> context.getString(R.string.ctx_open_link_tab)
    CtxAction.OPEN_LINK_PRIVATE -> context.getString(R.string.ctx_open_link_private)
    CtxAction.OPEN_LINK_SPLIT -> context.getString(R.string.ctx_open_link_split)
    CtxAction.COPY_LINK -> context.getString(R.string.ctx_copy_link)
    CtxAction.COPY_LINK_TEXT -> context.getString(R.string.ctx_copy_link_text)
    CtxAction.SHARE_LINK -> context.getString(R.string.ctx_share_link)
    CtxAction.DOWNLOAD_LINK -> context.getString(R.string.ctx_download_link)
    CtxAction.OPEN_IMAGE_TAB -> context.getString(R.string.ctx_open_image_tab)
    CtxAction.SAVE_IMAGE -> context.getString(R.string.ctx_save_image)
    CtxAction.COPY_IMAGE_URL -> context.getString(R.string.ctx_copy_image_url)
    CtxAction.SHARE_IMAGE -> context.getString(R.string.ctx_share_image)
    CtxAction.COPY_SELECTION -> context.getString(R.string.ctx_copy)
    CtxAction.SEARCH_SELECTION -> selection?.trim().orEmpty().let { sel ->
        context.getString(R.string.ctx_search_selection, engineName.ifBlank { context.getString(R.string.ctx_the_web) },
            sel.take(32).replace('\n', ' ') + if (sel.length > 32) "\u2026" else "")
    }
    CtxAction.OPEN_SELECTION_URL -> context.getString(R.string.ctx_open_as_url)
    CtxAction.BACK -> context.getString(R.string.ctx_back)
    CtxAction.FORWARD -> context.getString(R.string.ctx_forward)
    CtxAction.RELOAD -> context.getString(R.string.ctx_reload)
    CtxAction.INSPECT -> context.getString(R.string.ctx_inspect)
}

/** "7 of 12 tabs": the count and the limit; past the limit (the browser's own pages may be) only the count. */
fun Context.tabCountLabel(count: Int, limit: Int): String =
    if (count > limit) resources.getQuantityString(R.plurals.tab_count, count, count) else resources.getQuantityString(R.plurals.tab_count_of_limit, limit, count, limit)

/** [SavedGroups.describe] in the current language. */
fun Context.groupWords(name: String, open: Int, saved: Int): String {
    fun count(id: Int, n: Int) = resources.getQuantityString(id, n, n)
    return when {
        open > 0 && saved > 0 -> getString(R.string.group_open_saved, name, count(R.plurals.n_tabs_open, open), count(R.plurals.n_saved_pages, saved))
        open > 0 -> getString(R.string.group_open, name, count(R.plurals.n_tabs_open, open))
        saved > 0 -> getString(R.string.group_closed, name, count(R.plurals.n_pages, saved))
        else -> getString(R.string.group_empty, name)
    }
}
