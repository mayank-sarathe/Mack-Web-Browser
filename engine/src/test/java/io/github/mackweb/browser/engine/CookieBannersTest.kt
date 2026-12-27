package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CookieBannersTest {
    private fun hides(strict: Boolean, global: Boolean? = null, site: Boolean? = null, on: Boolean = true, protectedHost: Boolean = false) =
        CookieBanners.hides(on, strict, global, site, protectedHost)

    @Test fun offInStandardAndOnInStrictUntilASwitchSaysOtherwise() {
        assertFalse(hides(strict = false)); assertTrue(hides(strict = true))
        assertTrue(hides(strict = false, global = true)); assertFalse(hides(strict = true, global = false))
        assertTrue(hides(strict = false, global = false, site = true)); assertFalse(hides(strict = true, global = true, site = false))
    }

    @Test fun neverWithShieldsOffOrOnSignInPaymentAndMeetingPages() {
        assertFalse(hides(strict = true, global = true, site = true, on = false))
        assertFalse(hides(strict = true, global = true, site = true, protectedHost = true))
    }

    @Test fun aSwitchThatAgreesWithWhatAppliesStoresNothing() {
        assertNull(CookieBanners.override(true, true)); assertNull(CookieBanners.override(false, false))
        assertEquals(false, CookieBanners.override(false, true)); assertEquals(true, CookieBanners.override(true, false))
    }

    @Test fun listsAreWantedOnlyWhenSomethingCanTurnHidingOn() {
        assertFalse(CookieBanners.wanted(false, null, emptyList(), false))
        assertTrue(CookieBanners.wanted(true, null, emptyList(), false))
        assertTrue(CookieBanners.wanted(false, null, emptyList(), true))
        assertFalse(CookieBanners.wanted(true, false, listOf(false), true))
        assertTrue(CookieBanners.wanted(false, false, listOf(true), false))
        assertTrue(CookieBanners.wanted(false, true, emptyList(), false))
    }

    @Test fun onlyOverflowAndPositionStylesAreApplied() {
        val ok: (String) -> Boolean = { !it.contains('{') }
        assertEquals("body{overflow: auto !important;position:static}", CookieBanners.styleCss("body\toverflow: auto !important; margin-top: 0 !important; position:static", ok))
        assertEquals("", CookieBanners.styleCss("body\tbackground:url(https://evil.example/x)\nhtml\toverflow:auto}a{color:red\na{}b\toverflow:auto\nno-tab", ok))
        assertEquals("html{overflow-y:scroll !important}", CookieBanners.styleCss("html\toverflow-y:scroll !important", ok))
    }

    @Test fun tokensThatCannotCrossToTheEngineAreLeftOut() {
        assertTrue(CookieBanners.usableToken("cc-window"))
        assertFalse(CookieBanners.usableToken("")); assertFalse(CookieBanners.usableToken("a b")); assertFalse(CookieBanners.usableToken("x\uD83C\uDF6A"))
    }

    @Test fun theListsAreHttpsDownloadOnlyAndApartFromTheAdLists() {
        assertEquals(listOf("easylist-cookie", "ua-cookies"), FilterLists.COOKIES.map { it.id })
        assertTrue(FilterLists.COOKIES.all { it.bundled == null && it.url.startsWith("https://ublockorigin.github.io/") })
        assertTrue(FilterLists.ALL.none { it in FilterLists.COOKIES })
        assertEquals("ua-cookies", FilterLists.byId("ua-cookies")?.id)
    }
}
