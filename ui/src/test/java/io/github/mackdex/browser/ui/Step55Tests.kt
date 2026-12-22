package io.github.mackdex.browser.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class WebIdentityParserTest {
    @Test fun googleHeaderLabel() {
        val id = WebIdentityParser.parse(WebProvider.GOOGLE, """{"label":"Google Account: Jane Doe  \n(jane.doe@example.com)","avatar":"https://lh3.googleusercontent.com/a/abc=s64-c"}""")!!
        assertEquals("Jane Doe", id.name); assertEquals("jane.doe@example.com", id.email); assertEquals("https://lh3.googleusercontent.com/a/abc=s64-c", id.avatarUrl)
    }
    @Test fun microsoftHeaderFields() {
        val id = WebIdentityParser.parse(WebProvider.MICROSOFT, """{"name":" Sam Lee ","email":"sam@outlook.com"}""")!!
        assertEquals("Sam Lee", id.name); assertEquals("sam@outlook.com", id.email); assertNull(id.avatarUrl)
    }
    @Test fun emailOnlyUsesTheLocalPartAsName() = assertEquals("pat", WebIdentityParser.parse(WebProvider.APPLE, """{"email":"pat@icloud.com"}""")!!.name)
    @Test fun nothingUsableIsNull() { assertNull(WebIdentityParser.parse(WebProvider.GOOGLE, "{}")); assertNull(WebIdentityParser.parse(WebProvider.GOOGLE, null)) }
    @Test fun insecureAvatarIsIgnored() = assertNull(WebIdentityParser.parse(WebProvider.GOOGLE, """{"email":"a@b.co","avatar":"http://x/y.png"}""")!!.avatarUrl)
    @Test fun accountPagesMapToTheirProvider() {
        assertEquals(WebProvider.GOOGLE, WebIdentityParser.providerFor("https://myaccount.google.com/"))
        assertEquals(WebProvider.MICROSOFT, WebIdentityParser.providerFor("https://account.microsoft.com/?lang=en"))
        assertEquals(WebProvider.APPLE, WebIdentityParser.providerFor("https://appleid.apple.com/account/manage"))
        assertNull(WebIdentityParser.providerFor("https://example.com/")); assertNull(WebIdentityParser.providerFor("http://myaccount.google.com/"))
    }
}

/** The start page's background is its own layer: switching it must never touch the page content. */
class StartPageBackgroundTest {
    private val html = File("src/main/res/raw/home.html").readText()
    @Test fun backgroundIsASeparateLayer() {
        assertTrue(html.contains("id=\"bgl\""))
        assertFalse("body classes must not be reset", html.contains("body.className"))
        assertFalse("background must not live on body", Regex("body\\.(g\\d|img)").containsMatchIn(html))
    }
    @Test fun contentStaysReadableOverAPicture() {
        assertTrue(html.contains(":root.ov"))
        assertTrue(html.contains("#bgl{position:fixed;inset:0;z-index:-1"))
    }
    @Test fun everyMeetingTileCarriesAnIconPlaceholder() = assertEquals(7, Regex("\\{\\{mark:[a-z]+\\}\\}").findAll(html).count())
    @Test fun addShortcutClosesTheDrawerFirst() = assertTrue(html.contains("function(){drawer(false);openDlg(-1)}"))
}

class ScrapePolicyTest {
    @Test fun googleIsNeverProbedWhenTheAccountSheetIsConfigured() {
        assertTrue(ScrapePolicy.skip(WebProvider.GOOGLE, googleNative = true))
        assertFalse(ScrapePolicy.skip(WebProvider.GOOGLE, googleNative = false))
        assertFalse(ScrapePolicy.skip(WebProvider.MICROSOFT, googleNative = true))
    }
    @Test fun delayedReadAbortsWhenProfileGuestOrPageChanged() {
        assertTrue(ScrapePolicy.stillValid("p1", "p1", false, WebProvider.MICROSOFT, WebProvider.MICROSOFT))
        assertFalse(ScrapePolicy.stillValid("p1", "p2", false, WebProvider.MICROSOFT, WebProvider.MICROSOFT))   // switched profile
        assertFalse(ScrapePolicy.stillValid("p1", "p1", true, WebProvider.MICROSOFT, WebProvider.MICROSOFT))    // entered guest
        assertFalse(ScrapePolicy.stillValid("p1", "p1", false, null, WebProvider.MICROSOFT))                     // tab navigated away or closed
        assertFalse(ScrapePolicy.stillValid("p1", "p1", false, WebProvider.APPLE, WebProvider.MICROSOFT))
    }
}
