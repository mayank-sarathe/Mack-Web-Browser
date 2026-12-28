package io.github.mackweb.browser.engine

/** Which Shields level pulls a list in. Each level includes the one before it. */
enum class ListTier { CORE, ENHANCED, MAXIMUM }

/**
 * One upstream filter list. [bundled] names a copy shipped in `assets/filters/` that is used until (and whenever) no downloaded copy
 * exists. [refreshMs] is the polite minimum gap between conditional GETs; [maxBytes] caps what a response may be.
 */
data class FilterList(
    val id: String, val title: String, val url: String, val license: String, val tier: ListTier,
    val refreshMs: Long, val maxBytes: Long, val bundled: String? = null, val note: String = "",
) {
    init { require(url.startsWith("https://")) { "filter list URLs must be https: $url" } }
}

object FilterLists {
    private const val H = 3_600_000L
    private const val D = 24 * H
    private const val MB = 1024L * 1024L

    /** uAssets quick-fixes: the fast-moving patch list (YouTube and others), the only one polled more than daily. */
    const val QUICK_FIXES = "ua-quick-fixes"

    val ALL: List<FilterList> = listOf(
        FilterList("easylist", "EasyList", "https://easylist.to/easylist/easylist.txt", "GPL-3.0+ or CC BY-SA 3.0", ListTier.CORE, 4 * D, 8 * MB, "easylist.lst"),
        FilterList("easyprivacy", "EasyPrivacy", "https://easylist.to/easylist/easyprivacy.txt", "GPL-3.0+ or CC BY-SA 3.0", ListTier.CORE, 4 * D, 8 * MB, "easyprivacy.lst"),
        FilterList("ua-filters", "uBlock filters (uAssets)", "https://ublockorigin.github.io/uAssets/filters/filters.txt", "GPL-3.0", ListTier.CORE, 4 * D, 4 * MB, "ua-filters.lst"),
        FilterList("ua-unbreak", "uBlock filters, unbreak (uAssets)", "https://ublockorigin.github.io/uAssets/filters/unbreak.txt", "GPL-3.0", ListTier.CORE, 4 * D, 4 * MB, "ua-unbreak.lst"),
        FilterList(QUICK_FIXES, "uBlock quick fixes (uAssets)", "https://ublockorigin.github.io/uAssets/filters/quick-fixes.txt", "GPL-3.0", ListTier.CORE, 10 * H, 2 * MB, "ua-quick-fixes.lst"),
        FilterList("adg-mobile", "AdGuard Mobile Ads", "https://filters.adtidy.org/extension/ublock/filters/11.txt", "GPL-3.0", ListTier.ENHANCED, 4 * D, 4 * MB, note = "mobile banners and in-app style ads"),
        FilterList("hagezi-pro", "HaGeZi Multi PRO", "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/pro.txt", "GPL-3.0", ListTier.MAXIMUM, 4 * D, 12 * MB, note = "aggressive: telemetry, malware and tracker hosts; can break rare trackers and link shorteners"),
    )

    /**
     * The cookie-banner lists. Kept out of [ALL]: they are compiled into an engine of their own and fetched only while cookie-banner
     * hiding is wanted (see [CookieBanners]). Download-only.
     */
    val COOKIES: List<FilterList> = listOf(
        FilterList("easylist-cookie", "EasyList Cookie List", "https://ublockorigin.github.io/uAssets/thirdparties/easylist-cookies.txt", "GPL-3.0+ or CC BY-SA 3.0", ListTier.ENHANCED, 4 * D, 6 * MB, note = "cookie banners"),
        FilterList("ua-cookies", "uBlock filters, cookie notices (uAssets)", "https://ublockorigin.github.io/uAssets/filters/annoyances-cookies.txt", "GPL-3.0", ListTier.ENHANCED, 4 * D, 3 * MB, note = "cookie banners"),
    )

    fun byId(id: String) = (ALL + COOKIES).firstOrNull { it.id == id }

    /** Lists a mode needs, cumulative. */
    fun forTier(t: ListTier) = ALL.filter { it.tier.ordinal <= t.ordinal }
}
