package io.github.mackdex.browser.engine

/** Decides how many bookmark chips fit in the bar; the rest go behind the `»` chevron. Widths are measured by the caller, never assumed. */
object BookmarksBarBudget {
    /**
     * @param widths measured width of every chip, in bar order
     * @param available width the chip row may use (the bar minus the All Bookmarks button and padding)
     * @param overflowWidth width of the `»` button, reserved only when something has to overflow
     * @param gap space between two chips
     * @return how many leading chips are shown; the rest overflow
     */
    fun visibleCount(widths: List<Int>, available: Int, overflowWidth: Int, gap: Int): Int {
        if (widths.isEmpty()) return 0
        fun used(n: Int) = widths.take(n).sum() + gap * (n - 1).coerceAtLeast(0)
        if (used(widths.size) <= available) return widths.size
        var n = widths.size - 1
        while (n > 0 && used(n) + gap + overflowWidth > available) n--
        return n
    }
}

/** When the bookmarks bar shows (Settings, Appearance & Layout). */
enum class BookmarksBarMode(val label: String) {
    ALWAYS("Always show"), NEW_TAB("Only on New Tab"), HIDE("Hide");

    fun showsOn(isNewTab: Boolean) = when (this) { ALWAYS -> true; NEW_TAB -> isNewTab; HIDE -> false }

    /** What Ctrl+Shift+B switches to, given whether the bar is on screen right now. */
    fun toggled(visibleNow: Boolean) = if (visibleNow) HIDE else ALWAYS
}
