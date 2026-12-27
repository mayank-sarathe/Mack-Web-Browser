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

    private fun on(host: String, list: List<String>) = list.any { host == it || host.endsWith(".$it") }

    /** Google's sign-in passes through its country sites (accounts.google.co.in/accounts/SetSID): those steps are sign-in too. */
    private val GOOGLE_ACCOUNTS = Regex("^accounts\\.google\\.(com?\\.)?[a-z]{2,3}$")
    private fun googleAccounts(host: String) = GOOGLE_ACCOUNTS.matches(host)

    fun isSignIn(host: String) = on(host.lowercase(), SIGN_IN)
    fun isPayment(host: String) = on(host.lowercase(), PAYMENTS)

    /** True when scriptlets and cosmetic filtering must stay off for [host]. */
    /**
     * True for a sign-in or payment page: the browser adds nothing to it. No script of ours runs there and no browser object is
     * exposed, because a page that asks for a password or a card must be the page its site sent, and sign-in providers refuse
     * a browser whose pages have been altered.
     */
    fun untouched(host: String): Boolean { val h = host.lowercase(); return on(h, SIGN_IN) || on(h, PAYMENTS) || googleAccounts(h) }

    private val UNTOUCHED_RE = (SIGN_IN + PAYMENTS).joinToString("|") { it.replace(".", "\\.") } + "|accounts\\.google\\.(?:com?\\.)?[a-z]{2,3}"

    /**
     * [js] wrapped so that it does nothing in a frame of an [untouched] host. Document-start scripts take origin rules that
     * cannot say "everywhere but", so the scripts refuse by themselves. A frame without a host (about:blank) goes by its parent.
     */
    fun guarded(js: String): String =
        "if(!/(^|\\.)($UNTOUCHED_RE)$/i.test((function(){var h=location.hostname;try{if(!h&&parent!==window)h=parent.location.hostname}catch(e){}return h||''})())){\n$js\n}"

    private val DEVICE_IDENTITY = listOf("accounts.google.com", "accounts.youtube.com")

    /**
     * Google's sign-in is asked for as the device it really is, never as a desktop computer: "desktop site" on an Android
     * tablet says X11 Linux while the rest of the device says Android, and Google refuses the sign-in ("This browser or app may
     * not be secure"). Seen on a Redmi Pad Pro: refused in the landscape (desktop) layout, accepted in portrait.
     */
    fun needsDeviceIdentity(host: String): Boolean { val h = host.lowercase(); return on(h, DEVICE_IDENTITY) || googleAccounts(h) }

    fun noPageEdits(host: String): Boolean { val h = host.lowercase(); return on(h, SIGN_IN) || on(h, PAYMENTS) || on(h, MEETINGS) }
}
