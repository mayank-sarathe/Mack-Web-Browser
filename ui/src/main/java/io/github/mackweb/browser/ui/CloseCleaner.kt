package io.github.mackweb.browser.ui

import android.content.SharedPreferences
import io.github.mackweb.browser.engine.ClearOnClose

/**
 * Carries out "Clear when Mack closes" ([ClearOnClose]) for every profile that has it on: when Mack is closed, and at its next
 * start for a process Android ended. [clearHistoryOf] takes a profile's preferences suffix; the profile in use is cleared
 * through its own open store, so nothing kept in memory is written back. [clearSiteData] takes the engine's profile name.
 * [wipeState] deletes the saved Back history of a profile's tabs: it goes with the history and with the tabs.
 */
class CloseCleaner(
    private val prefs: SharedPreferences, private val profiles: ProfileRepository,
    private val clearSiteData: (engineProfile: String) -> Unit = {}, private val wipeState: (suffix: String) -> Unit = {},
    private val clearHistoryOf: (suffix: String) -> Unit = {},
) {
    private val generation = ++latest

    fun choice(id: String = profiles.activeId) = choiceOf(prefs, profiles.suffix(id))

    fun set(c: ClearOnClose.Choice, id: String = profiles.activeId) = setChoice(prefs, profiles.suffix(id), c)

    /** The profile is being deleted. */
    fun forget(id: String) = forgetChoices(prefs, profiles.suffix(id))

    /** Mack is about to restart itself and has promised the tabs: that start is not a close. */
    fun keepForRestart() { prefs.edit().putBoolean(PrefKeys.CLOSE_KEEP_ONCE, true).commit() } // commit: the process is killed next

    fun onStart(clearActiveHistory: () -> Unit) {
        val restarting = prefs.getBoolean(PrefKeys.CLOSE_KEEP_ONCE, false)
        if (restarting) prefs.edit().remove(PrefKeys.CLOSE_KEEP_ONCE).apply()
        if (starts.take(restarting)) clear(clearActiveHistory)
    }

    /** [finishing]: Mack is being closed, not just rebuilt. A newer activity's tabs and history are not this one's to clear. */
    fun onDestroy(finishing: Boolean, clearActiveHistory: () -> Unit) {
        if (!finishing || generation != latest) return
        starts.closed()
        clear(clearActiveHistory)
    }

    private fun clear(clearActiveHistory: () -> Unit) {
        for (p in profiles.all()) {
            val c = choice(p.id)
            if (!c.any) continue
            val s = profiles.suffix(p.id)
            if (c.cookies) clearSiteData(profiles.engineProfile(p.id))
            if (c.history) { if (p.id == profiles.activeId && !profiles.isGuest) clearActiveHistory() else clearHistoryOf(s) }
            if (c.tabs) prefs.edit().apply { SESSION_KEYS.forEach { remove(it + s) } }.apply()
            if (c.history || c.tabs) wipeState(s)
        }
    }

    internal companion object {
        /** What [SessionStore] writes. */
        val SESSION_KEYS = listOf(PrefKeys.SESSION, PrefKeys.TITLES, PrefKeys.GROUPS, PrefKeys.TGROUPS, PrefKeys.TGROUP_OF, PrefKeys.TGROUP_SHOWN, PrefKeys.PINNED, PrefKeys.MUTED, PrefKeys.PDF_TABS, PrefKeys.INDEX, PrefKeys.SESSION_STATE)
        // The switches are read and written here, not only through an instance: making a second [CloseCleaner] would take the
        // place of the activity's own one, which then clears nothing at close.
        fun choiceOf(prefs: SharedPreferences, suffix: String) = ClearOnClose.Choice(
            prefs.getBoolean(PrefKeys.CLOSE_CLEARS_HISTORY + suffix, false), prefs.getBoolean(PrefKeys.CLOSE_CLEARS_TABS + suffix, false),
            prefs.getBoolean(PrefKeys.CLOSE_CLEARS_COOKIES + suffix, false),
        )
        fun setChoice(prefs: SharedPreferences, suffix: String, c: ClearOnClose.Choice) {
            prefs.edit().putBoolean(PrefKeys.CLOSE_CLEARS_HISTORY + suffix, c.history).putBoolean(PrefKeys.CLOSE_CLEARS_TABS + suffix, c.tabs)
                .putBoolean(PrefKeys.CLOSE_CLEARS_COOKIES + suffix, c.cookies).apply()
        }
        /** The switches of one profile go. */
        fun forgetChoices(prefs: SharedPreferences, suffix: String) {
            prefs.edit().remove(PrefKeys.CLOSE_CLEARS_HISTORY + suffix).remove(PrefKeys.CLOSE_CLEARS_TABS + suffix).remove(PrefKeys.CLOSE_CLEARS_COOKIES + suffix).apply()
        }
        private val starts = ClearOnClose.Starts()
        private var latest = 0
    }
}
