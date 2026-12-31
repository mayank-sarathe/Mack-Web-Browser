package io.github.mackweb.browser.engine

/**
 * Shops whose own app a link may open. Meeting and video sites are not here on purpose: Mack shows those itself.
 */
object ShoppingSites {
    private val AMAZON = Regex("(www\\.|m\\.)?amazon\\.(in|com|co\\.uk|de|fr|it|es|ca|co\\.jp|com\\.au|ae|sa|sg|com\\.br|com\\.mx|nl)")
    private val SHORT = mapOf("amzn.to" to "amazon", "amzn.in" to "amazon", "amzn.eu" to "amazon", "fkrt.it" to "flipkart")
    private val SHOPS = listOf("flipkart.com", "myntra.com", "meesho.com", "ajio.com", "snapdeal.com", "nykaa.com", "tatacliq.com",
        "jiomart.com", "croma.com", "ebay.com", "ebay.co.uk", "ebay.de", "aliexpress.com", "walmart.com")

    /** The shop [url] belongs to, or null. Amazon's sign-in and permission pages are not the shop: they stay on the page that asked. */
    fun shopOf(url: String): String? {
        val host = UrlPolicy.webHostOf(url)?.lowercase() ?: return null
        SHORT[host]?.let { return it }
        if (AMAZON.matches(host)) return "amazon".takeUnless { url.substringAfter(host).startsWith("/ap/") }
        return SHOPS.firstOrNull { host == it || host.endsWith(".$it") }?.substringBefore('.')
    }

    /** Whether going from [from] to [to] enters a shop: moving about inside one already open in Mack stays in Mack. */
    fun enters(from: String?, to: String): Boolean = shopOf(to).let { it != null && it != from?.let(::shopOf) }
}
