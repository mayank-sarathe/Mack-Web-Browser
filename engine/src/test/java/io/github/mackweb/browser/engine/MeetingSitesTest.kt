package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeetingSitesTest {
    @Test fun meetAndTeamsNeedTheDesktopSite() {
        listOf("https://meet.google.com/abc-defg-hij?hs=1", "https://TEAMS.microsoft.com/l/meetup-join/19%3a", "https://teams.live.com/meet/1", "https://zoom.us/j/1", "https://us05web.zoom.us/wc/join/1", "https://acme.webex.com/meet/x", "https://web.whatsapp.com/", "https://discord.com/app")
            .forEach { assertTrue(it, MeetingSites.needsDesktop(it)) }
    }

    @Test fun otherSitesAreLeftAlone() {
        listOf("https://zoom.us.example.org/j/1", "https://notwebex.com/", "https://www.whatsapp.com/", "https://meet.google.com.example.org/", "https://example.org/?u=https://meet.google.com", "mack://history", "not a url")
            .forEach { assertFalse(it, MeetingSites.needsDesktop(it)) }
    }

    @Test fun theMeetAppHopIsUnwrapped() {
        assertEquals("https://meet.google.com/abc-defg-hij?hs=186",
            MeetingSites.unwrap("https://meet.app.goo.gl/?link=https://meet.google.com/abc-defg-hij?hs%3D186&apn=x&ibi=y"))
    }

    @Test fun theHopNeverLeadsAnywhereElse() {
        listOf("https://meet.app.goo.gl/?link=https://evil.example/", "https://meet.app.goo.gl/?link=javascript:alert(1)", "https://meet.app.goo.gl/")
            .forEach { assertEquals(it, MeetingSites.unwrap(it)) }
    }
}
