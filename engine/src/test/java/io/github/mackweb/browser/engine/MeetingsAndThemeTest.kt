package io.github.mackweb.browser.engine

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
        // the paste-a-link bar is gone: the page keeps no join validator, the search box classifies the input instead
        listOf("Paste a meeting link first", "A link has no spaces", "Paste an https:// meeting link").forEach { assertFalse(it, js.contains(it)) }
        assertTrue(js.contains("function linkKind") && js.contains("\"Join\""))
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

/** The one search box handles meeting links: recognised on all seven services, with or without https, and everything else keeps its old route. */
class MeetingLinkSearchTest {
    private val samples = mapOf(
        "Meet" to "meet.google.com/abc-defg-hij",
        "Teams" to "teams.microsoft.com/l/meetup-join/19%3ameeting_x",
        "Zoom" to "zoom.us/j/123456789?pwd=abc",
        "Discord invite" to "discord.gg/mackdex",
        "Discord channel" to "discord.com/channels/1/2",
        "Zoho" to "meeting.zoho.in/join?key=1",
        "Webex" to "mackdex.webex.com/meet/room",
        "Jitsi" to "meet.jit.si/mack-ui-check",
    )
    @Test fun allSevenServicesAreMeetingsWithAndWithoutScheme() {
        samples.forEach { (name, bare) ->
            assertEquals("$name bare", InputKind.MEETING, MeetingServices.classify(bare))
            assertEquals("$name https", InputKind.MEETING, MeetingServices.classify("https://$bare"))
            assertEquals("$name HTTP upper", InputKind.MEETING, MeetingServices.classify("HTTP://${bare.uppercase()}"))
        }
        assertEquals(InputKind.MEETING, MeetingServices.classify("  https://us02web.zoom.us/j/1  "))
    }
    @Test fun meetingLinksOpenDirectlyAndNeverGoToASearchEngine() {
        samples.values.forEach { bare ->
            assertEquals("https://$bare", UrlPolicy.resolveInput(bare))
            assertEquals("https://$bare", UrlPolicy.resolveInput("https://$bare"))
            assertFalse(UrlPolicy.resolveInput(bare).contains("duckduckgo") || UrlPolicy.resolveInput(bare).contains("search"))
        }
    }
    @Test fun otherAddressesAreLinksAndQueriesStaySearches() {
        assertEquals(InputKind.LINK, MeetingServices.classify("example.com/page")); assertEquals(InputKind.LINK, MeetingServices.classify("https://github.com/x/y"))
        assertEquals(InputKind.LINK, MeetingServices.classify("localhost:8080"))
        assertEquals(InputKind.LINK, MeetingServices.classify("notzoom.us.example.com")); assertEquals(InputKind.LINK, MeetingServices.classify("fakezoom.us"))
        listOf("", "   ", "weather today", "zoom meeting", "how to join meet.google.com", "javascript:alert(1)", "mailto:a@b.co", "kotlin", "3.14").forEach {
            assertEquals("'$it'", InputKind.SEARCH, MeetingServices.classify(it))
        }
        assertEquals(InputKind.MEETING, MeetingServices.classify("https://user@meet.jit.si:8443/room"))
    }
    @Test fun classifyAgreesWithTheAddressBarsOwnRouting() {
        (samples.values + listOf("example.com", "github.com/x", "localhost:3000", "weather today", "javascript:alert(1)", "kotlin")).forEach {
            val isUrl = UrlPolicy.resolveInput(it).startsWith("http")  && !UrlPolicy.resolveInput(it).contains("q=") 
            assertEquals(it, isUrl, MeetingServices.classify(it) != InputKind.SEARCH)
        }
    }
}
