package io.github.mackdex.browser.engine

/** Where the phone layout puts its address bar. Bottom is the thumb zone and the default; Top is the classic place. */
enum class AddressBarPosition(val label: String) {
    /** Top pill address bar plus a five-button bottom navigation bar (the phone default). */
    SPLIT("Split"), BOTTOM("Bottom"), TOP("Top");

    companion object {
        /** The saved name, or [SPLIT] for anything missing or unknown. */
        fun parse(name: String?) = entries.firstOrNull { it.name == name } ?: SPLIT
    }
}

/**
 * Decides when the phone address bar slides away and comes back while a page scrolls. Feed it the finger's vertical movement
 * ([onScroll], negative = the page moves up, i.e. the user scrolls down). A direction must run for [hideAfterPx] / [showAfterPx]
 * before the bar changes, and a reversal starts the count again, so tiny scrolls and jitter never flip it.
 * [pinned] (Start Page, `mackdex://` pages, typing) keeps the bar visible whatever the scroll does.
 */
class ScrollChromeBehavior(private val hideAfterPx: Float = 48f, private val showAfterPx: Float = 24f) {
    var hidden = false
        private set
    private var run = 0f

    /** Returns the new hidden state when it changed, null otherwise. */
    fun onScroll(dy: Float, atTop: Boolean, atBottom: Boolean, pinned: Boolean): Boolean? {
        if (pinned || atTop) return reveal()
        if (dy == 0f) return null
        // A change of direction restarts the count.
        if (run != 0f && (run > 0f) != (dy > 0f)) run = 0f
        run += dy
        return when {
            !hidden && run <= -hideAfterPx -> { run = 0f; hidden = true; true }
            hidden && run >= showAfterPx -> reveal()
            hidden && atBottom -> reveal()
            else -> null
        }
    }

    /** Shows the bar at once (page top, pinned page, new tab). Null when it was already shown. */
    fun reveal(): Boolean? { run = 0f; return if (hidden) { hidden = false; false } else null }
}

/** The top row of the phone menu sheet: the actions you need most while a page is open. */
enum class MobileUtility(val label: String, val icon: String) {
    BACK("Back", "back"), FORWARD("Forward", "forward"), RELOAD("Reload", "reset"), BOOKMARK("Bookmark", "star"), SHARE("Share", "share"), SUPPORT("Support", "heart");
}

/** The tiles of the phone menu sheet, in reading order (four per row). Every tile has exactly one action in the UI layer. */
enum class MobileTile(val label: String, val icon: String) {
    NEW_TAB("New tab", "tab"), GUEST("Guest", "private"), HISTORY("History", "history"), DOWNLOADS("Downloads", "download"),
    BOOKMARKS("Bookmarks", "star"), FIND("Find in page", "find"), DESKTOP_SITE("Desktop site", "layout"), SCREENSHOT("Screenshot", "camera"),
    PRINT("Print / PDF", "print"), SHIELDS("Shields", "shield"), CUSTOMIZE("Customize", "palette"), SETTINGS("Settings", "settings"),
    ZOOM("Zoom", "zoomIn"), THEME("Theme", "private");

    companion object {
        const val COLUMNS = 4
        val rows: List<List<MobileTile>> get() = entries.chunked(COLUMNS)
    }
}

/** Entries of the quick popup on the tab-count pill (long press). */
enum class TabPillAction(val label: String) { NEW_TAB("New tab"), NEW_GUEST_TAB("New Guest tab"), CLOSE_TAB("Close current tab") }
