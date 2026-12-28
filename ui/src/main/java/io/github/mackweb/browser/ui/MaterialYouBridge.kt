package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.UrlPolicy
import org.json.JSONArray
import org.json.JSONObject

/**
 * The native half of the Material You Start Page's `chrome.*` shim (`my-shim.js`). It answers over the same `mackdexHome` channel as the
 * Classic page: `bm:` (bookmarks), `suggest:` (search suggestions, only when the Search suggestions switch in Settings is on; never in a private or Guest tab),
 * `fav:` (site icons from the local icon store) and `tab:` (open a link in a new tab). Returns false for any other message.
 */
/** What the bridge needs from the search settings, the icon store and the Start Page state (so the bridge can be tested without Android). */
interface MySearch { fun all(): List<io.github.mackweb.browser.engine.SearchEngine>; var defaultId: String; val suggestions: Boolean; fun fetchSuggestions(q: String): List<String> }
interface MyIcons { fun iconsJson(hosts: Collection<String>): JSONObject }
interface MyPage { fun pushMy(tab: EngineTab) }

class MaterialYouBridge(
    private val bookmarks: ChromeBookmarksApi,
    private val search: MySearch,
    private val favicons: MyIcons,
    private val openTab: (String) -> Unit,
    private val resolve: (String) -> String,
    private val postToUi: (() -> Unit) -> Unit,
    private val bookmarksChanged: () -> Unit,
    private val newTab: MyPage,
    private val openBookmarksPage: () -> Unit = {},
    private val openPage: (io.github.mackweb.browser.engine.InternalPage, String?) -> Unit = { _, _ -> },
    private val chips: ChipHandler = object : ChipHandler { override fun handle(message: String) = false },
    private val startTour: () -> Unit = {},
    private val openNews: () -> Unit = {},
) {
    fun handle(tab: EngineTab, message: String): Boolean {
        when {
            message == "my" -> newTab.pushMy(tab)
            message == "page:bookmarks" -> openBookmarksPage() // the sidebar's "Manage all bookmarks" link (mack://bookmarks)
            message == "page:tour" -> startTour() // Customize > Take the tour (Material You) and Customize > Setup guide (Classic): the setup guide, from its first choice
            message == "news:open" -> openNews() // Customize > What is new: this version's notes
            message.startsWith("page:") -> io.github.mackweb.browser.engine.PageRoutes.parse(message)?.let { (page, section) -> openPage(page, section) } // page:shields, page:settings:privacy ...: a WebView refuses mack:// addresses, so the page asks by name
            io.github.mackweb.browser.engine.StartChip.parse(message) != null -> chips.handle(message) // chip:gpc, chip:camera, chip:mic, chip:mackdex: the shared handler, same as Classic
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
                if (q.isEmpty() || !search.suggestions || !io.github.mackweb.browser.engine.RemoteSuggestions.allowed(tab.isPrivate, guest = false)) { reply(tab, q, emptyList()); return true } // a Guest's tabs are private ones
                Thread { val items = try { search.fetchSuggestions(q) } catch (_: Exception) { emptyList() }; postToUi { reply(tab, q, items) } }.apply { isDaemon = true }.start()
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
