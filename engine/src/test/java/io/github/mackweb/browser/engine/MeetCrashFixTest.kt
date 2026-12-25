package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeetCrashFixTest {
    @Test fun theShimIsRegisteredForTheMeetOriginOnly() {
        assertEquals(setOf("https://meet.google.com"), MeetSpeechShim.ORIGIN_RULES)
        assertFalse("*" in MeetSpeechShim.ORIGIN_RULES)
    }

    @Test fun theShimAppliesToMeetPagesAndNothingElse() {
        for (u in listOf("https://meet.google.com/new", "https://meet.google.com/abc-defg-hij", "https://meet.google.com/home", "https://meet.google.com", "https://MEET.google.com/x?authuser=0", "https://meet.google.com:443/new"))
            assertTrue(u, MeetSpeechShim.appliesTo(u))
        for (u in listOf("https://zoom.us/join", "https://teams.microsoft.com/", "https://meet.jit.si/", "https://www.webex.com/", "https://discord.com/channels/@me", "https://meeting.zoho.com/",
            "https://www.google.com/search?q=meet.google.com", "https://example.com/", "https://notmeet.google.com/", "https://meet.google.com.evil.example/", "https://evil.example/meet.google.com",
            "http://meet.google.com/new", "https://meet.google.com:8443/new", "https://accounts.google.com/", "mack://about", "", "not a url"))
            assertFalse(u, MeetSpeechShim.appliesTo(u))
        assertFalse(MeetSpeechShim.appliesTo(null))
    }

    @Test fun theShimRemovesBothSpeechConstructorsAndOnlyThose() {
        val js = MeetSpeechShim.JS
        assertTrue(js.contains("'SpeechRecognition'") && js.contains("'webkitSpeechRecognition'"))
        assertTrue("delete first", js.indexOf("delete window[k]") in 0 until js.indexOf("defineProperty"))
        assertTrue("fallback only when still present", js.contains("if(k in window)"))
        assertTrue("never throws into the page", js.split("try{").size - 1 == 2 && js.split("catch(_)").size - 1 == 2)
        assertFalse(js.contains("SpeechSynthesis") || js.contains("mediaDevices") || js.contains("getUserMedia"))
    }

    @Test fun aCrashedMeetTabStaysIdentifiableWithReloadAndAnExternalOpen() {
        val url = "https://meet.google.com/new"
        val h = CrashRecovery.html(url)
        assertTrue(h.contains("This page stopped unexpectedly"))
        assertTrue(h.contains("""href="https://meet.google.com/new">Reload</a>"""))
        assertTrue(h.contains("""href="mdxext:https%3A%2F%2Fmeet.google.com%2Fnew">Open in another app</a>"""))
        assertTrue(h.contains("https://meet.google.com/new</p>"))
        assertTrue(CrashRecovery.offersExternal(url))
        assertFalse("it never reloads by itself", h.contains("<script") || h.contains("http-equiv") || h.contains("location.reload") || h.contains("location.href"))
    }

    @Test fun otherSitesGetReloadButNoExternalButton() {
        val h = CrashRecovery.html("https://zoom.us/join")
        assertTrue(h.contains(">Reload</a>"))
        assertFalse(h.contains("Open in another app") || h.contains("mdxext:"))
        assertFalse(CrashRecovery.offersExternal("https://zoom.us/join"))
        assertFalse(CrashRecovery.offersExternal("https://meet.jit.si/"))
        assertFalse(CrashRecovery.offersExternal(null))
        assertFalse(CrashRecovery.offersExternal("javascript:alert(1)"))
    }

    @Test fun theCrashPageEscapesTheUrlAndRefusesOddOnes() {
        val h = CrashRecovery.html("https://meet.google.com/new?a=\"><script>alert(1)</script>")
        assertFalse(h.contains("<script>alert"))
        assertTrue(h.contains("&quot;&gt;&lt;script&gt;"))
        for (u in listOf(null, "", "javascript:alert(1)", "file:///etc/passwd", UrlPolicy.BLANK)) {
            val p = CrashRecovery.html(u)
            assertTrue(p.contains("This page stopped unexpectedly"))
            assertFalse(u.toString(), p.contains(">Reload</a>"))
            assertFalse(p.contains("mdxext:"))
        }
    }
}
