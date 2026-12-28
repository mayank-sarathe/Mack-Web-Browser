package io.github.mackweb.browser.ui

import android.content.SharedPreferences
import io.github.mackweb.browser.engine.ClearOnClose

/**
 * Carries out "Clear when Mack closes" ([ClearOnClose]) for every profile that has it on: when Mack is closed, and at its next
 * start for a process Android ended. [clearHistoryOf] takes a profile's preferences suffix; the profile in use is cleared
 * through its own open store, so nothing kept in memory is written back. [clearSiteData] takes the engine's profile name.
 */
class CloseCleaner(
    private val prefs: SharedPreferences, private val profiles: ProfileRepository,
    private val clearSiteData: (engineProfile: String) -> Unit = {}, private val clearHistoryOf: (suffix: String) -> Unit = {},
) {
    private val generation = ++latest

    fun choice(id: String = profiles.activeId) = profiles.suffix(id).let {
        ClearOnClose.Choice(
            prefs.getBoolean(PrefKeys.CLOSE_CLEARS_HISTORY + it, false), prefs.getBoolean(PrefKeys.CLOSE_CLEARS_TABS + it, false),
            prefs.getBoolean(PrefKeys.CLOSE_CLEARS_COOKIES + it, false),
        )
    }

    fun set(c: ClearOnClose.Choice, id: String = profiles.activeId) {
        val s = profiles.suffix(id)
        prefs.edit().putBoolean(PrefKeys.CLOSE_CLEARS_HISTORY + s, c.history).putBoolean(PrefKeys.CLOSE_CLEARS_TABS + s, c.tabs)
            .putBoolean(PrefKeys.CLOSE_CLEARS_COOKIES + s, c.cookies).apply()
    }

    /** The profile is being deleted. */
    fun forget(id: String) {
        val s = profiles.suffix(id)
        prefs.edit().remove(PrefKeys.CLOSE_CLEARS_HISTORY + s).remove(PrefKeys.CLOSE_CLEARS_TABS + s).remove(PrefKeys.CLOSE_CLEARS_COOKIES + s).apply()
    }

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
        }
    }

    internal companion object {
        /** What [SessionStore] writes. */
        val SESSION_KEYS = listOf(PrefKeys.SESSION, PrefKeys.GROUPS, PrefKeys.TGROUPS, PrefKeys.TGROUP_OF, PrefKeys.PINNED, PrefKeys.MUTED, PrefKeys.PDF_TABS, PrefKeys.INDEX)
        private val starts = ClearOnClose.Starts()
        private var latest = 0
    }
}
