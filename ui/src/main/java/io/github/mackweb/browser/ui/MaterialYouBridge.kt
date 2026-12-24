package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.UrlPolicy
import org.json.JSONArray
import org.json.JSONObject

/**
 * The native half of the Material You Start Page's `chrome.*` shim (`my-shim.js`). It answers over the same `mackdexHome` channel as the
 * Classic page: `bm:` (bookmarks), `suggest:` (search suggestions, only when the Search suggestions switch in Settings is on),
 * `fav:` (site icons from the local icon store) and `tab:` (open a link in a new tab). Returns false for any other message.
 */
class MaterialYouBridge(
    private val bookmarks: ChromeBookmarksApi,
    private val search: SearchBook,
    private val favicons: FaviconStore,
    private val openTab: (String) -> Unit,
    private val resolve: (String) -> String,
    private val ui: android.os.Handler,
    private val bookmarksChanged: () -> Unit,
    private val newTab: NewTabController,
    private val openBookmarksPage: () -> Unit = {},
    private val openPage: (io.github.mackweb.browser.engine.InternalPage, String?) -> Unit = { _, _ -> },
) {
    fun handle(tab: EngineTab, message: String): Boolean {
        when {
            message == "my" -> newTab.pushMy(tab)
            message == "page:bookmarks" -> openBookmarksPage() // the sidebar's "Manage all bookmarks" link (mack://bookmarks)
            message.startsWith("page:") -> io.github.mackweb.browser.engine.PageRoutes.parse(message)?.let { (page, section) -> openPage(page, section) } // page:shields, page:settings:privacy ...: a WebView refuses mack:// addresses, so the page asks by name
            message.startsWith("engine:set:") -> {
                val id = message.removePrefix("engine:set:")
                if (search.all().any { it.id == id }) search.defaultId = id
                newTab.pushMy(tab)
            }
            message.startsWith("bm:") -> {
                val reply = bookmarks.handle(message.removePrefix("bm:"))
                if (message.contains("\"op\":\"create\"") || message.contains("\"op\":\"remove\"") || message.contains("\"op\":\"update\"")) bookmarksChanged()
                tab.postToPage(PrefKeys.HOME_BRIDGE, reply)
            }
            message.startsWith("suggest:") -> {
                val q = message.removePrefix("suggest:").trim().take(200)
                if (q.isEmpty() || !search.suggestions) { reply(tab, q, emptyList()); return true }
                Thread { val items = try { search.fetchSuggestions(q) } catch (_: Exception) { emptyList() }; ui.post { reply(tab, q, items) } }.apply { isDaemon = true }.start()
            }
            message.startsWith("fav:") -> tab.postToPage(PrefKeys.HOME_BRIDGE, JSONObject().put("type", "icons").put("icons", favicons.iconsJson(listOf(message.removePrefix("fav:").trim().take(253)))).toString())
            message.startsWith("tab:") -> resolve(message.removePrefix("tab:")).takeIf { UrlPolicy.isNavigable(it) && it != UrlPolicy.BLANK }?.let(openTab)
            else -> return false
        }
        return true
    }

    private fun reply(tab: EngineTab, q: String, items: List<String>) =
        tab.postToPage(PrefKeys.HOME_BRIDGE, JSONObject().put("type", "suggest").put("q", q).put("items", JSONArray(items.take(8))).toString())
}
