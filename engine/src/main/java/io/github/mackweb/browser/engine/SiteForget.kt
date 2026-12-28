package io.github.mackweb.browser.engine

/**
 * "Forget this site": which hosts make up a site, and what the question says. Android's WebView deletes by whole site (the
 * registrable domain), so forgetting `mail.example.com` also clears `example.com`, and the question names that domain.
 * No public-suffix list is shipped: the common shared domains are listed here, and the history, permissions and tabs that are
 * removed follow the domain WebView reports back. Pure.
 */
object SiteForget {
    /** Domains under which each name belongs to someone else. */
    private val SHARED = setOf(
        "github.io", "gitlab.io", "pages.dev", "workers.dev", "web.app", "firebaseapp.com", "vercel.app", "netlify.app",
        "herokuapp.com", "appspot.com", "blogspot.com", "cloudfront.net", "azurewebsites.net", "onrender.com", "fly.dev", "glitch.me",
    )
    /** Second labels that, under a two-letter country code, are not anyone's own name (`example.co.uk`). */
    private val COUNTRY_SECOND = setOf("co", "com", "net", "org", "ac", "gov", "edu")

    internal val shared: Set<String> get() = SHARED
    internal val countrySecond: Set<String> get() = COUNTRY_SECOND

    private fun isAddress(host: String) = host.startsWith("[") || ':' in host || host.all { it.isDigit() || it == '.' }

    /** The site [host] belongs to. An IP address or a single name (`localhost`) is its own site. */
    fun siteOf(host: String): String {
        val h = host.lowercase().trimEnd('.')
        if (isAddress(h)) return h
        val p = h.split('.')
        if (p.size <= 2) return h
        val last = p.takeLast(2)
        val shared = last.joinToString(".") in SHARED || (last[1].length == 2 && last[0] in COUNTRY_SECOND)
        return p.takeLast(if (shared) 3 else 2).joinToString(".")
    }

    /** True when [host] is [site] or one of its subdomains. */
    fun covers(site: String, host: String): Boolean {
        val s = site.lowercase().trimEnd('.'); val h = host.lowercase().trimEnd('.')
        if (s.isEmpty() || h.isEmpty()) return false
        return h == s || (!isAddress(s) && h.endsWith(".$s"))
    }

    /** True when the web address [url] is on [site]. The browser's own pages and local files never are. */
    fun coversUrl(site: String, url: String): Boolean =
        (url.startsWith("http://", true) || url.startsWith("https://", true)) && covers(site, UrlPolicy.hostOf(url))

    const val ACTION = "Forget this site"
    const val CONFIRM = "Forget"
    const val UNSUPPORTED = "Update Android System WebView to forget a single site."
    const val FAILED = "This site could not be forgotten. Use Clear browsing data."
    fun title(site: String) = "Forget $site?"
    fun message(site: String) = "Cookies, site data and cache for $site and all its subdomains are deleted in this profile, with its " +
        "history, saved site choices and open tabs. You will be signed out there, except that a name and password typed into its sign-in " +
        "box may be remembered until Mack closes. Bookmarks and downloads stay. This cannot be undone."
    fun done(site: String) = "Forgot $site"
}
