package io.github.mackdex.browser.engine

/**
 * Opening a connection early, and ONLY because the user just did something that makes the visit likely:
 * - focusing the address bar: the user's own default search engine origin (never a typed host, never another engine),
 * - pressing down on a Start Page shortcut or a bookmark: that tile's own origin.
 * There is no idle, startup or timer path in this class or in its callers, so a browser left alone makes no preconnect.
 */
object Preconnect {
    enum class Trigger { OMNIBOX_FOCUS, TILE_DOWN }

    /** The origin to warm up for [trigger], or null. [url] is the tile's address for TILE_DOWN; [searchTemplate] the default engine's query URL. */
    fun target(trigger: Trigger, url: String?, searchTemplate: String?): String? = when (trigger) {
        Trigger.OMNIBOX_FOCUS -> originOf(searchTemplate)
        Trigger.TILE_DOWN -> originOf(url)
    }

    /** `scheme://host[:port]` for an http(s) URL without credentials, otherwise null. */
    fun originOf(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val m = Regex("^(https?)://([^/?#@\\s]+)(?:[/?#].*)?$", RegexOption.IGNORE_CASE).find(url.trim()) ?: return null
        val host = m.groupValues[2]
        if (host.contains('%') || host.startsWith(".") || host.isEmpty()) return null
        return m.groupValues[1].lowercase() + "://" + host.lowercase()
    }

    /** Remembers what was warmed so a flurry of focus/touch events cannot repeat it. */
    class Gate(private val windowMs: Long = 30_000L, private val max: Int = 16) {
        private val last = LinkedHashMap<String, Long>()
        fun allow(origin: String, nowMs: Long): Boolean {
            last[origin]?.let { if (nowMs - it < windowMs) return false }
            last[origin] = nowMs
            while (last.size > max) last.remove(last.keys.first())
            return true
        }
    }

    /** JS that adds `<link rel=preconnect>` and `dns-prefetch` for [origin] to the page it runs in. [origin] must come from [originOf]. */
    fun script(origin: String): String {
        val o = origin.replace("\\", "").replace("'", "").replace("<", "").replace(">", "")
        return "(function(){try{var h='$o';var e=document.head||document.documentElement;if(!e||document.querySelector('link[data-mdx-pre=\"'+h+'\"]'))return;" +
            "['preconnect','dns-prefetch'].forEach(function(r){var l=document.createElement('link');l.rel=r;l.href=h;l.setAttribute('data-mdx-pre',h);e.appendChild(l)})}catch(x){}})()"
    }

    /** Page script for the bundled Start Pages: report a press on a link to another site so the app can warm its origin. */
    const val HOME_TILE_SCRIPT = "try{addEventListener('pointerdown',function(e){try{var a=e.target&&e.target.closest&&e.target.closest('a[href]');" +
        "if(a&&/^https?:/i.test(a.href)&&a.origin!==location.origin&&window.mackdexHome)window.mackdexHome.postMessage('pre:'+a.href)}catch(x){}},{capture:true,passive:true})}catch(e){}"
}
