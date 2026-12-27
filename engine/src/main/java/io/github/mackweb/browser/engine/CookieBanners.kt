package io.github.mackweb.browser.engine

/**
 * Cookie-banner hiding: the pure policy. It hides banners and does not answer them, so no consent is given or refused.
 * Off in Standard and on in Strict and Maximum, unless the profile's global switch or a site's own switch says otherwise.
 */
object CookieBanners {
    /** @param shieldsOn Shields are not Off for the site. @param protectedHost a sign-in, payment or meeting page. */
    fun hides(shieldsOn: Boolean, strictLike: Boolean, global: Boolean?, site: Boolean?, protectedHost: Boolean): Boolean =
        shieldsOn && !protectedHost && (site ?: global ?: strictLike)

    /** What a switch stores: nothing when it only says what would apply anyway, so the choice keeps following the level. */
    fun override(value: Boolean, inherited: Boolean): Boolean? = value.takeIf { it != inherited }

    /** True when any setting could turn hiding on, so the lists are worth downloading and compiling. */
    fun wanted(defaultStrictLike: Boolean, global: Boolean?, siteSwitches: Collection<Boolean>, anySiteStrictLike: Boolean): Boolean =
        siteSwitches.any { it } || (global ?: (defaultStrictLike || anySiteStrictLike))

    private val declaration = Regex("""^(overflow(-x|-y)?|position)\s*:\s*[a-z-]+(\s*!\s*important)?$""", RegexOption.IGNORE_CASE)

    /**
     * Stylesheet for the `selector<TAB>style` lines of `:style()` rules. Only `overflow` and `position` are applied (enough to give
     * a page its scrolling back); every other declaration is dropped, and so is a selector that could leave its rule.
     */
    fun styleCss(lines: String, usable: (String) -> Boolean, max: Int = 200): String = lines.lineSequence().mapNotNull { line ->
        val selector = line.substringBefore('\t', "").trim()
        if (selector.isEmpty() || !usable(selector)) return@mapNotNull null
        val style = line.substringAfter('\t').split(';').map { it.trim() }.filter { declaration.matches(it) }
        if (style.isEmpty()) null else "$selector{${style.joinToString(";")}}"
    }.distinct().take(max).joinToString("\n")

    /** A class or id the engine can be asked about. Characters outside the BMP would not survive the JNI string conversion. */
    fun usableToken(t: String): Boolean = t.isNotEmpty() && t.length <= 200 && t.none { it.isWhitespace() || it == '\u0000' || it.isSurrogate() }

    /** Times after a page finished at which it is asked for new classes and ids: banners often arrive late. */
    val POLL_DELAYS_MS = longArrayOf(0, 700, 2000, 4500, 9000, 16000)

    /**
     * Returns `[classes, ids]` seen on the page since the last call. The first call scans the document and starts a MutationObserver;
     * no more than 2000 of each are handed out per call and 20000 are remembered.
     */
    const val COLLECT_JS = "(function(){var w=window,s=w.__mdxCk;if(!s){s=w.__mdxCk={seen:new Set(),c:[],i:[]};" +
        "var put=function(k,n,l){if(n&&s.seen.size<20000&&!s.seen.has(k+n)){s.seen.add(k+n);l.push(n)}};" +
        "var add=function(e){var l=e.classList;if(l)for(var k=0;k<l.length;k++)put('.',l[k],s.c);var d=e.getAttribute&&e.getAttribute('id');put('#',d,s.i)};" +
        "var all=function(r){if(r.nodeType!==1)return;add(r);var l=r.querySelectorAll('[class],[id]');for(var k=0;k<l.length;k++)add(l[k])};" +
        "var d=document.documentElement;if(!d){w.__mdxCk=null;return[[],[]]}all(d);" +
        "new MutationObserver(function(m){for(var j=0;j<m.length;j++){var x=m[j];if(x.type==='attributes')add(x.target);else for(var k=0;k<x.addedNodes.length;k++)all(x.addedNodes[k])}})" +
        ".observe(d,{subtree:true,childList:true,attributes:true,attributeFilter:['class','id']})}" +
        "return[s.c.splice(0,2000),s.i.splice(0,2000)]})()"
}
