package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.NewTabPrefs
import io.github.mackweb.browser.engine.Shortcut
import io.github.mackweb.browser.engine.UrlPolicy
import io.github.mackweb.browser.shields.ShieldsRequestFilter
import org.json.JSONArray

/** Turns the Material You page's whole shortcut list (`[{"name","url"}]`) into the per-profile list the Classic Start Page also shows. */
object ShortcutSync {
    fun fromPage(arr: JSONArray): List<Shortcut> {
        val fresh = ArrayList<Shortcut>()
        for (k in 0 until minOf(arr.length(), NewTabPrefs.MAX_SHORTCUTS)) {
            val o = arr.optJSONObject(k) ?: continue
            val url = UrlPolicy.resolveInput(o.optString("url").trim())
            if (!UrlPolicy.isNavigable(url) || url == UrlPolicy.BLANK) continue
            fresh += Shortcut(o.optString("name").trim().ifEmpty { ShieldsRequestFilter.hostOf(url)?.removePrefix("www.") ?: url }.take(40), url)
        }
        return fresh
    }
}
