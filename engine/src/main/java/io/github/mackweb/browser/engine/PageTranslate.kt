package io.github.mackweb.browser.engine

/**
 * Translating the visible text of a page: which text to take, how to put the translation in and take it out again, and which
 * languages and models are involved. The translator itself (ML Kit) lives in the UI; nothing here touches the network.
 *
 * The page's own JavaScript shares the world these scripts run in, so everything read back is capped again in native code, and
 * translations go in as text ([nodeValue][collect]), never as HTML.
 */
object PageTranslate {
    const val MAX_BLOCKS = 4000
    const val MAX_BLOCK_CHARS = 2000
    const val MAX_PAGE_CHARS = 120_000
    /** Translations are put into the page this many at a time, so a long page changes while it is being translated. */
    const val BATCH = 20
    /** ML Kit gives no size for a model; its guide says "around 30MB" each. */
    const val MODEL_MB = 30
    /** ML Kit ships English inside the library: there is no English model to download or delete. */
    const val BUILT_IN = "en"

    /**
     * Gathers the text of the rendered page, from the top, and remembers the nodes under [session]. A page already translated is first
     * put back, so a translation is never translated. Answers a JSON string {"lang":…,"texts":[…]}.
     */
    fun collect(session: Int): String = """(function(){
var old=window.__mdxTr;
if(old)old.nodes.forEach(function(n,i){if(old.to[i]!==undefined&&n.nodeValue===old.to[i])n.nodeValue=old.from[i]});
var s={id:${session},nodes:[],from:[],to:[],lead:[],trail:[]},texts=[],total=0,t;
window.__mdxTr=s;
if(!document.body)return JSON.stringify({lang:'',texts:[]});
var skip='script,style,noscript,template,textarea,input,select,code,pre,kbd,samp,svg,canvas,[translate=no],.notranslate,[contenteditable]:not([contenteditable=false])';
var w=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT);
while(texts.length<$MAX_BLOCKS&&total<$MAX_PAGE_CHARS&&(t=w.nextNode())){
var raw=t.nodeValue,core=raw.trim(),e=t.parentElement;
if(!e||core.length<2||core.length>$MAX_BLOCK_CHARS||!/\p{L}/u.test(core)||e.closest(skip))continue;
if(e.checkVisibility?!e.checkVisibility({checkVisibilityCSS:true}):!e.getClientRects().length)continue;
var a=raw.indexOf(core);
s.nodes.push(t);s.from.push(raw);s.lead.push(raw.slice(0,a));s.trail.push(raw.slice(a+core.length));texts.push(core);total+=core.length}
return JSON.stringify({lang:document.documentElement.lang||'',texts:texts})})()"""

    /**
     * Puts [translations] in, starting at block [from]; a null keeps that block as it is. [shown] false only remembers them, for a
     * reader who is looking at the original. Answers false when the page no longer holds [session].
     */
    fun apply(session: Int, from: Int, translations: List<String?>, shown: Boolean): String {
        val list = translations.joinToString(",", "[", "]") { if (it == null) "null" else quote(it) }
        return "(function(){var s=window.__mdxTr;if(!s||s.id!==$session)return false;" +
            "$list.forEach(function(x,k){var i=$from+k,n=s.nodes[i];if(!n||x===null)return;var v=s.lead[i]+x+s.trail[i];" +
            "if($shown&&n.nodeValue===s.from[i])n.nodeValue=v;s.to[i]=v});return true})()"
    }

    /**
     * Shows the original text, or the translation again. Text the page has changed itself since is left alone. Answers false when
     * the translated text is gone from the page.
     */
    fun show(session: Int, original: Boolean): String = "(function(){var s=window.__mdxTr,live=false;if(!s||s.id!==$session)return false;" +
        "s.nodes.forEach(function(n,i){if(s.to[i]===undefined||!n.isConnected)return;live=true;" +
        if (original) "if(n.nodeValue===s.to[i])n.nodeValue=s.from[i]});return live})()" else "if(n.nodeValue===s.from[i])n.nodeValue=s.to[i]});return live})()"

    /** A JavaScript string literal for any text. */
    fun quote(s: String): String {
        val out = StringBuilder(s.length + 2).append('"')
        for (c in s) when {
            c == '"' || c == '\\' -> out.append('\\').append(c)
            c < ' ' || c == '\u2028' || c == '\u2029' || c == '<' -> out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
            else -> out.append(c)
        }
        return out.append('"').toString()
    }

    /** The text the page language is guessed from: the longest blocks first, as menus and buttons say little. */
    fun sample(texts: List<String>, limit: Int = 1000): String {
        val out = StringBuilder()
        for (t in texts.sortedByDescending { it.length }) {
            if (out.length >= limit) break
            out.append(t, 0, minOf(t.length, limit - out.length)).append(' ')
        }
        return out.toString().trim()
    }

    private val RENAMED = mapOf("iw" to "he", "in" to "id", "ji" to "yi", "nb" to "no", "nn" to "no", "fil" to "tl")

    /** A BCP-47 tag or locale code as one of [supported], or null ("und", "", a language without a model). */
    fun language(tag: String?, supported: Collection<String>): String? {
        val base = tag.orEmpty().trim().substringBefore('-').substringBefore('_').lowercase()
        return (RENAMED[base] ?: base).takeIf { it in supported }
    }

    /**
     * The page's language: what was identified in its text, else what the page declares. A language identified but without a model
     * gives null rather than the declared one, which is then likely wrong.
     */
    fun source(identified: String?, declared: String?, supported: Collection<String>): String? =
        if (identified.isNullOrBlank() || identified == "und") language(declared, supported) else language(identified, supported)

    /** The language to translate into: the chosen one, else the device's, else English. */
    fun target(saved: String?, device: String?, supported: Collection<String>): String =
        language(saved, supported) ?: language(device, supported) ?: BUILT_IN

    /** The models still to download to translate [source] into [target]. */
    fun needed(source: String, target: String, downloaded: Set<String>): List<String> =
        listOf(source, target).distinct().filter { it != BUILT_IN && it !in downloaded }
}
