package io.github.mackweb.browser.ui

import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.mackweb.browser.engine.SaveTarget
import io.github.mackweb.browser.engine.ThreadPolicy

/** Downloads settings. [threads] 0 means Auto (8 connections); 1 is one plain stream. Read live at the start of every download. */
class DownloadPrefs(private val prefs: SharedPreferences) {
    var threads: Int
        get() = prefs.getInt(PrefKeys.DL_THREADS, 0).let { if (it == 0 || it in ThreadPolicy.choices) it else 0 }
        set(v) = prefs.edit { putInt(PrefKeys.DL_THREADS, v) }
    val effectiveThreads get() = threads.let { if (it == 0) ThreadPolicy.AUTO else it }
    var maxConcurrent: Int
        get() = prefs.getInt(PrefKeys.DL_MAX_CONCURRENT, 2).coerceIn(1, 4)
        set(v) = prefs.edit { putInt(PrefKeys.DL_MAX_CONCURRENT, v.coerceIn(1, 4)) }
    var notifAsked: Boolean
        get() = prefs.getBoolean(PrefKeys.DL_NOTIF_ASKED, false)
        set(v) = prefs.edit { putBoolean(PrefKeys.DL_NOTIF_ASKED, v) }
    var wifiOnly: Boolean
        get() = prefs.getBoolean(PrefKeys.DL_WIFI_ONLY, false)
        set(v) = prefs.edit { putBoolean(PrefKeys.DL_WIFI_ONLY, v) }
    /** "Ask where to save files": the "Choose where to download" dialog before each download. On by default; its "Don't show again" box turns it off. */
    var askWhere: Boolean
        get() = prefs.getBoolean(PrefKeys.DL_ASK_WHERE, true)
        set(v) = prefs.edit { putBoolean(PrefKeys.DL_ASK_WHERE, v) }
    /** The folder used when the dialog is off, and the one the dialog starts on: the last one chosen. */
    var target: SaveTarget
        get() = SaveTarget.decode(prefs.getString(PrefKeys.DL_TARGET, null))
        set(v) = prefs.edit { putString(PrefKeys.DL_TARGET, v.encode()) }
    /** Where one download goes when it finishes (kept with the download so a later change of the default does not move it). */
    fun targetOf(id: Long): SaveTarget = SaveTarget.decode(prefs.getString(PrefKeys.DL_TARGET_PREFIX + id, null))
    fun setTargetOf(id: Long, t: SaveTarget) = prefs.edit { putString(PrefKeys.DL_TARGET_PREFIX + id, t.encode()) }
    fun forgetTarget(id: Long) = prefs.edit { remove(PrefKeys.DL_TARGET_PREFIX + id) }

    /** A passcode is set on the private tabs ("Lock private tabs"), so some may be held out of the tab list. */
    val privateLockOn: Boolean get() = prefs.getString(PrefKeys.PRIVATE_LOCK_HASH, null) != null

    private var wifiWatch: SharedPreferences.OnSharedPreferenceChangeListener? = null
    /** Calls [changed] whenever "Wi-Fi only" is switched, from whichever screen. Kept here: the preferences hold listeners weakly. */
    fun onWifiOnlyChanged(changed: () -> Unit) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == PrefKeys.DL_WIFI_ONLY) changed() }
        wifiWatch = listener
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }
}
