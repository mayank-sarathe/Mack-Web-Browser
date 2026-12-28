package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameAudioTest {
    private val beats = FrameBeats<String>()

    @Test fun heardUntilItGoesQuietOrStopsSayingSo() {
        assertFalse(beats.audible(1_000))
        beats.message("a", FrameAudio.HEARD, 1_000)
        assertTrue(beats.audible(1_000 + FrameAudio.HOLD_MS - 1))
        assertFalse(beats.audible(1_000 + FrameAudio.HOLD_MS))
        beats.message("a", FrameAudio.HEARD, 10_000)
        beats.message("b", FrameAudio.HEARD, 10_000)
        beats.message("a", FrameAudio.QUIET, 10_100)
        assertTrue(beats.audible(10_200))
        beats.message("b", FrameAudio.QUIET, 10_300)
        assertFalse(beats.audible(10_400))
    }

    @Test fun otherWordsDoNothing() {
        beats.message("a", "https://anything.example/", 1_000)
        assertTrue(beats.frames().isEmpty())
    }

    @Test fun aPausedFrameIsStillReachableForPlay() {
        beats.message("a", FrameAudio.HEARD, 1_000)
        beats.silence()
        assertFalse(beats.audible(1_001))
        assertEquals(listOf("a"), beats.frames())
        beats.clear()
        assertTrue(beats.frames().isEmpty())
    }

    @Test fun aPageFullOfFramesStaysBounded() {
        repeat(100) { beats.message("f$it", FrameAudio.HEARD, 1_000L + it) }
        assertEquals(FrameAudio.MAX_FRAMES, beats.frames().size)
        assertTrue("f99" in beats.frames())
    }

    @Test fun theScriptStaysOutOfTheTopPageAndUsesNoTimer() {
        val js = FrameAudio.script("__port")
        assertTrue(js.contains("window['__port'];if(!p||window.top===window)return;"))
        assertFalse(js.contains("setInterval"))
        assertFalse(js.contains("setTimeout"))
        assertEquals(js.count { it == '{' }, js.count { it == '}' })
        assertEquals(js.count { it == '(' }, js.count { it == ')' })
    }

    @Test fun theNameASiteCanSeeIsTheSameForEveryTab() {
        val js = FrameAudio.script()
        assertEquals(js, FrameAudio.script())
        assertTrue(js.contains("window['${FrameAudio.PORT}']"))
        assertFalse("nothing made up per tab or install", Regex("[0-9a-f]{16,}").containsMatchIn(js + FrameAudio.PORT + PageScripts.BRIDGE))
    }
}
