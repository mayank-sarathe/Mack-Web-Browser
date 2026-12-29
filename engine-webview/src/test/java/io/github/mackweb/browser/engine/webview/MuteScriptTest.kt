package io.github.mackweb.browser.engine.webview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The text of the scripts. What they do in a page is checked in a browser, not here. */
class MuteScriptTest {
    private val on = MuteScript.js(true, "_n", webAudio = true)
    private val all = listOf(on, MuteScript.js(false, "_n", webAudio = false), MuteScript.count("_n"), MuteScript.pause("_n"), MuteScript.resume("_n"))

    @Test fun everyScriptIsWholeAndUsesOnlyTheNameItWasGiven() {
        for (js in all) {
            assertEquals(js, js.count { it == '{' }, js.count { it == '}' })
            assertEquals(js, js.count { it == '(' }, js.count { it == ')' })
            assertTrue(js, js.startsWith("(function(){") && js.endsWith("})()"))
            assertTrue(js, js.contains("'_n'"))
            for (fixed in listOf("__mdx", "mack", "Mack")) assertFalse(fixed, js.contains(fixed))
        }
    }

    @Test fun theSwitchesArePassedOn() {
        assertTrue(on.startsWith("(function(){var M=true,S=true,N='_n',A=window[N];"))
        assertTrue(MuteScript.js(false, "_n", webAudio = false).startsWith("(function(){var M=false,S=false,N='_n',A=window[N];"))
        assertTrue(on.endsWith("A.set(M,S)})()"))
        assertTrue("Web Audio is suspended only when asked to", on.contains("A.wa&&A.wa.mute(v&&s)"))
    }

    @Test fun itBuildsOnWhatTheDocumentStartScriptLeftAndIsDoneOnce() {
        assertTrue(on.contains("if(!A||!A.set){if(!A){A={};"))
        assertTrue("the object is not listed among the page's globals", on.contains("Object.defineProperty(window,N,{value:A,writable:true,configurable:true})"))
        assertFalse(on.contains("enumerable:true"))
    }

    @Test fun anElementsOwnMuteIsKeptAsideAndNotWrittenOnTheElement() {
        assertTrue(on.contains("function hush(m){if(A.muted&&!A.own.has(m)){A.own.set(m,m.muted);m.muted=true}}"))
        assertTrue(on.contains("else if(A.own.has(m)){m.muted=A.own.get(m);A.own.delete(m)}"))
        assertTrue(on.contains("A.own=new WeakMap()"))
        assertFalse(Regex("m\\.__").containsMatchIn(on))
    }

    @Test fun theCountAddsWebAudioAndAnswersBeforeTheMuteScriptHasRun() {
        assertTrue(on.contains("try{if(A.wa)c+=A.wa.n()}catch(e){}return c};"))
        assertEquals("(function(){try{var A=window['_n'];return A?(A.n?A.n():A.wa?A.wa.n():0)|0:0}catch(e){return 0}})()", MuteScript.count("_n"))
    }

    @Test fun pauseKeepsWhatItStoppedForPlayAndBothReachWebAudio() {
        assertTrue(on.contains("if(on.length)A.held=on;on.forEach(function(m){m.pause()});try{A.wa&&A.wa.pause()}catch(e){}};"))
        assertTrue(on.contains("A.held=[];try{A.wa&&A.wa.play()}catch(e){}};"))
        assertEquals("(function(){try{var A=window['_n'];if(!A)return;if(A.pause)A.pause();else if(A.wa)A.wa.pause()}catch(e){}})()", MuteScript.pause("_n"))
        assertEquals("(function(){try{var A=window['_n'];if(!A)return;if(A.play)A.play();else if(A.wa)A.wa.play()}catch(e){}})()", MuteScript.resume("_n"))
    }
}
