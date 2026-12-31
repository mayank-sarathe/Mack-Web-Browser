package io.github.mackweb.browser.ui

/** Names of the values the browser keeps in its "browser" preferences file. */
internal object PrefKeys {
    const val DESKTOP = "desktop_mode"
    const val PDF_IN_MACK = "pdf_in_mack"
    /** Which saved tabs showed a PDF (ends in the profile's suffix, like the rest of the session). */
    const val PDF_TABS = "session_pdfs"
    const val BACKGROUND_PLAY = "background_play"
    const val READER_THEME = "reader_theme"
    const val READER_SIZE = "reader_size"
    const val READER_RATE = "reader_rate"
    const val ZOOM = "zoom"
    /** Pinch to zoom even where a site blocks it ([io.github.mackweb.browser.engine.ForceZoom]). Off by default. */
    const val FORCE_ZOOM = "force_zoom"
    /** Translate pages: the language to translate into; models on Wi-Fi only (on by default). */
    const val TRANSLATE_TARGET = "translate_target"; const val TRANSLATE_WIFI_ONLY = "translate_wifi_only"
    const val SESSION = "session_urls"
    const val TITLES = "session_titles"
    /** The key of each saved tab's Back history file ([io.github.mackweb.browser.engine.TabStates]). */
    const val SESSION_STATE = "session_state"
    const val INDEX = "session_index"
    const val GROUPS = "session_groups"
    /** The old three-step tour was finished or skipped. Only read now: whoever has it gets the "New in this update" card, never the whole setup guide. */
    const val ONBOARDED = "onboarded_v1"
    /** The setup guide was finished, skipped or closed. It never opens by itself again. */
    const val ONBOARDED_V2 = "onboarded_v2"
    /** The id of the step the setup guide is showing; removed when it closes, so a run the system interrupted comes back to its step. */
    const val SETUP_STEP = "setup_step"
    /** The versionCode whose "New in this update" notes were seen or dismissed. */
    const val WHATS_NEW_SEEN = "whats_new_seen"
    /** Epoch days: when the setup guide was last shown, and when Mack last asked to be the default browser. */
    const val GUIDE_DAY = "guide_day"
    const val DEFAULT_ASKED_DAY = "default_asked_day"
    /** Per profile (the id is appended): the user answered "Don't ask" to signing the profile in after a Google web sign-in. */
    const val LINK_OFFER_DECLINED = "link_offer_declined_"
    /** What profiles deleted by earlier versions had left was removed; it is looked for once. */
    const val ORPHANS_REMOVED = "orphan_profiles_removed"
    /** Bookmark sync runs by itself for a signed-in profile. On unless the user turns it off. */
    const val AUTO_SYNC = "auto_sync"
    const val LAST_MACKDEX_LAUNCH_MS = "last_mackdex_launch_ms"
    const val TGROUPS = "tab_groups"
    const val TGROUP_OF = "session_tab_group"
    /** The id of the group being shown, 0 for all tabs. */
    const val TGROUP_SHOWN = "session_tab_group_shown"
    const val PINNED = "session_pinned"
    const val MUTED = "session_muted"
    const val MODE = "layout_mode"
    const val STYLE = "layout_style"
    /** The retired "Vertical tabs" switch and its collapsed flag: read once by [LayoutPrefs] to fill the tab layout keys, then removed. */
    const val LEGACY_VTABS = "vertical_tabs"
    const val LEGACY_VTAB_COLLAPSED = "vertical_tabs_collapsed"
    /** Where the tabs are: TOP, SIDE_START or SIDE_END ([io.github.mackweb.browser.engine.TabBarPosition]). */
    const val TAB_LAYOUT = "tab_layout"
    /** How the side panel behaves: EXPANDED, COMPACT or AUTO_HIDE ([io.github.mackweb.browser.engine.TabPanelMode]). */
    const val TAB_PANEL_MODE = "tab_panel_mode"
    /** The expanded side panel's width, 200 to 400 dp. */
    const val TAB_PANEL_WIDTH = "tab_panel_width_dp"
    /** A compact or hidden panel opens over the page when the mouse pointer rests on it. On by default. */
    const val TAB_PANEL_HOVER = "tab_panel_hover_open"
    /** The side used last, which the top-or-side shortcut returns to. */
    const val TAB_LAYOUT_LAST_SIDE = "tab_layout_last_side"
    /** Names of the automatic-layout hints already shown once ("Tabs compacted to keep the page wide"). */
    const val TAB_LAYOUT_HINTS = "tab_layout_hints_shown"
    /** How the phone's tab switcher shows the tabs: CARDS or LIST ([io.github.mackweb.browser.engine.PhoneTabView]). */
    const val PHONE_TAB_VIEW = "phone_tab_view"
    const val BOOKMARKS_BAR = "bookmarks_bar"
    const val ADDRESS_BAR = "address_bar_position"
    const val DOCK_CLEARANCE = "dock_clearance"
    const val FULLSCREEN = "system_bars_hidden"
    const val APP_BARS = "app_mode_bars"
    const val APP_BARS_EXPLAINED = "app_mode_bars_explained"
    const val APP_BUTTON_LEFT = "app_mode_button_left"
    const val MINI_EVERYWHERE = "mini_player_every_tab"
    const val MINI_SOUND_AWAY = "mini_player_sound_on_other_tabs"
    /** The words and icon shapes of a site's own bar, as last read, for the bar drawn on Shorts. */
    const val SITE_BAR_LOOK = "app_mode_site_bar_look"
    /** The optional Material You Start Page. Off (Classic) unless the user turns it on. */
    const val MATERIAL_YOU_START = "material_you_start"
    /** Start Page privacy + Turbo Downloads hero (both Start Pages). On by default. */
    const val START_HERO = "start_hero"
    const val START_PROJECTS = "start_projects"
    /** Material You: the Shields / Turbo / sharing row style (auto, compact or expanded) and the clock-and-date switch. */
    const val START_TRIO = "start_trio"
    const val START_CLOCK = "start_clock"
    const val FAVICON_SERVICE = "favicon_service"
    const val MAX_TABS = io.github.mackweb.browser.engine.TabLimit.MAX_TABS
    const val VOICE_SEARCH = "voice_search"
    const val DATA_SAVER = "data_saver"
    /** Sec-GPC on every request, where the WebView supports it. Off by default. */
    const val GPC_ALL_REQUESTS = "gpc_all_requests"
    const val DL_THREADS = "dl_threads"
    const val DL_MAX_CONCURRENT = "dl_max_concurrent"
    const val DL_WIFI_ONLY = "dl_wifi_only"
    const val DL_NOTIF_ASKED = "dl_notif_asked"
    const val DL_ASK_WHERE = "dl_ask_where"
    const val DL_TARGET = "dl_target"
    const val DL_TARGET_PREFIX = "dl_target_"
    /** To-Do deadline reminders (on by default), and whether Android was asked once for the permission because of them. */
    const val TODO_REMINDERS = "todo_reminders"
    const val TODO_NOTIF_ASKED = "todo_notif_asked"
    /** "Lock private tabs": the salted PBKDF2 record of the passcode (never the passcode), whether a fingerprint or face may unlock too, and the wrong tries in a row with the time the next one is allowed. The lock is on exactly when the record is there. */
    const val PRIVATE_LOCK_WHEN = "private_lock_when"; const val PRIVATE_LOCK_ON_CLOSE = "private_lock_on_close"
    const val PRIVATE_LOCK_HASH = "private_lock_hash"
    const val PRIVATE_LOCK_BIOMETRIC = "private_lock_biometric"
    const val PRIVATE_LOCK_FAILS = "private_lock_fails"
    /** The retry time is the device's time since it started, so it is kept with the number of that start ([android.provider.Settings.Global.BOOT_COUNT]). */
    const val PRIVATE_LOCK_RETRY_AT = "private_lock_retry_elapsed"
    const val PRIVATE_LOCK_BOOT = "private_lock_boot"
    /** Name of the page bridge the Meetings home page talks through. */
    /** "Block screenshots in private tabs", on by default. */
    const val PRIVATE_BLOCK_SHOTS = "private_block_screenshots"
    /** "Clear when Mack closes": both end in the profile's suffix. */
    const val CLOSE_CLEARS_HISTORY = "close_clears_history"; const val CLOSE_CLEARS_TABS = "close_clears_tabs"; const val CLOSE_CLEARS_COOKIES = "close_clears_cookies"
    const val CLOSE_KEEP_ONCE = "close_keep_once"
    const val HOME_BRIDGE = "mackdexHome"
}
