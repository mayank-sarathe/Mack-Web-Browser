package io.github.mackdex.browser.engine

/**
 * Hosts where Shields never run scriptlets or cosmetic hiding, whatever the mode: sign-in providers, payment / UPI / net-banking
 * pages and meeting products. A page-altering script breaking an OTP or checkout page costs far more than an ad it would hide, so
 * these are left alone (network rules for them are handled by the sign-in / payment protection in [io.github.mackdex.browser.shields.SsoAllowlist]).
 */
object SafeHosts {
    private val SIGN_IN = listOf(
        "accounts.google.com", "accounts.youtube.com", "login.microsoftonline.com", "login.live.com", "login.microsoft.com", "account.live.com",
        "appleid.apple.com", "idmsa.apple.com", "auth0.com", "okta.com", "oktapreview.com",
    )
    private val PAYMENTS = listOf(
        "razorpay.com", "paytm.com", "paytm.in", "phonepe.com", "npci.org.in", "bhimupi.org.in", "payu.in", "payu.com", "cashfree.com", "juspay.in",
        "billdesk.com", "ccavenue.com", "instamojo.com", "pay.google.com", "pay.amazon.in", "stripe.com", "paypal.com", "checkout.com", "adyen.com",
        "hdfcbank.com", "onlinesbi.sbi", "onlinesbi.com", "icicibank.com", "axisbank.com", "kotak.com", "yesbank.in", "pnbindia.in", "bankofbaroda.in",
        "canarabank.in", "unionbankofindia.co.in", "idfcfirstbank.com", "indusind.com", "sbi.co.in",
    )
    private val MEETINGS = listOf("meet.google.com", "teams.microsoft.com", "teams.live.com", "zoom.us", "webex.com", "meet.jit.si", "whereby.com")

    private fun on(host: String, list: List<String>) = list.any { host == it || host.endsWith(".$it") }

    fun isSignIn(host: String) = on(host.lowercase(), SIGN_IN)
    fun isPayment(host: String) = on(host.lowercase(), PAYMENTS)

    /** True when scriptlets and cosmetic filtering must stay off for [host]. */
    fun noPageEdits(host: String): Boolean { val h = host.lowercase(); return on(h, SIGN_IN) || on(h, PAYMENTS) || on(h, MEETINGS) }
}
