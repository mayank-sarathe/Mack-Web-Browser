package io.github.mackweb.browser.engine

/**
 * Which third-party cookies stay allowed, and when a profile's cookies must be written to disk now. They are blocked by default,
 * in normal and private tabs, except on the sign-in and meeting origins that break without them and on sites the user allows.
 */
object AuthCookiePolicy {
    /** Origins whose sign-in or session flow needs third-party cookies (cross-site frames between Google, YouTube, Meet, Microsoft, Teams, Apple). */
    val SSO_HOSTS = listOf(
        "accounts.google.com", "meet.google.com", "accounts.youtube.com",
        "login.microsoftonline.com", "login.live.com", "login.microsoft.com", "teams.microsoft.com", "teams.live.com", "teams.cloud.microsoft",
        "appleid.apple.com", "idmsa.apple.com",
    )

    /** Hosts after which a navigation means a sign-in may just have finished; cookies are flushed then. */
    private val AUTH_HOSTS = SSO_HOSTS + listOf("github.com", "login.github.com", "oauth2.googleapis.com", "myaccount.google.com", "mail.google.com", "docs.google.com", "drive.google.com", "outlook.live.com", "outlook.office.com", "www.office.com")

    private fun matches(host: String, list: List<String>) = list.any { host == it || host.endsWith(".$it") }

    fun isSsoHost(host: String?): Boolean = host != null && matches(host.lowercase(), SSO_HOSTS)
    fun isAuthHost(host: String?): Boolean = host != null && matches(host.lowercase(), AUTH_HOSTS)

    /**
     * Whether a page on [pageHost] may receive third-party cookies. [block] is "Block third-party cookies" (on by default); [strict]
     * Shields block them whatever it says, and Shields off for the site ([shieldsOff]) allows them. [ssoCookies] is "Allow sign-in &
     * SSO cookies", and [siteAllowed] the user's own "Allow third-party cookies" for this site.
     */
    fun allowThirdParty(pageHost: String?, strict: Boolean, ssoCookies: Boolean, block: Boolean, shieldsOff: Boolean = false, siteAllowed: Boolean = false): Boolean =
        siteAllowed || (ssoCookies && isSsoHost(pageHost)) || (!strict && (!block || shieldsOff))

    /** The engine profile whose cookie jar belongs to a tab: always the tab's own, never the process-wide default one. */
    fun jarFor(tabProfile: String): String = tabProfile.ifBlank { Profiles.DEFAULT }
}
