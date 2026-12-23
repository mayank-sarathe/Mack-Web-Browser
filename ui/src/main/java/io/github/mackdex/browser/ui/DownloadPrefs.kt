package io.github.mackdex.browser.ui

import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.mackdex.browser.engine.ThreadPolicy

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
}
