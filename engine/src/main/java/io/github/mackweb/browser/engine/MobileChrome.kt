package io.github.mackweb.browser.engine

/** Where the phone layout puts its address bar. Bottom is the thumb zone and the default; Top is the classic place. */
enum class AddressBarPosition(val label: String) {
    /** Top pill address bar plus a five-button bottom navigation bar (the phone default). */
    SPLIT("Split"), BOTTOM("Bottom"), TOP("Top");

    companion object {
        /** The saved name, or [SPLIT] for anything missing or unknown. */
        fun parse(name: String?) = entries.firstOrNull { it.name == name } ?: SPLIT

        /** What the chrome looks like for a position: [PhoneBars.split] = pill on top plus the five-button bottom bar, [PhoneBars.barOnTop] = the address bar is at the top. The desktop chrome ignores the position. */
        fun bars(position: AddressBarPosition, phone: Boolean): PhoneBars =
            if (!phone) PhoneBars(split = false, barOnTop = false)
            else PhoneBars(split = position == SPLIT, barOnTop = position != BOTTOM)
    }
}

/** The result of [AddressBarPosition.bars]. For the desktop chrome the single toolbar is laid out by the desktop code, so both flags are false there. */
data class PhoneBars(val split: Boolean, val barOnTop: Boolean)

/**
 * Decides when the phone address bar slides away and comes back while a page scrolls. Feed it the finger's vertical movement
 * ([onScroll], negative = the page moves up, i.e. the user scrolls down). A direction must run for [hideAfterPx] / [showAfterPx]
 * before the bar changes, and a reversal starts the count again, so tiny scrolls and jitter never flip it.
 * [pinned] (Start Page, `mack://` pages, typing) keeps the bar visible whatever the scroll does.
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

    /** Takes the bar away without a scroll (app mode). True when it was shown. */
    fun hide(): Boolean { run = 0f; return if (hidden) false else { hidden = true; true } }

    /** Shows the bar at once (page top, pinned page, new tab). Null when it was already shown. */
    fun reveal(): Boolean? { run = 0f; return if (hidden) { hidden = false; false } else null }
}

/** The top row of the phone menu sheet: the actions you need most while a page is open. */
enum class MobileUtility(val label: String, val icon: String) {
    BACK("Back", "back"), FORWARD("Forward", "forward"), RELOAD("Reload", "reset"), BOOKMARK("Bookmark", "star"), SHARE("Share", "share"), SUPPORT("Support", "heart");
}

/** The tiles of the phone menu sheet, in reading order (four per row). Every tile has exactly one action in the UI layer. */
enum class MobileTile(val label: String, val icon: String) {
    NEW_TAB("New tab", "tab"), GUEST("Guest", "guest"), HISTORY("History", "history"), DOWNLOADS("Downloads", "download"),
    BOOKMARKS("Bookmarks", "star"), FIND("Find in page", "find"), DESKTOP_SITE("Desktop site", "layout"), SCREENSHOT("Screenshot", "camera"),
    PRINT("Print / PDF", "print"), SHIELDS("Shields", "shield"), CUSTOMIZE("Customize", "palette"), SETTINGS("Settings", "settings"), READER("Reader", "reader"),
    SCRIPTS("Scripts", "code"), DEVICES("Devices", "device");

    companion object {
        const val COLUMNS = 4
        val rows: List<List<MobileTile>> get() = entries.chunked(COLUMNS)
    }
}

/**
 * How many equal columns the rows of labelled buttons in the phone menu sheet get: the usual count, or fewer when a word of a label
 * would be cut in its column (large text, long words). [choices] are in order of preference.
 */
object SheetColumns {
    fun fit(choices: List<Int>, widthPx: Int, paddingPx: Int, widestWordPx: Float): Int =
        choices.firstOrNull { widthPx / it - paddingPx >= widestWordPx } ?: choices.last()
}

/** Entries of the quick popup on the tab-count pill (long press). */
enum class TabPillAction(val label: String) { NEW_TAB("New tab"), NEW_GUEST_TAB("New Guest tab"), CLOSE_TAB("Close current tab") }
