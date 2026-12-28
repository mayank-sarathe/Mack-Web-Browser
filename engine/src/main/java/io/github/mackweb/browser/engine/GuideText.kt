package io.github.mackweb.browser.engine

/**
 * Every sentence of the setup guide, the "New in this update" card and the entries that open them. One object, so the text can move to
 * string resources in one step, and so the copy rules (sentence case, no exclamation marks, length budgets) are tested in one place.
 * Nothing here promises more than the code does: screen sharing is described and never called ready, and the only numbers are the
 * measured Turbo figures of [TurboDownloads].
 */
object GuideText {
    // ---- shared ----
    fun progress(n: Int, total: Int) = "Step $n of $total"
    const val BACK = "Back"
    const val SKIP = "Skip"
    const val SKIP_A11Y = "Skip this step"
    const val NEXT = "Next"
    const val SKIP_ALL = "Skip all"
    const val SKIP_ALL_A11Y = "Skip all. Start browsing with the settings as they are now"
    const val DIALOG = "Set up Mack"
    fun pane(n: Int, total: Int) = "$DIALOG, step $n of $total"
    const val SELECTED = "Selected"
    const val NOT_SELECTED = "Not selected"
    fun position(i: Int, of: Int) = "$i of $of"

    // ---- welcome ----
    const val WELCOME_TITLE = "Welcome to Mack"
    const val WELCOME_BODY = "A desktop-class browser for your tablet and phone. Three things it does best:"
    const val WELCOME_SHARE_TITLE = "Share your screen in web meetings"
    const val WELCOME_SHARE_BODY = "Meet, Zoom, Teams and Jitsi, in the browser. No meeting app to install."
    const val WELCOME_TURBO_TITLE = "Turbo downloads"
    const val WELCOME_TURBO_BODY = "One file over up to 16 connections at once."
    const val WELCOME_SHIELDS_TITLE = "Blocks ads and trackers"
    /** The claim about video ads on YouTube is not made: it has not been verified on a current page at the default level. */
    const val WELCOME_SHIELDS_BODY = "Stopped before they load, on the pages you open."
    const val WELCOME_PROMISE = "No account needed. No Mack server. Usage counts are anonymous and optional."
    const val WELCOME_CREDIT = "Made by Mayank Sarathe."
    const val WELCOME_SKIP = "Start browsing"
    const val WELCOME_GO = "Set up Mack \u00B7 1 min"
    const val WELCOME_GO_A11Y = "Set up Mack, about one minute"
    const val LOGO_A11Y = "Mack Web Browser"

    // ---- Start Page and theme ----
    const val LOOK_TITLE = "Pick your Start Page"
    const val LOOK_BODY = "It opens with every new tab. You can switch any time."
    const val LOOK_CLASSIC = "Classic"
    const val LOOK_CLASSIC_SUB = "Search, your sites and a wallpaper."
    const val LOOK_MY = "Material Mack"
    const val LOOK_MY_SUB = "A clock, a calm canvas, tools in the corners."
    const val LOOK_THEME = "Theme"
    const val THEME_SYSTEM = "System"
    const val THEME_LIGHT = "Light"
    const val THEME_DARK = "Dark"
    const val THEME_SYSTEM_DESC = "System follows your device."
    const val THEME_LIGHT_DESC = "Light, whatever your device uses."
    const val THEME_DARK_DESC = "Dark, whatever your device uses."

    // ---- layout ----
    const val TABS_TITLE = "Where should tabs go?"
    const val TABS_BODY = "On top like a laptop browser, or down the side where long titles stay readable."
    const val TABS_TOP = "Top strip"
    const val TABS_TOP_SUB = "Tabs in a row above the address bar."
    const val TABS_SIDE = "Side panel"
    const val TABS_SIDE_SUB_LEFT = "Tabs in a list on the left."
    const val TABS_SIDE_SUB_RIGHT = "Tabs in a list on the right."
    const val TABS_NOTE = "This is for the desktop layout. Held upright, Mack uses its phone layout with the address bar in reach of your thumb."
    const val BAR_TITLE = "Where should the address bar go?"
    const val BAR_BODY = "Pick what your thumb reaches best."
    const val BAR_SPLIT = "Split"
    const val BAR_BOTTOM = "Bottom"
    const val BAR_TOP = "Top"
    const val BAR_SPLIT_DESC = "Address bar on top, five buttons at the bottom."
    const val BAR_BOTTOM_DESC = "One bar at the bottom, close to your thumb."
    const val BAR_TOP_DESC = "One bar at the top, the classic place."
    const val BAR_NOTE = "Turn the phone sideways or connect a keyboard and Mack switches to its desktop layout by itself."

    // ---- Shields ----
    const val SHIELDS_TITLE = "Shields block ads and trackers"
    const val SHIELDS_BODY = "They are stopped before they load, so pages are cleaner and lighter. Choose how firm."
    const val SHIELDS_STANDARD = "Standard"
    const val SHIELDS_STRICT = "Strict"
    const val SHIELDS_MAXIMUM = "Maximum"
    const val SHIELDS_STANDARD_DESC = "Blocks known ads and trackers. Sites keep working."
    const val SHIELDS_STRICT_DESC = "Also blocks social widgets and third-party cookies. Some sites may break."
    const val SHIELDS_MAXIMUM_DESC = "Strict, plus a much larger tracker list. More sites may break."
    /** Shown when the saved default is Off (set in Settings): the guide does not offer Off, and does not hide that it is on. */
    const val SHIELDS_OFF_DESC = "Shields are switched off by default right now. Pick a level to switch them on."
    const val SHIELDS_ROW1 = "Ads and known trackers"
    const val SHIELDS_ROW2 = "Social widgets, third-party cookies"
    const val SHIELDS_ROW3 = "Extra-large tracker list"
    const val CELL_BLOCKED = "Blocked"
    const val CELL_ALLOWED = "Allowed"
    const val CELL_UNUSED = "Not used"
    const val SHIELDS_SHOW = "Show me the shield"
    const val SHIELDS_HIDE = "Hide it"
    const val SHIELDS_PEEK_PICTURE = "The shield sits in the address bar. Tap it on any page to see what was blocked, or to switch Shields off for that site."
    const val SHIELDS_PEEK_LIVE = "It is ringed in the toolbar beside this panel. Tap it on any page to see what was blocked, or to switch Shields off for that site."
    const val SHIELDS_PEEK_A11Y = "A picture of the address bar with the shield button marked"

    // ---- Turbo ----
    const val TURBO_TITLE = "Turbo downloads"
    const val TURBO_BODY = "Mack fetches one file in several parts at once. It helps most when a server limits each connection."
    const val TURBO_SINGLE_DESC = "Single stream. The gentlest on servers."
    const val TURBO_CAPTION = "Measured: a 100 MiB file, server limited to 500 KB/s per connection. Shorter is faster."
    const val TURBO_NOTE = "Your own speed depends on your network and on the server. Servers that refuse several connections get one."

    // ---- sharing ----
    const val SHARE_TITLE = "Share your screen in a meeting"
    const val SHARE_BODY = "Join Meet, Zoom, Teams or Jitsi in a tab. No meeting app to install. Nothing is shared until you say yes twice."
    const val SHARE_STEP1 = "You press Present in the meeting"
    const val SHARE_STEP2 = "Mack asks: Share your screen?"
    const val SHARE_STEP3 = "Android asks once more"
    const val SHARE_STATE_CONNECTED = "MackDex is connected. Sharing goes through MackDex."
    /** The standalone path exists in the code but has not been seen through a whole live call, so this says what Mack will try, not what will happen. */
    const val SHARE_STATE_MISSING = "MackDex is not installed. Mack will ask Android for its own screen capture instead."
    const val SHARE_STATE_UNTRUSTED = "The MackDex on this device is not trusted. Mack will ask Android for its own screen capture instead."
    const val SHARE_HONEST = "The real test is a live call. Try it once with a friend before a meeting that matters."

    // ---- extras ----
    const val EXTRAS_TITLE_TWO = "Two optional extras"
    const val EXTRAS_BODY_TWO = "Both can wait. Neither sends anything anywhere."
    const val EXTRAS_TITLE_ONE = "One optional extra"
    const val EXTRAS_BODY_ONE = "It can wait. It sends nothing anywhere."
    const val DEFAULT_TITLE = "Open links in Mack"
    const val DEFAULT_BEFORE = "Android will ask you to confirm. You can change it back in Android settings."
    const val DEFAULT_BUTTON = "Set as default browser"
    const val DEFAULT_YES = "Mack is your default browser. Change it any time in Android settings."
    const val DEFAULT_NO = "Not set. It is in Settings whenever you want it."
    const val IMPORT_TITLE = "Bring your bookmarks"
    const val IMPORT_BEFORE = "Pick a bookmarks file saved from another browser (HTML). It is read on this device only."
    const val IMPORT_BUTTON = "Choose a file"
    const val IMPORT_AGAIN = "Choose another file"
    const val IMPORT_UNREADABLE = "Could not read that file"
    const val IMPORT_EMPTY = "No bookmarks found in that file"
    const val EXTRAS_FINISH = "Finish"

    /** "Imported 42 new bookmarks. 3 were already saved." from the real counts: [added] new ones out of [total] in the file. */
    fun importDone(added: Int, total: Int, noRoom: Int = 0): String {
        val dupes = (total - added - noRoom).coerceAtLeast(0)
        var text = if (added == 1) "Imported 1 new bookmark." else "Imported $added new bookmarks."
        if (dupes > 0) text += if (dupes == 1) " 1 was already saved." else " $dupes were already saved."
        if (noRoom > 0) text += " $noRoom ${if (noRoom == 1) "was" else "were"} left out: Mack keeps ${BookmarkSync.MAX_BOOKMARKS} bookmarks."
        return text
    }

    // ---- finish ----
    const val DONE_TITLE = "You are set"
    const val DONE_BODY = "Here is what Mack will use. Everything can be changed later."
    const val DONE_START = "Start Page"
    const val DONE_THEME = "Theme"
    const val DONE_TABS = "Tabs"
    const val DONE_BAR = "Address bar"
    const val DONE_SHIELDS = "Shields"
    const val DONE_TURBO = "Turbo"
    const val DONE_DEFAULT = "Default browser"
    const val DONE_DEFAULT_YES = "Mack"
    const val DONE_DEFAULT_NO = "Not set"
    const val SHIELDS_OFF = "Off"
    const val WHERE_START = "Customize, on the Start Page"
    const val WHERE_APPEARANCE = "Settings, Appearance & Layout"
    const val WHERE_SHIELDS = "Settings, Privacy & Shields"
    const val WHERE_TURBO = "Settings, Downloads"
    const val WHERE_DEFAULT = "Settings, About"
    const val DONE_USAGE_TITLE = "Send anonymous usage counts"
    const val DONE_USAGE_LINE = "Counts that Mack is used, with no id and nothing you browse. The totals are public."
    const val DONE_USAGE_SEE = "See exactly what is sent"
    const val DONE_LOCATION_TITLE = "Location"
    const val DONE_LOCATION_LINE = "Android asks when you finish. A website still needs your permission."
    const val DONE_NOTIF_TITLE = "Notifications"
    const val DONE_NOTIF_LINE = "For downloads and to-do reminders. Android asks when you finish."
    const val DONE_AGAIN = "See this guide again in Menu, Help."
    const val DONE_CREDIT = "Mack is made by Mayank Sarathe."
    const val DONE_ABOUT = "About and support"
    const val DONE_GO = "Start browsing"
    fun summaryRowA11y(label: String, value: String, where: String) = "$label: $value. Change it in $where."

    // ---- What is new ----
    const val NEW_TITLE = "New in this update"
    const val NEW_SHOW = "Show me"
    const val NEW_LATER = "Not now"
    const val NEW_CLOSE = "Close"
    const val NEW_NONE = "Nothing new to show for this version."

    // ---- menu and Settings entries ----
    const val HELP_TITLE = "Help"
    const val HELP_GUIDE = "Setup guide"
    const val HELP_GUIDE_SUB = "Start Page, layout, Shields and Turbo in about a minute"
    const val HELP_SHORTCUTS = "Keyboard shortcuts"
    const val HELP_SHORTCUTS_SUB = "Every key the browser answers to"
    const val HELP_NEW = "What is new"
    const val HELP_NEW_SUB = "The changes in this version"
    const val HELP_PHONE_ROW = "Help and setup guide"
    const val SETTINGS_DEFAULT = "Default browser"
    const val SETTINGS_DEFAULT_YES = "Mack opens the links you tap in other apps"
    const val SETTINGS_DEFAULT_NO = "Not set. Android will ask you to confirm"
}
