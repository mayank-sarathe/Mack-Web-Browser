package io.github.mackweb.browser.engine

/**
 * The "Mack" button that joins a video site's own bottom bar, and the bar the browser draws where the site has none: YouTube's
 * website drops its bar on Shorts, its app keeps it.
 */
object SiteBarPolicy {
    enum class Item(val path: String) { HOME("/"), SHORTS("/shorts"), SUBSCRIPTIONS("/feed/subscriptions"), YOU("/feed/library") }

    /** A YouTube Shorts page: the one place the browser draws the site's bar. */
    fun hasOwnBar(url: String): Boolean {
        val uri = parse(url) ?: return false
        val host = uri.host.lowercase()
        return (host == "youtube.com" || host == "m.youtube.com" || host == "www.youtube.com") && uri.path.orEmpty().startsWith("/shorts")
    }

    /** A YouTube page: the one whose bar is read, so that Shorts can be drawn like it. */
    fun isYouTube(url: String): Boolean {
        val host = parse(url)?.host?.lowercase() ?: return false
        return host == "youtube.com" || host == "m.youtube.com" || host == "www.youtube.com"
    }

    /** One shape of an icon as the site's bar gives it: path data only, of a sane length. */
    fun isPath(d: String): Boolean = d.length in 2..4000 && d[0] in "Mm" && d.all { it in "MmLlHhVvCcSsQqTtAaZzEe0123456789 ,.-+" }

    /**
     * [d] with every number set apart. SVG lets an arc's two flags run into what follows ("0 001.5"), which Android's path
     * reader takes for one number.
     */
    fun spaced(d: String): String {
        val out = StringBuilder()
        var i = 0
        var arc = false
        var at = 0 // which of an arc's seven values comes next
        while (i < d.length) {
            val c = d[i]
            when {
                c in "eE" || !c.isLetter() && !c.isDigit() && c != '.' && c != '-' && c != '+' -> i++
                c.isLetter() -> { arc = c == 'a' || c == 'A'; at = 0; out.append(c).append(' '); i++ }
                arc && (at == 3 || at == 4) && (c == '0' || c == '1') -> { out.append(c).append(' '); at++; i++ }
                else -> {
                    val number = NUMBER.matchAt(d, i)?.value ?: c.toString()
                    out.append(number).append(' ')
                    i += number.length
                    at = (at + 1) % 7
                }
            }
        }
        return out.toString().trim()
    }

    private val NUMBER = Regex("[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?")

    /**
     * Reads the site's own bar so that Shorts, which has none, can be drawn with the very same icons and words: for Home,
     * Shorts, Subscriptions and You, in that order, [label, outline paths, filled paths, picture]; null while the bar is not
     * whole. The picture is the small round one on You, copied as pixels once the page has it, else empty.
     */
    const val LOOK_SCRIPT = """(function(){var b=document.querySelector('ytm-pivot-bar-renderer');if(!b)return null;
var i=[].slice.call(b.querySelectorAll('ytm-pivot-bar-item-renderer'));if(i.length!==4)return null;
return i.map(function(e){var t=e.querySelector('.pivot-bar-item-title'),m=e.querySelector('img'),data='';
function d(f){return [].map.call(e.querySelectorAll('c3-icon[fill-icon="'+f+'"] svg path'),function(p){return p.getAttribute('d')||''})}
if(m&&m.src){var p=window.__mdxPic;if(!p||p.src!==m.src){p=window.__mdxPic={src:m.src,data:''};var g=new Image();g.crossOrigin='anonymous';
g.onload=function(){var c=document.createElement('canvas');c.width=c.height=96;c.getContext('2d').drawImage(g,0,0,96,96);p.data=c.toDataURL()};g.src=m.src}data=p.data}
return [t?t.textContent.trim():'',d('false'),d('true'),data]})})()"""

    fun address(url: String, item: Item): String = "https://" + (parse(url)?.host ?: "m.youtube.com") + item.path

    /** A meeting page does not scroll: there a tap, not a scroll upward, brings the floating button. */
    fun showsButtonOnTap(url: String) = AppModePolicy.isMeetingSite(url)

    /**
     * Puts the Mack item at one end of the site's bottom bar ([left] or right) and answers 1 while that bar is on screen, 0 when
     * there is none. A press logs [signal], which only the browser knows the meaning of: showing or hiding its own bars.
     */
    fun tabScript(signal: String, left: Boolean): String {
        require(signal.all { it.isLetterOrDigit() || it == '-' || it == ':' })
        return """(function(){var b=document.querySelector('ytm-pivot-bar-renderer');if(!b)return 0;
var i=b.querySelector('ytm-pivot-bar-item-renderer');if(!i)return 0;var row=i.parentNode,m=b.querySelector('[data-mack]');
if(!m){m=document.createElement('div');m.setAttribute('data-mack','');m.setAttribute('role','button');m.setAttribute('tabindex','0');m.setAttribute('aria-label','Mack');
m.style.cssText='flex:1;display:flex;flex-direction:column;align-items:center;justify-content:center;font-size:10px;line-height:14px;cursor:pointer;min-width:48px';
var o=document.createElement('span');o.style.cssText='width:22px;height:22px;margin:1px;border-radius:50%;background:conic-gradient(#12c4e8,#1e5bf0,#7a2bd0,#d61f8c,#ff5a3c,#ff9a1f,#12c4e8);-webkit-mask:radial-gradient(circle,transparent 6px,#000 6.5px)';
var t=document.createElement('span');t.textContent='Mack';m.appendChild(o);m.appendChild(t);
m.addEventListener('click',function(e){e.preventDefault();e.stopPropagation();console.log('$signal')},true)}
m.style.color=getComputedStyle(i.querySelector('.pivot-bar-item-title')||i).color;
if((${left}?row.firstElementChild:row.lastElementChild)!==m){if(${left})row.insertBefore(m,row.firstChild);else row.appendChild(m)}
var r=b.getBoundingClientRect(),s=getComputedStyle(b);return r.height>0&&s.display!=='none'&&s.visibility!=='hidden'&&r.top<window.innerHeight-8?1:0})()"""
    }

    private fun parse(url: String): java.net.URI? = runCatching { java.net.URI(url.substringBefore('?').substringBefore('#')) }.getOrNull()
        ?.takeIf { it.scheme.equals("https", true) && it.host != null }
}
