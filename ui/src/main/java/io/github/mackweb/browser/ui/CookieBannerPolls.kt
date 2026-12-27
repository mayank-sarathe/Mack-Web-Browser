package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.CookieBanners
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.shields.ShieldsRequestFilter
import org.json.JSONArray

/**
 * Generic cookie rules name a class or an id, so they can only be looked up against what a page really has. A few times after a page
 * finishes, this asks it for new ones and hides what the cookie lists match. No JavaScript interface is added to the page.
 */
class CookieBannerPolls(private val shields: ShieldsRequestFilter, private val signals: UiSignals) {
    private val scheduled = HashMap<Int, String>() // tab id -> page being polled

    private val early = HashMap<Int, String>() // tab id -> page already asked once while still loading

    fun onProgress(tab: EngineTab, progress: Int) {
        val url = tab.url
        if (progress < 100) {
            scheduled.remove(tab.id)
            if (progress < 60) early.remove(tab.id)
            else if (early[tab.id] != url && !tab.isErrorPage && shields.hidesCookieBanners(url, tab.isPrivate)) { early[tab.id] = url; poll(tab, url); click(tab, url) }
            return
        }
        if (tab.isErrorPage || scheduled[tab.id] == url || !shields.hidesCookieBanners(url, tab.isPrivate)) return
        scheduled[tab.id] = url
        click(tab, url) // the script runs once per document, so the earlier call above does not click twice
        CookieBanners.POLL_DELAYS_MS.forEach { signals.ui.postDelayed({ poll(tab, url) }, it) }
    }

    private fun click(tab: EngineTab, url: String) {
        shields.cookieClickScript(url, tab.isPrivate)?.let { tab.runScript(it) }
    }

    private fun poll(tab: EngineTab, url: String) {
        if (tab.url != url || tab.isSleeping || !shields.hidesCookieBanners(url, tab.isPrivate)) return
        tab.evaluate(CookieBanners.COLLECT_JS) { json ->
            if (json == null || tab.url != url) return@evaluate
            val (classes, ids) = try { JSONArray(json).let { strings(it.getJSONArray(0)) to strings(it.getJSONArray(1)) } } catch (_: Exception) { return@evaluate }
            shields.cookieClassIdScript(url, classes, ids, tab.isPrivate)?.let { tab.runScript(it) }
        }
    }

    private fun strings(a: JSONArray) = (0 until minOf(a.length(), 2000)).map { a.optString(it) }
}
