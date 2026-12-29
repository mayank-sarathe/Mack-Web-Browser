package io.github.mackweb.browser.engine

/**
 * Sound made with the Web Audio API, which no media element shows. [TRACKER] is a JavaScript expression that must run before the
 * page's own scripts. It notes every `AudioContext` the page makes, listens beside whatever the page connects to the speaker
 * (an analyser the page never sees and that changes nothing it hears), and gives back an object:
 * `n()` the contexts heard just now, `live()` those running with something connected, `mute(on)`, `pause()`, `play()`, and `cb`,
 * called when a context starts, stops or is first connected.
 *
 * It must not break pages: the page's own call always runs first and its result or error is handed back unchanged, the replaced
 * functions are proxies (they still read as native code), and everything added is inside a try. Mack resumes only what it suspended
 * itself: a context the page suspends is the page's from then on. What [pause] suspended also starts again when the user next
 * touches the page, since a page is never told why its sound stopped and a stopped notification has no Play.
 * Limits: an `OfflineAudioContext` makes no sound and is left alone; a context taken from a frame the script did not run in is not seen.
 */
object WebAudioScript {
    /** Samples looked at per check: about a third of a second, so sound with short gaps is still heard. */
    const val WINDOW = 16384
    /** A context counts as heard this long after its last loud sample. */
    const val HOLD_MS = 3_000
    /** How often one context that the page starts again while muted is suspended again: a page that insists is not fought for ever. */
    const val MAX_RESUSPENDS = 3

    const val TRACKER = "(function(){var W={n:function(){return 0},live:function(){return 0},mute:function(){},pause:function(){},play:function(){},cb:null};try{" +
        "var AC=window.AudioContext||window.webkitAudioContext;if(typeof AC!=='function'||typeof Proxy!=='function'||typeof WeakMap!=='function')return W;" +
        "var AP=AC.prototype,NP=AudioNode.prototype,DN=AudioDestinationNode,susp=AP.suspend,resm=AP.resume,mkA=AP.createAnalyser,conn=NP.connect,disc=NP.disconnect," +
        "read=AnalyserNode.prototype.getFloatTimeDomainData,on=EventTarget.prototype.addEventListener,off=EventTarget.prototype.removeEventListener," +
        "R=new WeakMap(),L=[],M=false,G=0,K=['pointerdown','keydown'];" +
        "function tell(){try{W.cb&&W.cb()}catch(e){}}" +
        "function hush(c){try{var p=susp.call(c);p&&p.catch&&p.catch(function(){})}catch(e){}}" +
        "function wake(c){try{var p=resm.call(c);p&&p.catch&&p.catch(function(){})}catch(e){}}" +
        // m: suspended by mute, p: by pause, k: times suspended again while muted, h: last heard, t: the analyser, b: its samples.
        "function rec(c){var r=R.get(c);if(r)return r;r={m:0,p:0,k:0,h:0,t:null,b:null};R.set(c,r);" +
        "L.push(typeof WeakRef==='function'?new WeakRef(c):{deref:function(){return c}});" +
        "on.call(c,'statechange',function(){if(c.state==='running'&&M&&r.k<$MAX_RESUSPENDS){r.k++;r.m=1;hush(c)}tell()});return r}" +
        "function each(f){for(var i=L.length-1;i>=0;i--){var c=L[i].deref();if(!c||c.state==='closed')L.splice(i,1);else f(c,R.get(c))}}" +
        "function wrap(o,k,h){try{var d=Object.getOwnPropertyDescriptor(o,k);if(!d||typeof d.value!=='function')return;d.value=new Proxy(d.value,h);Object.defineProperty(o,k,d)}catch(e){}}" +
        "var H={construct:function(t,a,n){var c=Reflect.construct(t,a,n);try{rec(c);tell()}catch(e){}return c}},PX=new Proxy(AC,H);" +
        "['AudioContext','webkitAudioContext'].forEach(function(k){try{var d=Object.getOwnPropertyDescriptor(window,k);if(!d||typeof d.value!=='function')return;" +
        "d.value=d.value===AC?PX:new Proxy(d.value,H);Object.defineProperty(window,k,d)}catch(e){}});" +
        "try{var cd=Object.getOwnPropertyDescriptor(AP,'constructor');if(cd&&cd.value===AC){cd.value=PX;Object.defineProperty(AP,'constructor',cd)}}catch(e){}" +
        // Whatever goes to the speaker also goes to the analyser, from the same output.
        "wrap(NP,'connect',{apply:function(t,th,a){var o=Reflect.apply(t,th,a);try{var d=a[0];if(d instanceof DN){var c=d.context;if(c instanceof AC){var r=rec(c);" +
        "if(!r.t){r.t=mkA.call(c);r.t.fftSize=$WINDOW;r.b=new Float32Array($WINDOW);tell()}conn.call(th,r.t,a[1]|0)}}}catch(e){}return o}});" +
        "wrap(NP,'disconnect',{apply:function(t,th,a){var o=Reflect.apply(t,th,a);try{var d=a[0];if(d instanceof DN){var r=R.get(d.context);if(r&&r.t)disc.call(th,r.t)}}catch(e){}return o}});" +
        // The page's own suspend makes the context the page's again; its own resume ends a pause (while muted it is suspended again).
        "wrap(AP,'suspend',{apply:function(t,th,a){try{var r=R.get(th);if(r){r.m=0;r.p=0}}catch(e){}return Reflect.apply(t,th,a)}});" +
        "wrap(AP,'resume',{apply:function(t,th,a){try{var r=R.get(th);if(r)r.p=0}catch(e){}return Reflect.apply(t,th,a)}});" +
        "function back(ev){if(ev&&ev.isTrusted===false)return;G=0;K.forEach(function(e){try{off.call(window,e,back,true)}catch(x){}});W.play()}" +
        "W.live=function(){var k=0;each(function(c,r){if(c.state==='running'&&r.t)k++});return k};" +
        "W.n=function(){var k=0,now=Date.now();each(function(c,r){if(c.state!=='running'||!r.t)return;try{read.call(r.t,r.b);" +
        "for(var i=0;i<r.b.length;i++){var v=r.b[i];if(v>1e-4||v<-1e-4){r.h=now;break}}}catch(e){}if(now-r.h<$HOLD_MS)k++});return k};" +
        "W.mute=function(v){v=!!v;if(v&&!M)each(function(c,r){r.k=0});M=v;each(function(c,r){if(v){if(c.state==='running'){r.m=1;hush(c)}}" +
        "else if(r.m){r.m=0;if(!r.p&&c.state==='suspended')wake(c)}})};" +
        "W.pause=function(){var s=0;each(function(c,r){if(c.state==='running'||r.m){r.p=1;s=1;hush(c)}});" +
        "if(s&&!G){G=1;K.forEach(function(e){try{on.call(window,e,back,true)}catch(x){}})}};" +
        "W.play=function(){each(function(c,r){if(r.p){r.p=0;if(!r.m&&c.state==='suspended')wake(c)}})};" +
        "}catch(e){}return W})()"
}
