package io.github.mackdex.browser.ui

import android.content.SharedPreferences
import androidx.core.content.edit

/** Desktop-site and zoom defaults that every tab follows. */
class PageDefaults(private val prefs: SharedPreferences, private val model: TabsModel, private val signals: UiSignals) {
    var desktopMode = prefs.getBoolean(PrefKeys.DESKTOP, true)
        private set
    var zoom = prefs.getInt(PrefKeys.ZOOM, 100)
        private set

    fun setDesktopMode(enabled: Boolean) {
        desktopMode = enabled
        prefs.edit { putBoolean(PrefKeys.DESKTOP, enabled) }
        model.tabs.forEach { it.setDesktopMode(enabled) }
        model.current?.reload()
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
        signals.toast("Zoom $zoom%")
    }

    private companion object { val ZOOM_STEPS = listOf(50, 75, 90, 100, 110, 125, 150, 175, 200) }
}
