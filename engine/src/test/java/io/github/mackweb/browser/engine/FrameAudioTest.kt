package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test fun inTheTopPageTheScriptOnlyLeavesTheWebAudioTrackerUnderItsName() {
        val js = FrameAudio.script("_port", "_name")
        assertTrue(js.contains("var top=window.top===window;if(!p&&!top)return;"))
        assertTrue(js.contains("if(top){try{Object.defineProperty(window,'_name',{value:{wa:W,h:H},writable:true,configurable:true})}catch(e){}return}"))
        assertFalse("not listed among the page's own globals", js.contains("enumerable:true"))
        assertEquals(js.count { it == '{' }, js.count { it == '}' })
        assertEquals(js.count { it == '(' }, js.count { it == ')' })
    }

    @Test fun theOnlyTimerRunsWhileWebAudioIsRunning() {
        val js = FrameAudio.script("_port", "_name").replace(WebAudioScript.TRACKER, "")
        assertEquals(1, Regex("setInterval").findAll(js).count())
        assertTrue(js.contains("W.cb=function(){if(W.live()>0){if(!T)T=setInterval(beat,1000)}else if(T){clearInterval(T);T=0}beat()};"))
        assertFalse(js.contains("setTimeout"))
        assertFalse("the tracker itself has none", WebAudioScript.TRACKER.contains("setInterval") || WebAudioScript.TRACKER.contains("setTimeout"))
    }

    @Test fun webAudioIsHeardPausedAndResumedWithTheMedia() {
        val js = FrameAudio.script("_port", "_name")
        assertTrue(js.contains("if(!a&&W.n()>0)a=true;"))
        assertTrue(js.contains("on.forEach(halt);W.pause()}"))
        assertTrue(js.contains("held=[];W.play()}"))
    }

    @Test fun aPlayersVideoInAFrameIsKnownAndAnswersTheButtons() {
        val beats = FrameBeats<String>()
        beats.message("a", FrameAudio.HEARD, 1_000)
        assertFalse("sound alone has nothing to float", beats.video(1_000))
        beats.message("a", FrameAudio.HEARD_VIDEO, 2_000)
        assertTrue(beats.video(2_000) && beats.audible(2_000))
        beats.message("a", FrameAudio.QUIET, 3_000)
        assertFalse(beats.video(3_000))
        val js = FrameAudio.script("_port", "_name")
        for (word in listOf(FrameAudio.TOGGLE, FrameAudio.SEEK, FrameAudio.NEXT, FrameAudio.PREVIOUS, FrameAudio.FLOAT, FrameAudio.UNFLOAT))
            assertTrue(word, js.contains("'$word'"))
    }

    @Test fun aFramesPictureTellsItsShape() {
        val beats = FrameBeats<String>()
        beats.message("a", FrameAudio.HEARD_VIDEO + ":360x640", 1_000)
        assertEquals(360 to 640, beats.videoSize(1_000))
        beats.message("a", FrameAudio.HEARD_VIDEO + ":junk", 2_000)
        assertNull(beats.videoSize(2_000))
        assertTrue(beats.video(2_000))
    }

    @Test fun noPageCanTellMackByTheNamesOrKnowTheTabAgainByThePort() {
        val names = List(50) { FrameAudio.newName() }
        assertEquals("made up each time", 50, names.toSet().size)
        for (n in names) assertTrue(n, Regex("_[0-9a-f]{32}").matches(n))
        val js = FrameAudio.script("_port", "_name")
        // Taken away before the page's own scripts run: a frame cannot read the port's name and meet the same tab again on another site.
        assertTrue(js.startsWith("(function(){try{var p=window['_port'];try{delete window['_port']}catch(e){}"))
        for (fixed in listOf("__mdx", "mdxfa", "Mack", "mack")) assertFalse(fixed, js.contains(fixed))
    }
}
