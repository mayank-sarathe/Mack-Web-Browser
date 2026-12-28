package io.github.mackweb.browser.engine

/**
 * "Force zoom": two fingers zoom a page even when its author switched that off. Off by default.
 *
 * Two things block a pinch, and [SCRIPT] undoes both, in the top page only (never in a frame), never on Mack's own pages and never
 * on a map, where pinch belongs to the map:
 * - the viewport tag (`user-scalable=no`, or a low `maximum-scale`), changed by the rule in [rewrite];
 * - `touch-action` on `html` or `body`.
 *
 * [rewrite] states the viewport rule in Kotlin; the script carries the same rule in JavaScript, and `ForceZoomTest` holds the two together.
 */
object ForceZoom {
    private val EQUALS = Regex("\\s*=\\s*")
    private val SEPARATORS = Regex("[\\s,;]+")
    private val NUMBER = Regex("^[+-]?(\\d+(\\.\\d*)?|\\.\\d+)")
    private val LIMITS = setOf("user-scalable", "maximum-scale")

    /** The viewport `content` with the zoom limits lifted. A tag that does not block zooming comes back exactly as it was. */
    fun rewrite(content: String): String {
        val parts = content.replace(EQUALS, "=").split(SEPARATORS).filter { it.isNotEmpty() }
        if (parts.none(::blocks)) return content
        return (parts.filterNot { it.substringBefore('=').lowercase() in LIMITS } + "maximum-scale=10" + "user-scalable=yes").joinToString(", ")
    }

    /** Read as browsers do: `user-scalable` allows only "yes" or a number of at least 1 (either sign); a `maximum-scale` under 5 limits. */
    private fun blocks(part: String): Boolean {
        val value = part.substringAfter('=', "").lowercase()
        if (value.isEmpty() || value == "device-width" || value == "device-height") return false
        val n = NUMBER.find(value)?.value?.toDoubleOrNull()
        return when (part.substringBefore('=').lowercase()) {
            "user-scalable" -> value != "yes" && (n == null || (n > -1 && n < 1))
            "maximum-scale" -> value == "yes" || n == null || (n >= 0 && n < 5)
            else -> false
        }
    }

    /**
     * Runs at document start (or after the load on a WebView without that). It changes at most 50 times per page, so a page that puts
     * its own value back each time cannot keep the two writing forever.
     */
    val SCRIPT: String = """
(function(){try{
if(window!==window.top)return;
var h=location.hostname.toLowerCase().replace(/\.+${'$'}/,''),p=location.pathname.toLowerCase(),maps=/^\/maps(\/|${'$'})/.test(p);
if(h==='appassets.androidplatform.net'||/\.invalid${'$'}/.test(h))return;
if(/^(maps\.app\.goo\.gl|maps\.apple\.com|(www\.)?waze\.com)${'$'}/.test(h)||/(^|\.)openstreetmap\.org${'$'}/.test(h)||(/^(goo\.gl|g\.co)${'$'}/.test(h)&&p.indexOf('/maps')===0)||(/^(www\.|maps\.)?(google|yandex)\.[a-z]{2,3}(\.[a-z]{2})?${'$'}/.test(h)&&(maps||h.indexOf('maps.')===0))||(/^(www\.)?bing\.com${'$'}/.test(h)&&maps)||(/(^|\.)here\.com${'$'}/.test(h)&&(h.indexOf('wego.')===0||maps||p.indexOf('/directions')===0)))return;
function blocks(x){var i=x.indexOf('=');if(i<0)return false;var k=x.slice(0,i).toLowerCase(),v=x.slice(i+1).toLowerCase();if(!v||v==='device-width'||v==='device-height')return false;var n=parseFloat(v);
if(k==='user-scalable')return v!=='yes'&&!(Math.abs(n)>=1);
if(k==='maximum-scale')return v==='yes'||!(n<0||n>=5);
return false}
function rewrite(c){var a=c.replace(/\s*=\s*/g,'=').split(/[\s,;]+/).filter(Boolean);if(!a.some(blocks))return c;
return a.filter(function(x){return !/^(user-scalable|maximum-scale)(=|${'$'})/i.test(x)}).concat('maximum-scale=10','user-scalable=yes').join(', ')}
var left=50,watched=[],mo;
function fix(m){if(left<1||!m||m.nodeName!=='META'||String(m.getAttribute('name')||'').toLowerCase()!=='viewport')return;var c=m.getAttribute('content');if(!c)return;var n=rewrite(c);if(n!==c){left--;m.setAttribute('content',n)}}
function free(e){if(!e||!e.style)return;if(watched.indexOf(e)<0){watched.push(e);mo.observe(e,{attributes:true,attributeFilter:['style']})}
if(left>0&&(e.style.getPropertyValue('touch-action')!=='auto'||e.style.getPropertyPriority('touch-action')!=='important')){left--;e.style.setProperty('touch-action','auto','important')}}
function all(){var m=document.getElementsByTagName('meta');for(var i=0;i<m.length;i++)fix(m[i]);free(document.documentElement);free(document.body)}
mo=new MutationObserver(function(list){for(var i=0;i<list.length;i++){var r=list[i];
if(r.type==='attributes'){if(r.attributeName!=='style')fix(r.target);else if(r.target===document.documentElement||r.target===document.body)free(r.target)}
else for(var j=0;j<r.addedNodes.length;j++){var n=r.addedNodes[j],t=n.nodeName;if(t==='META')fix(n);else if(t==='HEAD'||t==='BODY'||t==='HTML')all()}}});
mo.observe(document,{childList:true,subtree:true,attributes:true,attributeFilter:['content','name']});
all();
document.addEventListener('DOMContentLoaded',all);
}catch(e){}})();
""".trim()
}
