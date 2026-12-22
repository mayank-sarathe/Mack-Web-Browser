package io.github.mackdex.browser.ui

import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.mackdex.browser.engine.KeyValue
import io.github.mackdex.browser.engine.NewTabPrefs
import io.github.mackdex.browser.engine.Palette

/**
 * Saves each profile's colour theme, New Tab backdrop and shortcuts (the rules live in [NewTabPrefs], which has no Android in it).
 * Choosing a palette re-skins the whole chrome through [ChromeTheme] at once, in Light and Dark.
 */
class ThemePaletteStore(prefs: SharedPreferences, private val theme: ChromeTheme, private val activeProfile: () -> String) {
    val data = NewTabPrefs(object : KeyValue {
        override fun get(key: String) = prefs.getString(key, null)
        override fun put(key: String, value: String?) = prefs.edit { if (value == null) remove(key) else putString(key, value) }
    })

    val active: Palette get() = data.palette(activeProfile())

    /** Applies the active profile's palette to the chrome (call after start and after a profile switch). */
    fun apply() = theme.setPalette(active)

    fun choose(id: String) { data.setPalette(activeProfile(), id); apply() }
}
