package io.github.mackweb.browser.engine

/**
 * Hosts where Shields never run scriptlets or cosmetic hiding, whatever the mode: sign-in providers, payment / UPI / net-banking
 * pages and meeting products. A page-altering script breaking an OTP or checkout page costs far more than an ad it would hide, so
 * these are left alone (network rules for them are handled by the sign-in / payment protection in [io.github.mackweb.browser.shields.SsoAllowlist]).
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

    /** The listed hosts of [noPageEdits], for code that has to carry them into a page ([Fingerprint]). */
    internal val pageEditExempt: List<String> get() = SIGN_IN + PAYMENTS + MEETINGS

    private fun on(host: String, list: List<String>) = list.any { host == it || host.endsWith(".$it") }

    /** Google's sign-in, its YouTube step, and the steps on Google's country sites (accounts.google.co.in/accounts/SetSID). */
    private val GOOGLE_ACCOUNTS = Regex("^accounts\\.(google\\.(com?\\.)?[a-z]{2,3}|youtube\\.com)$")

    /**
     * Google's sign-in is asked for as the device it really is, never as a desktop computer. "Desktop site" on an Android
     * tablet says X11 Linux while the device says Android, and Google refuses the sign-in ("This browser or app may not be
     * secure"). Measured on a Redmi Pad Pro: refused in the landscape (desktop) layout, accepted in portrait, same build.
     */
    fun needsDeviceIdentity(host: String) = GOOGLE_ACCOUNTS.matches(host.lowercase())

    fun isSignIn(host: String) = on(host.lowercase(), SIGN_IN)
    fun isPayment(host: String) = on(host.lowercase(), PAYMENTS)

    /** True when scriptlets and cosmetic filtering must stay off for [host]. */
    fun noPageEdits(host: String): Boolean { val h = host.lowercase(); return on(h, SIGN_IN) || on(h, PAYMENTS) || on(h, MEETINGS) }
}
