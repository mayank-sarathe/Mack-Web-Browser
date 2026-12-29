package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The text of the tracker. That it does in a page what it says is checked in a browser, not here. */
class WebAudioScriptTest {
    private val js = WebAudioScript.TRACKER

    @Test fun itIsOneExpressionThatAlwaysGivesTheObjectBack() {
        assertTrue(js.startsWith("(function(){var W={n:function(){return 0},live:function(){return 0},mute:function(){},pause:function(){},play:function(){},cb:null};try{"))
        assertTrue(js.endsWith("}catch(e){}return W})()"))
        assertEquals(js.count { it == '{' }, js.count { it == '}' })
        assertEquals(js.count { it == '(' }, js.count { it == ')' })
        assertEquals(js.count { it == '[' }, js.count { it == ']' })
        assertFalse("no Kotlin template left unfilled", js.contains('$'))
    }

    @Test fun aPageWithoutWebAudioIsLeftAlone() {
        val guard = js.indexOf("if(typeof AC!=='function'||typeof Proxy!=='function'||typeof WeakMap!=='function')return W;")
        assertTrue(guard > 0)
        assertTrue("nothing of the page is replaced before the check", js.indexOf("new Proxy(") > guard && js.indexOf("defineProperty") > guard)
    }

    @Test fun thePagesOwnCallRunsFirstAndItsResultComesBackUnchanged() {
        assertTrue(js.contains("construct:function(t,a,n){var c=Reflect.construct(t,a,n);try{rec(c);tell()}catch(e){}return c}"))
        for (name in listOf("connect", "disconnect")) assertTrue(name, js.contains("wrap(NP,'$name',{apply:function(t,th,a){var o=Reflect.apply(t,th,a);try{"))
        assertTrue(js.contains("wrap(AP,'suspend',{apply:function(t,th,a){try{var r=R.get(th);if(r){r.m=0;r.p=0}}catch(e){}return Reflect.apply(t,th,a)}});"))
        assertTrue(js.contains("wrap(AP,'resume',{apply:function(t,th,a){try{var r=R.get(th);if(r)r.p=0}catch(e){}return Reflect.apply(t,th,a)}});"))
        // Replaced by proxies, which still read as native code, and with the property's own flags kept.
        assertTrue(js.contains("d.value=new Proxy(d.value,h);Object.defineProperty(o,k,d)"))
        assertFalse("no plain function put in a native one's place", Regex("prototype\\.\\w+=function").containsMatchIn(js))
    }

    @Test fun bothNamesOfTheConstructorAreCoveredAndOfflineContextsAreNot() {
        assertTrue(js.contains("['AudioContext','webkitAudioContext'].forEach("))
        assertTrue(js.contains("if(cd&&cd.value===AC){cd.value=PX;"))
        assertFalse(js.contains("OfflineAudioContext"))
        assertTrue("a destination of another kind of context is not listened to", js.contains("if(d instanceof DN){var c=d.context;if(c instanceof AC){"))
    }

    @Test fun itListensBesideTheSpeakerAndCountsOnlyWhatIsLoudAndRunning() {
        assertTrue(js.contains("r.t=mkA.call(c);r.t.fftSize=${WebAudioScript.WINDOW};r.b=new Float32Array(${WebAudioScript.WINDOW});"))
        assertTrue(js.contains("conn.call(th,r.t,a[1]|0)"))
        assertTrue("and stops listening to what the page takes off the speaker", js.contains("if(r&&r.t)disc.call(th,r.t)"))
        assertTrue(js.contains("if(c.state!=='running'||!r.t)return;"))
        assertTrue(js.contains("if(now-r.h<${WebAudioScript.HOLD_MS})k++"))
        assertEquals("a power of two the analyser takes", 0, WebAudioScript.WINDOW and (WebAudioScript.WINDOW - 1))
        assertTrue(WebAudioScript.WINDOW in 32..32768)
    }

    @Test fun onlyWhatMackSuspendedIsResumed() {
        // Resumed on unmute only if mute suspended it and pause does not still hold it, and the other way round.
        assertTrue(js.contains("else if(r.m){r.m=0;if(!r.p&&c.state==='suspended')wake(c)}"))
        assertTrue(js.contains("W.play=function(){each(function(c,r){if(r.p){r.p=0;if(!r.m&&c.state==='suspended')wake(c)}})};"))
        // The page's own suspend takes the context back; its own resume ends a pause.
        assertTrue(js.contains("if(r){r.m=0;r.p=0}"))
        assertTrue(js.contains("if(r)r.p=0"))
        // Mack's own calls go to the functions as they were, not through the proxies.
        assertTrue(js.contains("var p=susp.call(c)") && js.contains("var p=resm.call(c)"))
    }

    @Test fun aPageThatKeepsResumingWhileMutedIsNotFoughtForEver() {
        assertTrue(js.contains("if(c.state==='running'&&M&&r.k<${WebAudioScript.MAX_RESUSPENDS}){r.k++;r.m=1;hush(c)}"))
        assertTrue(js.contains("if(v&&!M)each(function(c,r){r.k=0});"))
        assertTrue(WebAudioScript.MAX_RESUSPENDS in 1..10)
    }

    @Test fun aPauseEndsWhenTheUserTouchesThePage() {
        assertTrue(js.contains("K=['pointerdown','keydown']"))
        assertTrue("only a real touch or key", js.contains("function back(ev){if(ev&&ev.isTrusted===false)return;G=0;"))
        assertTrue(js.contains("if(s&&!G){G=1;K.forEach(function(e){try{on.call(window,e,back,true)}catch(x){}})}"))
    }

    @Test fun aClosedOrForgottenContextIsDropped() {
        assertTrue(js.contains("if(!c||c.state==='closed')L.splice(i,1)"))
        assertTrue(js.contains("typeof WeakRef==='function'?new WeakRef(c)"))
    }
}
