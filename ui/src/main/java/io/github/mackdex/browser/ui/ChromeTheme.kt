package io.github.mackdex.browser.ui

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit

/** The user's Theme setting (Settings, Appearance and layout). */
enum class ThemeChoice(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }

/**
 * The one place that decides what the chrome looks like: which of the four layouts, and Light or Dark.
 * It owns the current [ChromeStyle] and [Kit]; views read them (never cache them) and re-style when [onChange] fires.
 * "System" follows the device's night mode; Light and Dark override it, for the chrome and for web pages.
 */
class ChromeTheme(private val context: Context, private val prefs: SharedPreferences) {
    var choice: ThemeChoice = ThemeChoice.entries.firstOrNull { it.name == prefs.getString(KEY, null) } ?: ThemeChoice.SYSTEM
        private set
    var layout: LayoutStyle = LayoutStyle.WIN11
        private set
    /** The colour theme of the active profile. */
    var palette: io.github.mackdex.browser.engine.Palette = io.github.mackdex.browser.engine.Palettes.all.first()
        private set
    var style: ChromeStyle = ChromeStyle.of(layout, systemDark())
        private set
    var kit: Kit = Kit(context, style)
        private set
    val dark: Boolean get() = style.dark

    private val listeners = ArrayList<() -> Unit>()
    fun onChange(l: () -> Unit) { listeners += l }

    init { applyNightMode() }

    fun setChoice(c: ThemeChoice) {
        if (c == choice) return
        choice = c
        prefs.edit { putString(KEY, c.name) }
        applyNightMode()
        rebuild()
    }

    /** The layout the window is using right now (user choice, else the one MackDex asked for). */
    fun setLayout(l: LayoutStyle) {
        val effective = if (l == LayoutStyle.AUTO) LayoutStyle.WIN11 else l
        if (effective == layout && style.dark == wantDark()) return
        layout = effective; rebuild()
    }

    /** Switches the colour theme (the active profile's). Re-skins the whole chrome. */
    fun setPalette(p: io.github.mackdex.browser.engine.Palette) { if (p.id == palette.id) return; palette = p; rebuild() }

    /** What the current layout and mode look like with no colour theme, for the default swatch. */
    fun untinted(): ChromeStyle = ChromeStyle.of(layout, style.dark)

    /** The device switched night mode while the app is open (only matters for System). */
    fun onSystemUiModeChanged() { if (choice == ThemeChoice.SYSTEM && style.dark != systemDark()) rebuild() }

    private fun wantDark() = when (choice) { ThemeChoice.DARK -> true; ThemeChoice.LIGHT -> false; ThemeChoice.SYSTEM -> systemDark() }
    private fun systemDark() = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun rebuild() {
        style = ChromeStyle.of(layout, wantDark()).tinted(palette); kit = Kit(context, style)
        listeners.toList().forEach { it() }
    }

    /** Lets web pages see the same preference (`prefers-color-scheme`) and the window follow it. */
    private fun applyNightMode() {
        AppCompatDelegate.setDefaultNightMode(when (choice) {
            ThemeChoice.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            ThemeChoice.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            ThemeChoice.DARK -> AppCompatDelegate.MODE_NIGHT_YES
        })
    }

    private companion object { const val KEY = "theme_choice" }
}
