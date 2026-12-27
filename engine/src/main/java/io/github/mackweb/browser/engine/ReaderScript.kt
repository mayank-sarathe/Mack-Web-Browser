package io.github.mackweb.browser.engine

/**
 * The JavaScript of the reader view. It runs in the page it redraws: Mozilla Readability picks out the article (from a copy of the
 * document), and a simpler script of Mack's own takes over when Readability finds nothing or cannot run. The article is moved into the
 * page as nodes, never as an HTML string.
 */
object ReaderScript {
    /** What [enter] answers when the page now shows the article. */
    const val SHOWN = "\"ok\""

    fun css(theme: ReaderTheme, size: Int): String =
        ":root{color-scheme:${if (theme.dark) "dark" else "only light"}}" +
            "html,body{margin:0!important;padding:0!important;background:${theme.bg}!important;color:${theme.ink}!important;width:auto!important;height:auto!important;overflow:visible!important}" +
            "#mdxr{max-width:42em;margin:0 auto;padding:24px;font:${ReaderPrefs.size(size)}px/1.6 Georgia,serif;overflow-wrap:break-word}" +
            "#mdxr h1{line-height:1.25;font-size:1.5em}#mdxr img,#mdxr video{max-width:100%;height:auto}#mdxr iframe{max-width:100%}" +
            "#mdxr pre{white-space:pre-wrap}#mdxr table{max-width:100%}#mdxr a{color:${theme.link}}"

    /** Turns the page into the reader view. Answers "ok", or "none" when there is no article to show. */
    fun enter(readability: String, theme: ReaderTheme, size: Int): String = """(function(){
if(window.__mdxReader)return 'ok';
var art=null;
try{art=(function(){var module;
$readability
var r=new Readability(document.cloneNode(true),{serializer:function(e){return e}}).parse();
return r&&r.content&&(r.textContent||'').trim()?{title:r.title,lang:r.lang,node:r.content}:null})()}catch(e){}
if(!art){
var a=document.querySelector('article')||document.querySelector('main')||document.querySelector('[role=main]');
if(!a){var best=null,bl=0;document.querySelectorAll('div,section').forEach(function(e){var t=0;e.querySelectorAll(':scope>p').forEach(function(p){t+=p.textContent.length});if(t>bl){bl=t;best=e}});a=best}
if(!a)return 'none';
var box=document.createElement('div');
a.querySelectorAll('p,h2,h3,li,blockquote,img').forEach(function(n){var tg=n.tagName.toLowerCase();if(tg==='img'){if(n.src){var i=document.createElement('img');i.src=n.src;box.appendChild(i)}}else{var t=n.textContent.trim();if(t){var el=document.createElement(tg);el.textContent=t;box.appendChild(el)}}});
if(!box.firstChild)return 'none';
var h=document.querySelector('h1');art={title:h?h.textContent:document.title,lang:'',node:box}}
var root=document.createElement('div');root.id='mdxr';root.lang=art.lang||document.documentElement.lang||'';
var head=document.createElement('h1');head.textContent=art.title||document.title;root.appendChild(head);
var body=document.importNode(art.node,true);
body.querySelectorAll('script,style,link,form,input,button,select,textarea').forEach(function(n){n.remove()});
[body].concat(Array.prototype.slice.call(body.querySelectorAll('*'))).forEach(function(n){Array.prototype.slice.call(n.attributes).forEach(function(x){if(/^on|^style$/i.test(x.name))n.removeAttribute(x.name)})});
root.appendChild(body);
var sheet=new CSSStyleSheet();sheet.replaceSync(${quote(css(theme, size))});
document.querySelectorAll('style,link[rel~="stylesheet"]').forEach(function(n){n.remove()});
[document.documentElement,document.body].forEach(function(n){n.removeAttribute('style');n.removeAttribute('class')});
if(!document.querySelector('meta[name=viewport]')){var m=document.createElement('meta');m.name='viewport';m.content='width=device-width,initial-scale=1';document.head.appendChild(m)}
document.body.replaceChildren(root);
document.adoptedStyleSheets=[sheet];
window.__mdxSheet=sheet;window.__mdxReader=1;window.scrollTo(0,0);return 'ok'})()"""

    /** New colours or font size for the view that is showing. */
    fun restyle(theme: ReaderTheme, size: Int): String = "window.__mdxSheet&&window.__mdxSheet.replaceSync(${quote(css(theme, size))})"

    /**
     * The article's text for read aloud, as a JSON string {"lang":…,"blocks":[…]}, one block for each paragraph, heading or list item.
     * Null when the page is not in the reader view. Cut off after [limit] characters.
     */
    fun text(limit: Int = 200_000): String = """(function(){var r=document.getElementById('mdxr');if(!window.__mdxReader||!r)return null;
var B=/^(P|H[1-6]|LI|BLOCKQUOTE|PRE|FIGCAPTION|CAPTION|TD|TH|DT|DD|DIV|SECTION|ARTICLE|UL|OL|DL|TABLE|TR|FIGURE|ASIDE|HEADER|FOOTER)$/;
var out=[],cur=null,buf='',n=0,t,w=document.createTreeWalker(r,NodeFilter.SHOW_TEXT);
function push(){if(buf.trim())out.push(buf);buf=''}
while(n<$limit&&(t=w.nextNode())){var e=t.parentNode;while(e!==r&&!B.test(e.tagName))e=e.parentNode;if(e!==cur){push();cur=e}var s=t.data.slice(0,$limit-n);buf+=s;n+=s.length}
push();return JSON.stringify({lang:r.lang,blocks:out})})()"""

    /** True when [a] and [b] are one loaded page: a jump to a footnote changes only what follows the #. */
    fun samePage(a: String, b: String): Boolean = a.substringBefore('#') == b.substringBefore('#')

    private fun quote(s: String): String = "'" + s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n") + "'"
}
