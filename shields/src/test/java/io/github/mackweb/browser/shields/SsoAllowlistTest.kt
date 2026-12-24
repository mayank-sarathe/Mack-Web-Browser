package io.github.mackweb.browser.shields

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SsoAllowlistTest {
    /** The real Strict list shipped in assets, loaded the way the host-list engine reads it. */
    private fun lines(name: String) = File("src/main/assets/filters/$name").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("!") }
    private val strict = HostListEngine(lines("standard.txt"), lines("strict.txt"))

    private fun hostOf(u: String) = ShieldsRequestFilter.hostOf(u)!!
    /** What the filter decides when [ssoProtection] is on or off: the same order as ShieldsRequestFilter.shouldBlock. */
    private fun blocked(url: String, page: String, strictMode: Boolean, ssoProtection: Boolean): Boolean {
        if (ssoProtection && SsoAllowlist.covers(url, page)) return false
        return strict.matches(url, hostOf(url), hostOf(page), true, strictMode)
    }

    @Test fun strictListDoesBlockTheGoogleSignInScriptsOnItsOwn() {
        assertTrue(blocked("https://accounts.google.com/gsi/client", "https://example.com/", true, false))
        assertTrue(blocked("https://apis.google.com/js/platform.js", "https://example.com/", true, false))
    }

    @Test fun signInScriptsWorkInStrictAndStandardWithProtectionOn() {
        for (strictMode in listOf(true, false)) {
            assertFalse(blocked("https://accounts.google.com/gsi/client", "https://example.com/", strictMode, true))
            assertFalse(blocked("https://apis.google.com/js/platform.js", "https://example.com/", strictMode, true))
            assertFalse(blocked("https://login.microsoftonline.com/common/oauth2/v2.0/authorize", "https://app.example.com/", strictMode, true))
            assertFalse(blocked("https://appleid.cdn-apple.com/appleauth/static/jsapi/appleid/1/en_US/appleid.auth.js", "https://example.com/", strictMode, true))
        }
    }

    @Test fun trackersStayBlockedOnOrdinaryPages() {
        assertTrue(blocked("https://www.googletagmanager.com/gtm.js", "https://example.com/", true, true))
        assertTrue(blocked("https://www.googletagservices.com/tag/js/gpt.js", "https://example.com/", true, true))
        assertFalse(SsoAllowlist.covers("https://www.googletagmanager.com/gtm.js", "https://example.com/"))
        assertFalse(SsoAllowlist.covers("https://apis.google.com/_/jserror", "https://example.com/"))
    }

    @Test fun assetHostsAreOnlyAllowedFromProviderPages() {
        assertTrue(SsoAllowlist.covers("https://ssl.gstatic.com/accounts/ui/x.js", "https://accounts.google.com/signin"))
        assertFalse(SsoAllowlist.covers("https://ssl.gstatic.com/accounts/ui/x.js", "https://news.example.com/"))
        assertTrue(SsoAllowlist.covers("https://aadcdn.msauth.net/shared/1.0/content/js/x.js", "https://login.microsoftonline.com/"))
    }

    @Test fun lookalikesAreNotAllowed() {
        assertFalse(SsoAllowlist.covers("https://accounts.google.com.evil.example/x.js", "https://example.com/"))
        assertFalse(SsoAllowlist.covers("https://evilaccounts.google.com/x.js", "https://example.com/"))
    }

    @Test fun turningProtectionOffRestoresTheListDecision() = assertTrue(blocked("https://accounts.google.com/gsi/client", "https://example.com/", true, false))
}
