package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.MaterialYouTheme
import io.github.mackweb.browser.engine.MeetingServices
import io.github.mackweb.browser.engine.SearchEngine
import org.json.JSONArray
import org.json.JSONObject

/**
 * The one message the Material You page asks for (`my`) and gets back as `{"type":"my", ...}`: live Privacy Stats, the Meetings catalog,
 * the search engines, the shortcuts and the theme. Built from the same sources the Classic page reads, so both stay in step.
 * One more object is added per tab when the message is sent: `downloads` (the Turbo panel's live list and the Downloads settings,
 * see [DownloadsPayload]); it also travels by itself as `{"type":"dl","downloads":{...}}` while a page is watching.
 */
object MyState {
    /** `helper` is "ready", "untrusted" or "missing" (the MackDex desktop shell); the page words it as "MackDex IPC ready" or "Standalone mode". */
    fun build(newtab: JSONObject, engines: List<SearchEngine>, defaultId: String, iconOf: (String) -> String?, helper: String): JSONObject {
        val privacy = newtab.optJSONObject("privacy") ?: JSONObject()
        return JSONObject().put("type", "my")
            .put("privacy", privacy)
            .put("shortcuts", newtab.optJSONArray("shortcuts") ?: JSONArray())
            .put("icons", newtab.optJSONObject("icons") ?: JSONObject())
            .put("theme", theme(newtab))
            .put("classic", classic(newtab))
            .put("meetings", JSONArray().also { a -> MeetingServices.ALL.forEach { s -> a.put(JSONObject().put("id", s.id).put("name", s.name).put("url", s.url).put("sub", s.sub).put("img", iconOf(s.id) ?: JSONObject.NULL)) } })
            .put("engines", JSONArray().also { a -> engines.forEach { e -> a.put(JSONObject().put("id", e.id).put("name", e.name).put("img", (if (e.builtIn) iconOf(e.id) else null) ?: JSONObject.NULL).put("color", String.format("#%06x", e.color and 0xFFFFFF))) } })
            .put("engine", defaultId)
            .put("helper", helper)
            .put("chips", newtab.optJSONObject("chips") ?: JSONObject())
            .put(TabLayoutBridge.STATE_KEY, newtab.optJSONObject(TabLayoutBridge.STATE_KEY) ?: JSONObject()) // the tab layout, for the Customize panel's "Tabs" row
            .put("hero", newtab.optBoolean("hero", true))
            .put("projects", newtab.optBoolean("projects", true))
            .put("projectList", newtab.optJSONArray("projectList") ?: JSONArray())
            .put("meetHosts", newtab.optJSONArray("meetHosts") ?: org.json.JSONArray())
            .put("turbo", newtab.optJSONObject("turbo") ?: JSONObject())
            .put("trio", trio(newtab.optString("trio")))
            .put("clock", newtab.optBoolean("clock", true))
            .put("big", newtab.optBoolean("big", false))
            .put("shieldDays", newtab.optJSONArray("shieldDays") ?: JSONArray())
            .put("share", newtab.optJSONObject("share") ?: share(null))
            .put("tour", newtab.optBoolean("tour", false))
            // `whatsNew` is passed on only when the browser has version notes: true while they are unseen, false once seen. Absent means no row.
            .also { o -> if (newtab.has("whatsNew")) o.put("whatsNew", newtab.optBoolean("whatsNew", false)) }
    }

    val TRIO = listOf("auto", "compact", "expanded")
    /** The stored trio style, or `auto` for anything unknown (a missing value, an old install, a bad message). */
    fun trio(raw: String?): String = raw?.trim()?.lowercase()?.takeIf { it in TRIO } ?: "auto"

    /**
     * What the page may say about screen sharing. The only thing the browser can vouch for today is a share that is running
     * ([liveUrl] = the address of the tab being shared): then `{state:"live", host}`. Otherwise `{state:"label"}`, which the page words as
     * "No app needed" and never as "Available" or "Ready": nothing has checked that.
     */
    fun share(liveUrl: String?): JSONObject {
        if (liveUrl == null) return JSONObject().put("state", "label")
        val host = liveUrl.substringAfter("://", liveUrl).substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@').substringBefore(':').removePrefix("www.").take(80)
        return JSONObject().put("state", "live").put("host", host)
    }

    /** A page panel (a side panel or bottom sheet of the Material You page) is open in a tab: Android Back closes it before anything else. */
    class PagePanels<K> {
        private val open = java.util.WeakHashMap<K, String>()
        /** `panel:<id>` marks one open, `panel:none` (or an empty id) clears it. Returns false for any other message. */
        fun onMessage(key: K, message: String): Boolean {
            if (!message.startsWith("panel:")) return false
            val id = message.removePrefix("panel:").trim().take(24)
            if (id.isEmpty() || id == "none" || !id.all { it.isLetterOrDigit() }) open.remove(key) else open[key] = id
            return true
        }
        fun isOpen(key: K?): Boolean = key != null && open.containsKey(key)
        /** True when Back should go to the page instead of the browser; the mark is cleared so a page that never answers cannot trap Back. */
        fun consume(key: K?): Boolean = key != null && open.remove(key) != null
        fun forget(key: K) { open.remove(key) }
    }

    /** `{mode: light|dark|system, accent: "#rrggbb"|null, palette: id}` from the Classic page's `newtab` state. */
    fun theme(newtab: JSONObject): JSONObject {
        val pal = newtab.optJSONObject("palette")
        val id = pal?.optString("id")
        // a named palette that keeps the browser's own accent in this mode still gets that accent (its swatch colour), so the page never falls back to Material You blue
        val accent = pal?.optString("accent")?.takeIf { it.startsWith("#") }
            ?: id?.takeIf { it.isNotEmpty() && it != "default" }?.let { want ->
                val a = newtab.optJSONArray("palettes")
                (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) }.firstOrNull { it.optString("id") == want }?.optString("a")?.takeIf { it.startsWith("#") }
            }
        return JSONObject().put("mode", MaterialYouTheme.mode(newtab.optString("mode", "SYSTEM"), pal?.optBoolean("dark", false) == true))
            .put("accent", accent ?: JSONObject.NULL).put("palette", pal?.optString("id") ?: JSONObject.NULL)
    }

    /**
     * The Classic Customize settings the Material You sidebar mirrors, read from the same `newtab` state (so the same stores:
     * theme choice, layout prefs, palette store, New Tab background). The page writes them back through the shared bridge messages.
     */
    fun classic(newtab: JSONObject): JSONObject {
        val pal = newtab.optJSONObject("palette")
        return JSONObject()
            .put("mode", newtab.optString("mode", "SYSTEM")).put("style", newtab.optString("style", "AUTO"))
            .put("bar", newtab.optString("bar", "ALWAYS")).put("abar", newtab.optString("abar", "SPLIT"))
            .put("touch", newtab.optBoolean("touch", false)).put("my", newtab.optBoolean("my", true))
            .put("paletteId", pal?.optString("id") ?: JSONObject.NULL)
            .put("palettes", newtab.optJSONArray("palettes") ?: JSONArray())
            .put("bgKind", newtab.optJSONObject("bg")?.optString("kind", "CLEAN") ?: "CLEAN")
    }
}
