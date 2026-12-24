package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test

class AuthCookiePolicyTest {
    @Test fun standardAllowsThirdPartyEverywhere() = assertTrue(AuthCookiePolicy.allowThirdParty("example.com", strict = false, ssoCookies = true))
    @Test fun strictBlocksTrackersHosts() {
        assertFalse(AuthCookiePolicy.allowThirdParty("example.com", true, true))
        assertFalse(AuthCookiePolicy.allowThirdParty("news.example.org", true, true))
    }
    @Test fun strictAllowsSsoAndMeetingOriginsWhenToggleOn() {
        for (h in listOf("accounts.google.com", "meet.google.com", "login.microsoftonline.com", "login.live.com", "teams.microsoft.com", "appleid.apple.com"))
            assertTrue(h, AuthCookiePolicy.allowThirdParty(h, true, true))
        assertTrue(AuthCookiePolicy.allowThirdParty("tenant.login.microsoftonline.com", true, true))
    }
    @Test fun toggleOffMeansStrictBlocksSsoToo() = assertFalse(AuthCookiePolicy.allowThirdParty("accounts.google.com", true, false))
    @Test fun lookalikeHostsAreNotTrusted() {
        assertFalse(AuthCookiePolicy.isSsoHost("accounts.google.com.evil.example"))
        assertFalse(AuthCookiePolicy.isSsoHost("evilaccounts.google.com.example"))
        assertFalse(AuthCookiePolicy.isSsoHost(null))
    }
    @Test fun authHostsTriggerFlush() { assertTrue(AuthCookiePolicy.isAuthHost("github.com")); assertFalse(AuthCookiePolicy.isAuthHost("example.com")) }
    @Test fun eachTabUsesItsOwnJar() { assertEquals("p_work", AuthCookiePolicy.jarFor("p_work")); assertEquals(Profiles.DEFAULT, AuthCookiePolicy.jarFor("")) }
}
