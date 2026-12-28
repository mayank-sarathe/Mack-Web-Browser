package io.github.mackweb.browser.engine

/**
 * "Clear when Mack closes": off until the user switches it on, per profile. It runs when Mack is closed and again at its next
 * start, because Android can end Mack without telling it. A new process is such a start; an activity that is only rebuilt is not.
 * Private tabs are not part of it: they follow the private lock's own "on close" choice. Pure.
 */
object ClearOnClose {
    data class Choice(val history: Boolean = false, val tabs: Boolean = false, val cookies: Boolean = false) { val any get() = history || tabs || cookies }

    /** One per process: says whether the start happening now follows a close. */
    class Starts {
        private var due = true
        /** A new activity is starting. [restarting]: Mack restarted itself and promised to bring the tabs back. */
        fun take(restarting: Boolean): Boolean { val d = due && !restarting; due = false; return d }
        /** Mack was closed: the next start in this process clears too. */
        fun closed() { due = true }
    }

    const val TITLE = "Clear when Mack closes"
    const val NOTE = "For this profile. Android ending Mack in the background counts as closing it. Private tabs follow their own setting."
    const val HISTORY = "History"
    const val HISTORY_NOTE = "Visited pages. Tabs that come back are added again when they load."
    const val COOKIES = "Cookies and site data"
    const val COOKIES_NOTE = "Signs you out of sites. Cookies, stored site data and cache."
    const val TABS = "Open tabs"
    const val TABS_NOTE = "Including pinned tabs and tab groups. Mack starts on a new tab."
}
