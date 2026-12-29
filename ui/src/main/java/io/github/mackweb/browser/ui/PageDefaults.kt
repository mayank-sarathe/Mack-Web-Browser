package io.github.mackweb.browser.ui

import android.content.SharedPreferences
import androidx.core.content.edit

/** Desktop-site and zoom defaults that every tab follows. */
class PageDefaults(private val prefs: SharedPreferences, private val model: TabsModel, private val signals: UiSignals) {
    var desktopMode = prefs.getBoolean(PrefKeys.DESKTOP, true)
        private set
    var zoom = prefs.getInt(PrefKeys.ZOOM, 100)
        private set
    var forceZoom = prefs.getBoolean(PrefKeys.FORCE_ZOOM, false)
        private set

    /** Open pages take it at once, without a reload that would lose what was typed into them. */
    fun setForceZoom(on: Boolean) {
        forceZoom = on
        prefs.edit { putBoolean(PrefKeys.FORCE_ZOOM, on) }
        model.tabs.forEach { it.setForceZoom(on) }
    }

    /** [reload] false is for an automatic orientation change: the page keeps its scroll position and the new flavour applies to the next load. */
    fun setDesktopMode(enabled: Boolean, reload: Boolean = true) {
        desktopMode = enabled
        prefs.edit { putBoolean(PrefKeys.DESKTOP, enabled) }
        model.tabs.forEach { it.setDesktopMode(enabled) }
        if (reload) model.current?.reload()
        signals.refreshToolbar()
    }

    fun stepZoom(dir: Int) {
        val i = ZOOM_STEPS.indexOfFirst { it >= zoom }.let { if (it < 0) ZOOM_STEPS.lastIndex else it }
        val next = if (dir > 0) ZOOM_STEPS.getOrElse(if (ZOOM_STEPS[i] > zoom) i else i + 1) { ZOOM_STEPS.last() }
        else ZOOM_STEPS.getOrElse(if (ZOOM_STEPS[i] < zoom) i else i - 1) { ZOOM_STEPS.first() }
        setZoom(next)
    }

    fun setZoom(percent: Int) {
        zoom = percent.coerceIn(50, 200)
        prefs.edit { putInt(PrefKeys.ZOOM, zoom) }
        model.tabs.forEach { it.setZoomPercent(zoom) }
        signals.toast(signals.words(R.string.zoom_percent, zoom))
    }

    private companion object { val ZOOM_STEPS = listOf(50, 75, 90, 100, 110, 125, 150, 175, 200) }
}
