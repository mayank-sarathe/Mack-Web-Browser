package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test

class AuthCookiePolicyTest {
    @Test fun blockedByDefaultInStandard() = assertFalse(AuthCookiePolicy.allowThirdParty("example.com", strict = false, ssoCookies = true, block = true))
    @Test fun switchOffAllowsInStandardOnly() {
        assertTrue(AuthCookiePolicy.allowThirdParty("example.com", strict = false, ssoCookies = true, block = false))
        assertFalse(AuthCookiePolicy.allowThirdParty("example.com", strict = true, ssoCookies = true, block = false))
    }
    @Test fun signInSitesKeepWorkingWhileBlocked() {
        assertTrue(AuthCookiePolicy.allowThirdParty("accounts.google.com", strict = false, ssoCookies = true, block = true))
        assertTrue(AuthCookiePolicy.allowThirdParty("teams.cloud.microsoft", strict = false, ssoCookies = true, block = true))
    }
    @Test fun theSiteSwitchAndShieldsOffAllow() {
        assertTrue(AuthCookiePolicy.allowThirdParty("example.com", strict = false, ssoCookies = true, block = true, shieldsOff = true))
        assertTrue(AuthCookiePolicy.allowThirdParty("example.com", strict = false, ssoCookies = true, block = true, siteAllowed = true))
        assertTrue(AuthCookiePolicy.allowThirdParty("example.com", strict = true, ssoCookies = false, block = true, siteAllowed = true))
    }
    @Test fun aNewTabStartsBlocked() = assertTrue(TabRequest().blockThirdPartyCookies)
    @Test fun strictBlocksTrackersHosts() {
        assertFalse(AuthCookiePolicy.allowThirdParty("example.com", true, true, true))
        assertFalse(AuthCookiePolicy.allowThirdParty("news.example.org", true, true, true))
    }
    @Test fun strictAllowsSsoAndMeetingOriginsWhenToggleOn() {
        for (h in listOf("accounts.google.com", "meet.google.com", "login.microsoftonline.com", "login.live.com", "teams.microsoft.com", "appleid.apple.com"))
            assertTrue(h, AuthCookiePolicy.allowThirdParty(h, true, true, true))
        assertTrue(AuthCookiePolicy.allowThirdParty("tenant.login.microsoftonline.com", true, true, true))
    }
    @Test fun toggleOffMeansStrictBlocksSsoToo() = assertFalse(AuthCookiePolicy.allowThirdParty("accounts.google.com", true, false, true))
    @Test fun lookalikeHostsAreNotTrusted() {
        assertFalse(AuthCookiePolicy.isSsoHost("accounts.google.com.evil.example"))
        assertFalse(AuthCookiePolicy.isSsoHost("evilaccounts.google.com.example"))
        assertFalse(AuthCookiePolicy.isSsoHost(null))
    }
    @Test fun authHostsTriggerFlush() { assertTrue(AuthCookiePolicy.isAuthHost("github.com")); assertFalse(AuthCookiePolicy.isAuthHost("example.com")) }
    @Test fun eachTabUsesItsOwnJar() { assertEquals("p_work", AuthCookiePolicy.jarFor("p_work")); assertEquals(Profiles.DEFAULT, AuthCookiePolicy.jarFor("")) }
}
