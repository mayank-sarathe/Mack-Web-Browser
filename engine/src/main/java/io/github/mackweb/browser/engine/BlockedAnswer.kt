package io.github.mackweb.browser.engine

/**
 * The headers of the reply a blocked request gets. Nothing leaves the device either way, but a WebView judges the reply as if a server
 * had sent it: a cross-origin fetch without these headers fails as a network error. Sites that report to their own collector that way
 * (Dailymotion's player posts to dm-event.net) then stop building the page. With them the call succeeds with an empty reply. Pure.
 */
object BlockedAnswer {
    fun headers(method: String?, request: Map<String, String>?): Map<String, String> {
        fun asked(name: String) = request?.entries?.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
            ?.takeIf { v -> v.isNotBlank() && v.none { it == '\r' || it == '\n' } }
        val out = linkedMapOf("Cache-Control" to "no-store")
        val origin = asked("Origin")
        if (origin == null) { out["Access-Control-Allow-Origin"] = "*"; return out }
        // A request that sends cookies is only accepted when the reply names its origin: "*" is not enough.
        out["Access-Control-Allow-Origin"] = origin
        out["Access-Control-Allow-Credentials"] = "true"
        out["Vary"] = "Origin"
        if (method.equals("OPTIONS", ignoreCase = true)) {
            out["Access-Control-Allow-Methods"] = "GET, HEAD, POST, PUT, PATCH, DELETE, OPTIONS"
            asked("Access-Control-Request-Headers")?.let { out["Access-Control-Allow-Headers"] = it }
        }
        return out
    }
}
