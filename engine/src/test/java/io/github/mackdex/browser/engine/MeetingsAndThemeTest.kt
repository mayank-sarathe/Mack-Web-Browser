package io.github.mackdex.browser.engine

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class MeetingsAndThemeTest {
    private fun ok(s: String) = (MeetingServices.parseJoinLink(s) as? JoinLink.Valid)?.url
    private fun bad(s: String) = MeetingServices.parseJoinLink(s) is JoinLink.Invalid

    @Test fun catalogHasTheSevenOfficialServicesInOrder() {
        assertEquals(listOf("Google Meet", "Teams", "Zoom", "Discord", "Zoho Meeting", "Webex", "Jitsi Meet"), MeetingServices.ALL.map { it.name })
        assertEquals(7, MeetingServices.ALL.map { it.id }.toSet().size)
        MeetingServices.ALL.forEach { assertTrue(it.url.startsWith("https://")) }
    }

    @Test fun catalogMatchesTheClassicStartPageTiles() {
        val home = File("../ui/src/main/res/raw/home.html").readText()
        MeetingServices.ALL.forEach { assertTrue("${it.name} ${it.url}", home.contains("href=\"${it.url}\"") && home.contains("{{mark:${it.id}}}")) }
    }

    @Test fun httpsAndHttpLinksAreAccepted() {
        assertEquals("https://meet.google.com/abc-defg-hij", ok("https://meet.google.com/abc-defg-hij"))
        assertEquals("https://us02web.zoom.us/j/123?pwd=a", ok("  https://us02web.zoom.us/j/123?pwd=a  "))
    }

    @Test fun bareAddressesGetHttps() {
        assertEquals("https://meet.jit.si/Room", ok("meet.jit.si/Room"))
        assertEquals("https://zoom.us/j/123", ok("zoom.us/j/123"))
        assertEquals("https://meet.example.com:8443/r", ok("meet.example.com:8443/r"))
    }

    @Test fun everythingElseIsRejectedWithAHint() {
        listOf("", "   ", "hello world", "abc", "javascript:alert(1)", "file:///etc/passwd", "ftp://x.com/a", "mailto:a@b.com", "intent://x#Intent;end", "https://", "https:// meet.com", "https://nodot")
            .forEach { assertTrue("'$it'", bad(it)) }
        assertEquals("Paste a meeting link first", (MeetingServices.parseJoinLink("") as JoinLink.Invalid).hint)
        assertEquals("A link has no spaces", (MeetingServices.parseJoinLink("a b") as JoinLink.Invalid).hint)
    }

    @Test fun pageValidatorMirrorsTheAppRules() {
        val js = File("../ui/src/main/assets/material-you/scripts/my-mackdex.js").readText()
        listOf("Paste a meeting link first", "A link has no spaces", "Paste an https:// meeting link").forEach { assertTrue(it, js.contains(it)) }
    }

    @Test fun themeModeMapsBothWays() {
        assertEquals("light", MaterialYouTheme.mode("LIGHT")); assertEquals("dark", MaterialYouTheme.mode("DARK"))
        assertEquals("light", MaterialYouTheme.mode("SYSTEM", false)); assertEquals("dark", MaterialYouTheme.mode("SYSTEM", true))   // follows what the browser shows
        assertEquals("light", MaterialYouTheme.mode("LIGHT", true)); assertEquals("dark", MaterialYouTheme.mode("DARK", false))
        assertEquals("LIGHT", MaterialYouTheme.choice("light")); assertEquals("DARK", MaterialYouTheme.choice("Dark")); assertEquals("SYSTEM", MaterialYouTheme.choice("system"))
    }

    @Test fun accentIsHexOrNullForTheDefaultPalette() {
        assertNull(MaterialYouTheme.accentHex(0))
        assertEquals("#ff5722", MaterialYouTheme.accentHex(0xFFFF5722.toInt()))
        assertEquals("#000001", MaterialYouTheme.accentHex(0x01))
    }
}
