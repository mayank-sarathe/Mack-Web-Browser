package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.UrlPolicy

/** Things you do to the page in front of you: back and forward, home, bookmark it, reader mode. */
class PageActions(private val model: TabsModel, private val session: ProfileSession, private val home: HomePage, private val signals: UiSignals) {
    /** Back and forward answer at once, then once more after the page reports its new history (the engine posts it). */
    fun navigate(go: (EngineTab) -> Unit) {
        val tab = model.current ?: return
        go(tab); signals.refreshToolbar()
        signals.ui.postDelayed({ signals.refreshToolbar() }, 150); signals.ui.postDelayed({ signals.refreshToolbar() }, 700)
    }

    fun goHome() { model.current?.let { it.loadHomePage(home.html(it.isPrivate && !session.profiles.isGuest)) } }

    fun toggleBookmark() {
        val tab = model.current ?: return
        if (tab.url == UrlPolicy.BLANK || tab.isErrorPage) return
        signals.toast(if (session.store.toggleBookmark(tab.title, tab.url)) "Bookmarked" else "Bookmark removed")
        signals.refreshToolbar()
        signals.renderPanel()
    }

    fun readerMode() { model.current?.runScript(READER_JS) }

    private companion object {
        const val READER_JS = """(function(){if(window.__mdxReader){location.reload();return}
var a=document.querySelector('article')||document.querySelector('main')||document.querySelector('[role=main]');
if(!a){var best=null,bl=0;document.querySelectorAll('div,section').forEach(function(e){var t=0;e.querySelectorAll(':scope>p').forEach(function(p){t+=p.textContent.length});if(t>bl){bl=t;best=e}});a=best}
if(!a)return;
var h=document.querySelector('h1');var title=h?h.textContent:document.title;var out='';
a.querySelectorAll('p,h2,h3,li,blockquote,img').forEach(function(n){var tg=n.tagName.toLowerCase();if(tg==='img'){if(n.src)out+='<img src="'+n.src.replace(/"/g,'')+'">'}else{var t=n.textContent.trim();if(t)out+='<'+tg+'>'+t.replace(/</g,'&lt;')+'</'+tg+'>'}});
document.body.innerHTML='<div id=mdxr><h1></h1>'+out+'</div>';document.querySelector('#mdxr h1').textContent=title;
var st=document.createElement('style');st.textContent='body{background:#faf7f0;color:#222;margin:0}#mdxr{max-width:42em;margin:0 auto;padding:24px;font:19px/1.6 Georgia,serif}#mdxr img{max-width:100%}';document.head.appendChild(st);window.__mdxReader=1})()"""
    }
}
