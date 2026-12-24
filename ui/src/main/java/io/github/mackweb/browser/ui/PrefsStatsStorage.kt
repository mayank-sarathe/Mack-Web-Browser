package io.github.mackweb.browser.ui

import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.mackweb.browser.engine.StatsStorage

/** Keeps the Privacy card's numbers and switches in a SharedPreferences file of their own. */
class PrefsStatsStorage(private val prefs: SharedPreferences) : StatsStorage {
    override fun getLong(key: String) = prefs.getLong(key, 0L)
    override fun putLong(key: String, value: Long) = prefs.edit { putLong(key, value) }
    override fun getBoolean(key: String, default: Boolean) = prefs.getBoolean(key, default)
    override fun putBoolean(key: String, value: Boolean) = prefs.edit { putBoolean(key, value) }
}
