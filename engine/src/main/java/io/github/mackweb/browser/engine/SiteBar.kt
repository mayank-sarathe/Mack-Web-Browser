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
