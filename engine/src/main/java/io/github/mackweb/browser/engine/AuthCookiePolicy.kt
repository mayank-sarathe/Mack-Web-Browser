package io.github.mackweb.browser.engine

/**
 * Which third-party cookies stay allowed in Strict Shields mode, and when a profile's cookies must be written to disk now.
 * Strict blocks third-party cookies everywhere except on the sign-in and meeting origins that break without them.
 */
object AuthCookiePolicy {
    /** Origins whose sign-in or session flow needs third-party cookies (cross-site frames between Google, YouTube, Meet, Microsoft, Teams, Apple). */
    val SSO_HOSTS = listOf(
        "accounts.google.com", "meet.google.com", "accounts.youtube.com",
        "login.microsoftonline.com", "login.live.com", "login.microsoft.com", "teams.microsoft.com",
        "appleid.apple.com", "idmsa.apple.com",
    )

    /** Hosts after which a navigation means a sign-in may just have finished; cookies are flushed then. */
    private val AUTH_HOSTS = SSO_HOSTS + listOf("github.com", "login.github.com", "oauth2.googleapis.com", "myaccount.google.com", "mail.google.com", "docs.google.com", "drive.google.com", "outlook.live.com", "outlook.office.com", "www.office.com")

    private fun matches(host: String, list: List<String>) = list.any { host == it || host.endsWith(".$it") }

    fun isSsoHost(host: String?): Boolean = host != null && matches(host.lowercase(), SSO_HOSTS)
    fun isAuthHost(host: String?): Boolean = host != null && matches(host.lowercase(), AUTH_HOSTS)

    /**
     * Whether a page on [pageHost] may receive third-party cookies. [strict] is the site's Shields mode; [ssoCookies] is the
     * Settings toggle "Allow sign-in & SSO cookies". Standard mode allows them everywhere, as before.
     */
    fun allowThirdParty(pageHost: String?, strict: Boolean, ssoCookies: Boolean): Boolean =
        !strict || (ssoCookies && isSsoHost(pageHost))

    /** The engine profile whose cookie jar belongs to a tab: always the tab's own, never the process-wide default one. */
    fun jarFor(tabProfile: String): String = tabProfile.ifBlank { Profiles.DEFAULT }
}
