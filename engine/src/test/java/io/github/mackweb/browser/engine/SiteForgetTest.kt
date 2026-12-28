package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteForgetTest {
    @Test fun aSiteIsItsRegistrableDomain() {
        assertEquals("example.com", SiteForget.siteOf("mail.example.com"))
        assertEquals("example.com", SiteForget.siteOf("A.B.Example.COM."))
        assertEquals("example.com", SiteForget.siteOf("example.com"))
        assertEquals("example.co.uk", SiteForget.siteOf("www.example.co.uk"))
        assertEquals("sbi.co.in", SiteForget.siteOf("retail.sbi.co.in"))
    }

    @Test fun sharedDomainsDoNotJoinStrangers() {
        assertEquals("alice.github.io", SiteForget.siteOf("alice.github.io"))
        assertEquals("app.web.app", SiteForget.siteOf("app.web.app"))
        assertFalse(SiteForget.covers(SiteForget.siteOf("alice.github.io"), "bob.github.io"))
    }

    @Test fun addressesAndSingleNamesStandAlone() {
        assertEquals("192.168.1.1", SiteForget.siteOf("192.168.1.1"))
        assertEquals("[::1]", SiteForget.siteOf("[::1]"))
        assertEquals("localhost", SiteForget.siteOf("localhost"))
        assertFalse(SiteForget.covers("168.1.1", "192.168.1.1"))
    }

    @Test fun coversTheSiteAndItsSubdomainsOnly() {
        assertTrue(SiteForget.covers("example.com", "example.com"))
        assertTrue(SiteForget.covers("example.com", "mail.example.com"))
        assertFalse(SiteForget.covers("example.com", "notexample.com"))
        assertFalse(SiteForget.covers("example.com", "example.com.evil.net"))
        assertFalse(SiteForget.covers("", "example.com"))
    }

    @Test fun onlyWebAddressesAreOnASite() {
        assertTrue(SiteForget.coversUrl("example.com", "https://user@www.example.com:8443/x?y=1"))
        assertFalse(SiteForget.coversUrl("example.com", "https://other.org/?u=https://example.com/"))
        assertFalse(SiteForget.coversUrl("settings", "mack://settings"))
    }

    @Test fun theQuestionNamesTheDomain() {
        assertEquals("Forget example.com?", SiteForget.title(SiteForget.siteOf("mail.example.com")))
        assertTrue(SiteForget.message("example.com").contains("all its subdomains"))
        // WebView has no way to clear a remembered HTTP sign-in for one site, so the question must not say it is gone.
        assertTrue(SiteForget.message("example.com").contains("may be remembered until Mack closes"))
    }
}
