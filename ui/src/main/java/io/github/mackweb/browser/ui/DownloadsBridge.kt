package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.UrlPolicy
import org.json.JSONObject

/**
 * The Android half of [DownloadsPayload]: answers the Start Pages' Turbo panel from the real [DownloadController] and [DownloadPrefs],
 * and keeps open panels current. Told about changes the same way the toolbar badge is ([kick], from `signals.renderPanel`); while a
 * download moves it sends a watching page fresh numbers twice a second, and a page that is not watching only when a row appears, leaves
 * or changes stage. Nothing is sent to a tab that is not a Start Page on screen.
 */
class DownloadsBridge(
    private val downloads: DownloadController, private val prefs: DownloadPrefs, private val signals: UiSignals,
    /** The Start Page tabs the user can see right now (the front tab and the split pane). */
    private val shownTabs: () -> List<EngineTab>,
) {
    private val watchers: MutableSet<EngineTab> = java.util.Collections.newSetFromMap(java.util.WeakHashMap())
    /** The rows' words in the app's language; set by the composition root. */
    var wording: DownloadsPayload.Wording = DownloadsPayload.Wording.ENGLISH
    private val told = java.util.WeakHashMap<EngineTab, String>()
    private var lastPush = 0L
    private val tick = Runnable { push() }

    private fun items(tab: EngineTab): List<DownloadsPayload.Item> = DownloadsPayload.visibleTo(downloads.allRows().map { r ->
        DownloadsPayload.Item(r.d.id, r.d.name, r.d.kind, r.state, r.stage, r.done, r.total, r.bytesPerSecond, r.threads, r.d.error, r.d.priv, r.d.profile, !r.d.uri.isNullOrBlank(), r.linkExpired)
    }, tab.isPrivate, tab.profile)

    /** The `downloads` object for [tab]'s Start Page. */
    fun state(tab: EngineTab): JSONObject = DownloadsPayload.json(items(tab), prefs.wifiOnly, prefs.askWhere, prefs.maxConcurrent, System.currentTimeMillis(), wording)

    /** A `dl:` message from [tab]'s Start Page (not `dl:threads:`, which is the Connections setting). Anything that fails the rules is dropped. */
    fun handle(tab: EngineTab, message: String) {
        if (tab.url != UrlPolicy.BLANK) return
        when (val m = DownloadsPayload.parse(message) ?: return) {
            is DownloadsPayload.Msg.Watch -> if (m.on) watchers += tab else watchers -= tab
            is DownloadsPayload.Msg.Wifi -> prefs.wifiOnly = m.on
            is DownloadsPayload.Msg.Ask -> prefs.askWhere = m.on
            is DownloadsPayload.Msg.Max -> prefs.maxConcurrent = m.n
            is DownloadsPayload.Msg.PauseAll -> items(tab).filter { DownloadsPayload.Verb.PAUSE in DownloadsPayload.can(it) }.forEach { downloads.pause(it.id) }
            is DownloadsPayload.Msg.Act -> {
                val it = DownloadsPayload.target(m, items(tab)) ?: return
                when (m.verb) {
                    DownloadsPayload.Verb.PAUSE -> downloads.pause(it.id)
                    DownloadsPayload.Verb.RESUME -> downloads.resume(it.id)
                    DownloadsPayload.Verb.CANCEL -> downloads.cancel(it.id)
                    DownloadsPayload.Verb.RETRY -> downloads.retry(it.id)
                    DownloadsPayload.Verb.OPEN -> downloads.open(it.id)
                }
            }
        }
        told.remove(tab)                 // this page is answered at once, whatever was sent before
        signals.renderPanel()            // the Downloads list, the flyout and the toolbar badge follow; that also calls kick()
    }

    /** Download state may have changed (start, finish, pause, a setting): tell the pages that show it, at most twice a second. */
    fun kick() { signals.ui.removeCallbacks(tick); push() }

    private fun push() {
        val tabs = shownTabs().filter { it.url == UrlPolicy.BLANK }
        if (tabs.isEmpty()) return
        val now = android.os.SystemClock.uptimeMillis()
        val forced = tabs.any { told[it] == null }
        if (!forced && now - lastPush < MIN_GAP) { signals.ui.postDelayed(tick, MIN_GAP - (now - lastPush)); return }
        var moving = false; var watched = false
        tabs.forEach { tab ->
            val list = items(tab)
            val sig = DownloadsPayload.signature(list, prefs.wifiOnly, prefs.askWhere, prefs.maxConcurrent)
            val watching = tab in watchers
            if (DownloadsPayload.moving(list)) { moving = true; if (watching) watched = true }
            if (watching || told[tab] != sig) {
                told[tab] = sig
                tab.postToPage(PrefKeys.HOME_BRIDGE, JSONObject().put("type", "dl")
                    .put("downloads", DownloadsPayload.json(list, prefs.wifiOnly, prefs.askWhere, prefs.maxConcurrent, System.currentTimeMillis(), wording)).toString())
            }
        }
        lastPush = now
        if (moving) signals.ui.postDelayed(tick, if (watched) MIN_GAP else IDLE_GAP)
    }

    private companion object { const val MIN_GAP = 500L; const val IDLE_GAP = 2000L }
}
