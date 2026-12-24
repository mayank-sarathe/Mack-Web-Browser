package io.github.mackdex.browser.engine

/** Decides when the location pin belongs on the toolbar: only for map services, or when the address itself carries coordinates. */
object MapPages {
    private val URL_PARTS = Regex("^https?://([^/?#:@]+)(?::\\d+)?([^?#]*)", RegexOption.IGNORE_CASE)
    private val GOOGLE = Regex("^(?:www\\.|maps\\.)?google\\.[a-z]{2,3}(?:\\.[a-z]{2})?$")
    private val YANDEX = Regex("^(?:www\\.|maps\\.)?yandex\\.[a-z]{2,3}(?:\\.[a-z]{2})?$")

    /** True for the map and location services the pin supports. */
    fun isMapUrl(url: String?): Boolean {
        val m = url?.let { URL_PARTS.find(it.trim()) } ?: return false
        val host = m.groupValues[1].lowercase().trimEnd('.')
        val path = m.groupValues[2].lowercase()
        val maps = path == "/maps" || path.startsWith("/maps/")
        return when {
            host == "maps.app.goo.gl" -> true
            host == "goo.gl" || host == "g.co" -> path.startsWith("/maps")
            GOOGLE.matches(host) -> host.startsWith("maps.") || maps
            YANDEX.matches(host) -> host.startsWith("maps.") || maps
            host == "openstreetmap.org" || host.endsWith(".openstreetmap.org") -> true
            host == "bing.com" || host == "www.bing.com" -> maps
            host == "maps.apple.com" -> true
            host == "waze.com" || host == "www.waze.com" -> true
            host == "here.com" || host.endsWith(".here.com") -> host.startsWith("wego.") || maps || path.startsWith("/directions")
            else -> false
        }
    }

    /** True for pages that belong to the browser itself and never show the pin. */
    fun isInternal(url: String?): Boolean = url.isNullOrBlank() || url == UrlPolicy.BLANK || InternalPage.hasInternalScheme(url) || url.startsWith("about:")

    /** The pin shows on a map service, or when the web address carries a coordinate pair. Never on Home or `mack://` pages. */
    fun showsPin(url: String?): Boolean = !isInternal(url) && (isMapUrl(url) || MapCoords.parse(url) != null)

    /** Google's own map, where the page shows the exact pin coordinates in its menus and place card. */
    fun isGoogleMaps(url: String?): Boolean {
        val m = url?.let { URL_PARTS.find(it.trim()) } ?: return false
        val host = m.groupValues[1].lowercase()
        return GOOGLE.matches(host) && (host.startsWith("maps.") || m.groupValues[2].lowercase().startsWith("/maps")) || host == "maps.app.goo.gl"
    }
}
