package io.github.mackweb.browser.engine

/**
 * Translating the visible text of a page: which text to take, how to put the translation in and take it out again, and which
 * languages are involved. The models are [TranslateModels]; the translator itself lives in the UI. Nothing here touches the network.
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
    /** Frames inside frames are followed this far. */
    const val MAX_FRAME_DEPTH = 3

    /**
     * Gathers the text of the rendered page, from the top, and remembers the nodes under [session]; then that of its frames from the
     * same origin. A frame from another origin cannot be reached from the page and keeps its own text. A frame used as an editor is
     * left alone, like any editable text. A page already translated is first put back, so a translation is never translated.
     * Answers a JSON string {"lang":…,"texts":[…]}.
     */
    fun collect(session: Int): String = """(function(){
var old=window.__mdxTr;
if(old)old.nodes.forEach(function(n,i){if(old.to[i]!==undefined&&n.nodeValue===old.to[i])n.nodeValue=old.from[i]});
var s={id:${session},nodes:[],from:[],to:[],lead:[],trail:[]},texts=[],total=0;
window.__mdxTr=s;
if(!document.body)return JSON.stringify({lang:'',texts:[]});
var skip='script,style,noscript,template,textarea,input,select,code,pre,kbd,samp,svg,canvas,[translate=no],.notranslate,[contenteditable]:not([contenteditable=false])';
function hidden(e){return e.checkVisibility?!e.checkVisibility({checkVisibilityCSS:true}):!e.getClientRects().length}
function walk(d,depth){
var w=d.createTreeWalker(d.body,NodeFilter.SHOW_TEXT),t;
while(texts.length<$MAX_BLOCKS&&total<$MAX_PAGE_CHARS&&(t=w.nextNode())){
var raw=t.nodeValue,core=raw.trim(),e=t.parentElement;
if(!e||core.length<2||core.length>$MAX_BLOCK_CHARS||!/\p{L}/u.test(core)||e.closest(skip))continue;
if(hidden(e))continue;
var a=raw.indexOf(core);
s.nodes.push(t);s.from.push(raw);s.lead.push(raw.slice(0,a));s.trail.push(raw.slice(a+core.length));texts.push(core);total+=core.length}
if(depth>=$MAX_FRAME_DEPTH)return;
d.querySelectorAll('iframe,frame').forEach(function(f){try{
var x=f.contentDocument;
if(x&&x.body&&x.designMode!=='on'&&!x.body.isContentEditable&&!f.closest(skip)&&!hidden(f))walk(x,depth+1)}catch(err){}})}
walk(document,0);
return JSON.stringify({lang:document.documentElement.lang||'',texts:texts})})()"""

    /** The language the page declares, without reading anything else of it. */
    const val DECLARED = "(function(){var e=document.documentElement;return String(e&&e.lang||'').slice(0,35)})()"

    /**
     * The language to offer translating a finished page from, or null for no offer. Only what the page declares counts: nothing is
     * guessed from its text. [declinedHere]: the reader said "Not now" for this site in this tab.
     */
    fun offer(
        declared: String?, target: String, supported: Collection<String>, neverLanguages: Set<String>,
        enabled: Boolean, privateTab: Boolean, neverSite: Boolean, declinedHere: Boolean,
    ): String? {
        if (!enabled || privateTab || neverSite || declinedHere || !declares(declared)) return null
        return language(declared, supported)?.takeIf { it != target && it !in neverLanguages }
    }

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
        "s.nodes.forEach(function(n,i){if(s.to[i]===undefined||!n.isConnected||!n.ownerDocument.defaultView)return;live=true;" +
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

    private val RENAMED = mapOf("iw" to "he", "in" to "id", "ji" to "yi", "no" to "nb", "fil" to "tl")
    private val TRADITIONAL = setOf("hant", "tw", "hk", "mo")

    /** A BCP-47 tag or locale code as one of [supported], or null ("und", "", a language without a model). */
    fun language(tag: String?, supported: Collection<String>): String? {
        val parts = tag.orEmpty().trim().lowercase().split('-', '_')
        var base = RENAMED[parts[0]] ?: parts[0]
        if (base == "zh") base = if (parts.any { it in TRADITIONAL } && "hans" !in parts) "zh-Hant" else "zh-Hans"
        return base.takeIf { it in supported }
    }

    /**
     * The page's language: what the page declares, else what was identified in its text. A language declared but without a model
     * gives null, so the user is asked.
     */
    fun source(declared: String?, identified: String?, supported: Collection<String>): String? =
        if (declares(declared)) language(declared, supported) else language(identified, supported)

    /** Whether the page says which language it is in. */
    fun declares(declared: String?) = !declared.isNullOrBlank() && declared.trim().lowercase() != "und"

    /** The language to translate into: the chosen one, else the device's, else English. */
    fun target(saved: String?, device: String?, supported: Collection<String>): String =
        language(saved, supported) ?: language(device, supported) ?: TranslateModels.PIVOT
}
