package io.github.mackweb.browser.engine

/**
 * Partial fingerprinting protection: the pure policy and the document-start script. The script adds small noise to what a page reads
 * back from a canvas or from Web Audio, different for each site and each run of Mack, and rounds down two navigator values. It adds no
 * JavaScript interface. It does not cover fonts, WebGL parameters or readPixels, screen size, workers or the network connection.
 * Off by default; never on sign-in, payment or meeting hosts.
 */
object Fingerprint {
    /** Meeting and call hosts beyond [SafeHosts] and [MeetingServices]. */
    private val MORE_EXEMPT = listOf(
        "meet.googleapis.com", "teams.cloud.microsoft", "web.whatsapp.com", "discord.gg", "zoomgov.com", "wbx2.com", "jitsi.org", "8x8.vc",
        "gotomeeting.com", "bluejeans.com",
    )
    /** The browser's own pages. */
    private val OWN = listOf("appassets.androidplatform.net", "browser.mackdex.invalid")

    /** Every exempt host; each covers its subdomains. Google's country sign-in hosts are matched by [SafeHosts.needsDeviceIdentity]. */
    val EXEMPT: List<String> = (SafeHosts.pageEditExempt + MeetingServices.HOSTS + MORE_EXEMPT + OWN).distinct()

    fun exempt(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        return SafeHosts.needsDeviceIdentity(h) || EXEMPT.any { h == it || h.endsWith(".$it") }
    }

    /** @param shieldsOn Shields are not Off for the site. @param site the site's own switch, null when it follows [global]. */
    fun protects(shieldsOn: Boolean, global: Boolean, site: Boolean?, exempt: Boolean): Boolean = shieldsOn && !exempt && (site ?: global)

    /** What the script needs: whether a site is protected unless listed, and the hosts where it is the other way round. */
    data class Rules(val byDefault: Boolean, val exceptions: List<String>) {
        val protectsNothing get() = !byDefault && exceptions.isEmpty()
    }

    /** @param shieldsModes hosts with their own Shields mode (true: not Off). @param switches hosts with their own switch. */
    fun rules(defaultShieldsOn: Boolean, global: Boolean, shieldsModes: Map<String, Boolean>, switches: Map<String, Boolean>): Rules {
        val byDefault = defaultShieldsOn && global
        val other = (shieldsModes.keys + switches.keys).filter { h ->
            protects(shieldsModes[h] ?: defaultShieldsOn, global, switches[h], exempt = false) != byDefault
        }
        return Rules(byDefault, other.sorted())
    }

    private fun quoted(items: Collection<String>) = items.filter { s -> s.all { it.isLetterOrDigit() || it in ".-_[]:%" } }.joinToString(",", "[", "]") { "\"$it\"" }

    /**
     * The document-start script, or "" when no site is protected (nothing is then added to any page). [key] is the secret of this run:
     * the noise is derived from it and the top page's site, so frames share their page's noise and two sites see different noise.
     */
    fun script(rules: Rules, key: IntArray): String {
        if (rules.protectsNothing) return ""
        return "(function(){" +
            "var DEF=${rules.byDefault},EXC=${quoted(rules.exceptions)},EXEMPT=${quoted(EXEMPT)},KEY=[${key.take(4).joinToString(",")}],TAG=\"_m${key.getOrElse(4) { 0 }}\"," +
            "SHARED=${quoted(SiteForget.shared)},SECOND=${quoted(SiteForget.countrySecond)};" +
            BODY + "})();"
    }

    private val BODY = """
try{
var apply=Reflect.apply,imul=Math.imul,gopd=Object.getOwnPropertyDescriptor,define=Object.defineProperty,P=Proxy;
function norm(h){return String(h||'').toLowerCase().replace(/\.+$/,'')}
var hosts=[norm(location.hostname)],above=location.ancestorOrigins;
if(above&&above.length){for(var i=0;i<above.length;i++){var m=/^https?:\/\/(\[[^\]]*\]|[^\/:]+)/i.exec(above[i]);hosts.push(m?norm(m[1]):'')}}
else if(location.protocol!=='https:'&&location.protocol!=='http:')return;
var top=hosts[hosts.length-1];
function exempt(h){if(/^accounts\.(google\.(com?\.)?[a-z]{2,3}|youtube\.com)$/.test(h))return true;
  return EXEMPT.some(function(e){return h===e||h.slice(-e.length-1)==='.'+e})}
if(hosts.some(exempt))return;
if(DEF===(EXC.indexOf(top)>=0))return;
function siteOf(h){if(h.indexOf(':')>=0||/^[0-9.]*$/.test(h))return h;var p=h.split('.');if(p.length<=2)return h;
  var two=SHARED.indexOf(p.slice(-2).join('.'))>=0||(p[p.length-1].length===2&&SECOND.indexOf(p[p.length-2])>=0);return p.slice(two?-3:-2).join('.')}
function mix(h,v){h=imul(h^v,0x5bd1e995);return (h^(h>>>15))>>>0}
var seed=0x811c9dc5,site=siteOf(top),k;
for(k=0;k<KEY.length;k++)seed=mix(seed,KEY[k]);
for(k=0;k<site.length;k++)seed=mix(seed,site.charCodeAt(k));
for(k=0;k<KEY.length;k++)seed=mix(seed,KEY[k]);

function wrap(obj,name,fn){var d=obj&&gopd(obj,name);if(!d||typeof d.value!=='function')return;var orig=d.value;
  d.value=new P(orig,{apply:function(t,self,args){return fn(orig,self,args)}});define(obj,name,d)}
function hook(obj,name,part,fn){var d=obj&&gopd(obj,name);if(!d||!d[part])return;var orig=d[part];
  d[part]=new P(orig,{apply:function(t,self,args){return fn(orig,self,args)}});define(obj,name,d)}
function method(obj,name){var d=obj&&gopd(obj,name);return d&&d.value}
function getter(obj,name){var d=obj&&gopd(obj,name);return d&&d.get}

// ---- canvas: flips the lowest bit of a few colour values; the same pixel of the same content always comes out the same ----
// The type is asked this way, not with instanceof: the pixels of another frame's canvas are that frame's Uint8ClampedArray.
var kind=getter(Object.getPrototypeOf(Uint8Array.prototype),Symbol.toStringTag);
function noisePixels(d,w,x0,y0){
  if(apply(kind,d,[])!=='Uint8ClampedArray')return;
  var rows=d.length/4/w;
  for(var r=0;r<rows;r++){var y=y0+r;
    for(var c=((mix(seed,y)%17-x0%17)%17+17)%17;c<w;c+=17){var p=(r*w+c)*4;if(!d[p+3])continue;
      var m=mix(mix(mix(seed,x0+c),y),(d[p]<<16)|(d[p+1]<<8)|d[p+2]);if(m&1)d[p+(m>>>1)%3]^=1}}
}
// An export is made from a noisy copy, so the page's own canvas is never changed. Where no copy can be made (a tainted canvas,
// for one) the original call runs and answers as it always would.
function noisyCopy(source,f,size,make,getContext){
  try{var w=apply(size[0],source,[]),h=apply(size[1],source,[]);if(!w||!h||w*h>16777216)return source;
    var copy=make(w,h),ctx=apply(getContext,copy,['2d']);apply(f.draw,ctx,[source,0,0]);
    var img=apply(f.get,ctx,[0,0,w,h]);noisePixels(img.data,w,0,0);apply(f.put,ctx,[img,0,0]);return copy}catch(e){return source}
}
// ---- audio: inaudible changes to a few samples ----
function each(a,from,fn){for(var i=((seed%61-from%61)%61+61)%61;i<a.length;i+=61)fn(a,i,mix(seed,from+i))}
function scale(a,i,m){a[i]=a[i]*(1+(m%2001-1000)*1e-9)}
function shift(a,i,m){a[i]=a[i]+(m%2001-1000)*1e-6}
function flip(a,i,m){if(m&1)a[i]^=1}

// ---- frames: a blank or other made-up frame gets no document-start script of its own, so its page applies it there. TAG is a
// per-run name that is no part of the noise: it marks a frame as done, for this copy of the script and for the frame's own. ----
var Observer=window.MutationObserver,
  listen=window.EventTarget&&EventTarget.prototype.addEventListener,observe=Observer&&Observer.prototype.observe,
  count=getter(window,'length');
function child(win){try{if(!win)return;var p=win.location.protocol;if(p!=='http:'&&p!=='https:')patch(win)}catch(e){}}
function sweep(win){try{var n=count?apply(count,win,[]):win.length;for(var i=0;i<n;i++)child(win[i])}catch(e){}}
function follow(win){
  ['HTMLIFrameElement','HTMLFrameElement','HTMLObjectElement'].forEach(function(c){
    var proto=win[c]&&win[c].prototype;
    hook(proto,'contentWindow','get',function(get,self,args){var v=apply(get,self,args);child(v);return v});
    hook(proto,'contentDocument','get',function(get,self,args){var v=apply(get,self,args);try{if(v)child(v.defaultView)}catch(e){}return v});
  });
  // window[0] reaches a new frame without either getter, so every way of putting one in the page looks again.
  function after(orig,self,args){var out=apply(orig,self,args);sweep(win);return out}
  var node=win.Node&&win.Node.prototype,element=win.Element&&win.Element.prototype,doc=win.Document&&win.Document.prototype,shadow=win.ShadowRoot&&win.ShadowRoot.prototype;
  ['appendChild','insertBefore','replaceChild'].forEach(function(n){wrap(node,n,after)});
  ['append','prepend','before','after','replaceWith','replaceChildren','insertAdjacentElement','insertAdjacentHTML'].forEach(function(n){wrap(element,n,after)});
  ['write','writeln'].forEach(function(n){wrap(doc,n,after)});
  hook(element,'innerHTML','set',after);hook(element,'outerHTML','set',after);hook(shadow,'innerHTML','set',after);
  wrap(win,'open',function(orig,self,args){var v=apply(orig,self,args);child(v);return v});
  // Frames the parser adds, and frames that load again.
  try{apply(observe,new Observer(function(){sweep(win)}),[win.document,{childList:true,subtree:true}])}catch(e){}
  try{apply(listen,win.document,['load',function(){sweep(win)},true])}catch(e){}
  sweep(win);
}

function patch(win){
  var mark=win.HTMLElement&&win.HTMLElement.prototype;if(!mark||gopd(mark,TAG))return;define(mark,TAG,{value:1});
  var reads={};
  [['on',win.CanvasRenderingContext2D],['off',win.OffscreenCanvasRenderingContext2D]].forEach(function(e){
    var proto=e[1]&&e[1].prototype;if(!proto)return;
    reads[e[0]]={get:method(proto,'getImageData'),put:method(proto,'putImageData'),draw:method(proto,'drawImage')};
    wrap(proto,'getImageData',function(orig,self,args){var img=apply(orig,self,args);
      try{var x=Math.trunc(+args[0]),y=Math.trunc(+args[1]),sw=Math.trunc(+args[2]),sh=Math.trunc(+args[3]);
        noisePixels(img.data,img.width,sw<0?x+sw:x,sh<0?y+sh:y)}catch(e){}
      return img});
  });
  var canvas=win.HTMLCanvasElement&&win.HTMLCanvasElement.prototype;
  if(canvas&&reads.on){
    var doc=win.document,create=win.Document.prototype.createElement,context=method(canvas,'getContext');
    var size=[getter(canvas,'width'),getter(canvas,'height')];
    var make=function(w,h){var c=apply(create,doc,['canvas']);c.width=w;c.height=h;return c};
    ['toDataURL','toBlob'].forEach(function(name){wrap(canvas,name,function(orig,self,args){return apply(orig,noisyCopy(self,reads.on,size,make,context),args)})});
  }
  var off=win.OffscreenCanvas,offProto=off&&off.prototype;
  if(offProto&&reads.off){
    var offContext=method(offProto,'getContext'),offSize=[getter(offProto,'width'),getter(offProto,'height')];
    wrap(offProto,'convertToBlob',function(orig,self,args){return apply(orig,noisyCopy(self,reads.off,offSize,function(w,h){return new off(w,h)},offContext),args)});
  }

  var buffer=win.AudioBuffer&&win.AudioBuffer.prototype,channel=method(buffer,'getChannelData');
  if(channel){
    var done=new WeakMap();
    var noiseChannel=function(buf,n){var seen=done.get(buf);if(!seen){seen={};done.set(buf,seen)}
      var data=apply(channel,buf,[n]);if(!seen[n]){seen[n]=1;each(data,0,scale)}return data};
    wrap(buffer,'getChannelData',function(orig,self,args){var data=apply(orig,self,args);try{noiseChannel(self,args[0]>>>0)}catch(e){}return data});
    wrap(buffer,'copyFromChannel',function(orig,self,args){try{noiseChannel(self,args[1]>>>0)}catch(e){}return apply(orig,self,args)});
  }
  var analyser=win.AnalyserNode&&win.AnalyserNode.prototype;
  [['getFloatFrequencyData',shift],['getFloatTimeDomainData',scale],['getByteFrequencyData',flip],['getByteTimeDomainData',flip]].forEach(function(e){
    wrap(analyser,e[0],function(orig,self,args){var out=apply(orig,self,args);try{each(args[0],0,e[1])}catch(x){}return out});
  });

  // ---- navigator: never more than the real value ----
  function bucket(name,fn){hook(win.Navigator&&win.Navigator.prototype,name,'get',function(get,self,args){var v=apply(get,self,args);return typeof v==='number'?fn(v):v})}
  bucket('hardwareConcurrency',function(v){return v>=8?8:v>=4?4:v>=2?2:v});
  bucket('deviceMemory',function(v){return v>=4?4:v});
  follow(win);
}
patch(window);
}catch(e){}
""".trim()
}
