package io.github.mackweb.browser.shields

/**
 * Sign-in protection: requests that "Sign in with Google / Microsoft / Apple", One Tap and OAuth pages need. Filter lists (the Strict
 * list in particular) block some of them as third-party scripts; these are let through so sign-in works in Standard and Strict alike,
 * while ads and trackers stay blocked on every ordinary page. Controlled by [SiteShields.ssoProtection], on by default.
 */
object SsoAllowlist {
    /** Identity-provider hosts: all their requests are sign-in traffic. */
    private val PROVIDERS = listOf(
        "accounts.google.com", "accounts.youtube.com", "oauth2.googleapis.com",
        "login.microsoftonline.com", "login.live.com", "login.microsoft.com", "account.live.com",
        "appleid.apple.com", "idmsa.apple.com", "appleid.cdn-apple.com",
    )

    /** Static asset hosts that sign-in pages load (fonts, scripts, images). Allowed only when the page is itself a provider page. */
    private val ASSETS = listOf("gstatic.com", "aadcdn.msauth.net", "aadcdn.msftauth.net", "logincdn.msauth.net", "msauth.net", "msftauth.net", "appleid.cdn-apple.com")

    /** Payment, UPI and net-banking hosts: requests to them are never blocked while sign-in protection is on (a blocked checkout script is a failed payment). */
    private val PAYMENTS = listOf(
        "razorpay.com", "paytm.com", "paytm.in", "phonepe.com", "npci.org.in", "bhimupi.org.in", "payu.in", "payu.com", "cashfree.com", "juspay.in",
        "billdesk.com", "ccavenue.com", "pay.google.com", "stripe.com", "paypal.com",
    )

    private fun on(host: String, list: List<String>) = list.any { host == it || host.endsWith(".$it") }

    /** True when [host]/[path] requested from a page on [pageHost] belongs to a sign-in flow. */
    fun covers(host: String, path: String, pageHost: String): Boolean {
        val h = host.lowercase(); val p = pageHost.lowercase()
        if (on(h, PROVIDERS) || on(h, PAYMENTS)) return true
        if (on(p, PAYMENTS) && on(h, listOf("gstatic.com", "cloudfront.net", "cloudflare.com", "jsdelivr.net"))) return true
        if (h == "apis.google.com" && path.startsWith("/js/")) return true // Google Identity Services and the legacy platform library
        if (on(p, PROVIDERS) && on(h, ASSETS)) return true
        return false
    }

    fun covers(url: String, pageUrl: String): Boolean {
        val u = try { java.net.URI(url) } catch (_: Exception) { return false }
        val ph = ShieldsRequestFilter.hostOf(pageUrl) ?: return false
        return covers(u.host ?: return false, u.path.orEmpty(), ph)
    }
}
