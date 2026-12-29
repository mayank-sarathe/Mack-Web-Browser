package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.StartLayout
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * The Classic Start Page once it scrolls: "Page scrolls" and the bands below the first screen, the floating controls that never move,
 * panels that never push the page, the four-card row, the clock beside the logo, the one-line shortcut row and the Apps panel.
 */
class ClassicScrollTest {
    private val home = File("src/main/res/raw/home.html").readText()
    private val css = home.substringBefore("</style>")
    private val controller = File("src/main/java/io/github/mackweb/browser/ui/NewTabController.kt").readText()
    private fun rule(selector: String): String {
        val m = Regex("(?m)^\\s*" + Regex.escape(selector) + "\\{([^}]*)}").find(css)
        assertNotNull("no rule for $selector", m); return m!!.groupValues[1]
    }

    // ---- "Page scrolls" and the bands
    @Test fun pageScrollsIsAStoredChoiceThatTravelsInThePayload() {
        assertTrue(home.contains("id=\"sw-scroll\"") && home.contains("send('pagescroll:'+(sc?'off':'on'))"))
        assertTrue(controller.contains("message == \"pagescroll:on\" || message == \"pagescroll:off\" -> data.setScroll(profile, message.endsWith(\":on\"))"))
        assertTrue(controller.contains(".put(\"scroll\", data.scroll(profile)).put(\"below\", JSONObject().also { b -> val on = data.below(profile); StartLayout.SECTIONS.forEach { b.put(it, it in on) } })"))
        // on unless the payload says no: a page that has not heard yet, and an older browser, both scroll
        assertTrue(home.contains("function scrolls(n){ return ((n||{}).start||{}).scroll!==false }"))
    }
    @Test fun aBandIsTheUsersChoiceAndOnlyWhileThePageScrolls() {
        val inPage = Regex("""var BDEF=\{(.*?)\};""", RegexOption.DOT_MATCHES_ALL).find(home)!!.groupValues[1]
        assertEquals(StartLayout.SECTIONS, Regex("""(\w+):\{name:""").findAll(inPage).map { it.groupValues[1] }.toList())
        assertTrue(home.contains("send('below:'+k+':'+(bon[k]?'off':'on'))"))
        assertTrue(controller.contains("it.size == 2 && it[0] in StartLayout.SECTIONS && (it[1] == \"on\" || it[1] == \"off\")") && controller.contains("data.setBelow(profile, it[0], it[1] == \"on\")"))
        // with scrolling off no band is on, whatever was chosen, and the switches are not offered
        assertTrue(home.contains("if(scrolls(n)) Object.keys(BDEF).forEach(function(k){ if(b[k]===true) o[k]=true })") && home.contains("$('belowblk').hidden=!sc;"))
        for (id in StartLayout.SECTIONS) assertTrue(id, home.contains("<section class=\"band\" id=\"b-$id\" aria-labelledby=") && home.contains("$('b-$id').hidden=!on.$id"))
        assertTrue("nothing below: nothing to scroll to", home.contains("var any=!!(on.shields||on.turbo||on.share||pj); $('below').hidden=!any;"))
        assertEquals("every band starts hidden, so nothing shows before the first state", 4, Regex("""<section class="band" id="b-[a-z]+" aria-labelledby="[a-z-]+" hidden>""").findAll(home).count())
        assertTrue(home.contains("<div id=\"below\" hidden>"))
    }
    @Test fun moreFromDynamicMackIsABandWhileThePageScrollsAndAPanelWhenItDoesNot() {
        assertTrue(home.contains("pj=sc&&n.projects!==false&&PJ.length>0") && home.contains("$('b-proj').hidden=!pj"))
        assertTrue(home.contains("$('proj').onclick=function(){ if(!toBand('b-proj')) openPanel('proj') }"))
        val go = home.substring(home.indexOf("function toBand(id)"), home.indexOf("$('b-meet').onclick"))
        assertTrue("a hidden band is never a destination", go.contains("if(!b||b.hidden||$('below').hidden) return false;"))
        assertTrue("reduced motion: a plain jump", go.contains("matchMedia('(prefers-reduced-motion:reduce)').matches") && go.contains("behavior:calm?'auto':'smooth'"))
        assertTrue("the heading takes the focus", go.contains("h.focus({preventScroll:true})") && home.contains("<h2 id=\"bh-pj\" tabindex=\"-1\">"))
        // the by-line the panel shows, with the developer's photo
        val band = home.substring(home.indexOf("id=\"b-proj\""), home.indexOf("</section>", home.indexOf("id=\"b-proj\"")))
        assertTrue(band.contains("{{devphoto}}") && band.contains("<small>Created and developed by</small><b>Mayank Sarathe</b><span>also known as Dynamic_Mack.</span>"))
        assertFalse("no project is written into the page", band.contains("href="))
    }
    @Test fun aStoryIsBuiltFromTheSameListWithTheSameLinkCheckAndOnlyAsText() {
        val story = home.substring(home.indexOf("function story(p)"), home.indexOf("function projectsDraw"))
        assertTrue(story.contains("if(!PJ_OK.test(l.url)) return"))
        assertFalse(story.contains("innerHTML")); assertFalse(story.contains("insertAdjacentHTML"))
        for (part in listOf("artNode(p)", "p.name", "p.tag", "p.headline", "p.body", "p.points", "p.note", "p.links")) assertTrue(part, story.contains(part))
        assertTrue(home.contains("var band=$('b-plist'); band.textContent=''; list.forEach(function(p){ band.appendChild(story(p)) });"))
        // a drawing copied into several places keeps working when another copy is hidden: every copy gets ids of its own
        assertTrue(home.contains("e.id=old+k;") && home.contains("x.setAttribute('fill','url(#'+old+k+')')"))
        // the text column is held to a comfortable measure and the long text sits on a solid sheet, never on the wallpaper
        assertTrue(rule(".band").contains("max-width:928px") && rule(".band .lede").contains("max-width:720px"))
        assertTrue(rule("#below").contains("background:var(--bg)"))
    }
    @Test fun theBandsDrawFromTheLivePayloadLikeThePanels() {
        val draw = home.substring(home.indexOf("function bandsDraw(n)"), home.indexOf("var BIO=null;"))
        for (k in listOf("p.today", "p.all", "p.dataAll", "p.timeAll", "p.days", "p.protected", "t.pill", "t.speedup", "t.choices", "dlRun()")) assertTrue(k, draw.contains(k))
        assertTrue("hidden numbers are dots here too", draw.contains("vis?fmtN(p.today||0):DOTS"))
        assertTrue("fewer than two days: no chart", draw.contains("has=d.length>=2") && draw.contains("box.hidden=!has;"))
        assertFalse(draw.contains("innerHTML"))
        // Turbo: the same Connections control and the same live list as Mack today, through the same messages
        assertTrue(draw.contains("segFill($('b-tseg'),t,'bt',false)") && home.contains("send('dl:threads:'+c.k)"))
        assertTrue(home.contains("DLB=[['tu-live','tu-dls',{}],['b-live','b-dls',{}]]") && home.contains("DLB.forEach(function(x){ dlFill($(x[0]),$(x[1]),x[2],d) })"))
        assertTrue("live numbers only while the band is on screen", home.contains("new IntersectionObserver(") && home.contains("var want=(openName==='today'||BSEEN)&&document.visibilityState==='visible'"))
        assertTrue(home.contains("$('helper').onclick=$('b-helper').onclick=function(){ send('chip:mackdex') }"))
        assertFalse("screen sharing still never claims a state of its own", Regex("\\bReady\\b").containsMatchIn(home))
    }

    // ---- floating controls: fixed, never scrolling with the page
    @Test fun everyFloatingControlLivesInOneFixedLayerAndNoneIsPositionedInThePage() {
        assertTrue(css.contains("#float{position:fixed;inset:0;z-index:4;pointer-events:none}") && css.contains("#float>*{pointer-events:auto}"))
        val layer = home.substring(home.indexOf("<div id=\"float\">"), home.indexOf("</div>", home.indexOf("<div id=\"float\">")))
        for (id in listOf("tdbtn", "appbtn", "proj", "cust")) assertTrue(id, layer.contains("id=\"$id\""))
        assertTrue("the layer is outside the scrolling page", home.indexOf("<div id=\"float\">") > home.indexOf("</main>"))
        val page = home.substring(home.indexOf("<main id=\"page\">"), home.indexOf("</main>"))
        assertFalse(page.contains("class=\"corner") || page.contains("class=\"fab"))
        assertFalse("the phone's in-page link row is gone", home.contains("id=\"links\"") || home.contains("proj2") || home.contains("cust2"))
        // under the scrim (5) and the panels (6): with a panel open a tap on one of them is a tap outside the panel
        assertTrue(rule("#scrim").contains("z-index:5") && rule(".panel").contains("z-index:6"))
        // the same distance from both edges, on every size
        for ((a, b) in listOf("#proj" to "#cust", "#tdbtn" to "#appbtn")) {
            val start = Regex(Regex.escape(a) + """\{inset-inline-start:(\d+)px}""").find(css)!!.groupValues[1]; val end = Regex(Regex.escape(b) + """\{inset-inline-end:(\d+)px}""").find(css)!!.groupValues[1]
            assertEquals("$a / $b", start, end)
        }
        for (form in listOf("tabp", "phone")) {
            val m = Regex(""":root\[data-form=$form] #proj,:root\[data-form=$form] #tdbtn\{inset-inline-start:(\d+)px} :root\[data-form=$form] #cust,:root\[data-form=$form] #appbtn\{inset-inline-end:(\d+)px}""").find(css)
            assertNotNull(form, m); assertEquals(form, m!!.groupValues[1], m.groupValues[2])
        }
        assertFalse("no physical left or right on a floating control", Regex("""#(proj|cust|tdbtn|appbtn)\{(left|right):""").containsMatchIn(css))
        assertTrue("the last band clears the two pills", rule("#below").contains("padding:4px 0 calc(92px + env(safe-area-inset-bottom))"))
        assertTrue("48 dp targets", rule(".fab").contains("width:48px;height:48px") && css.contains(".corner::before{content:\"\";position:absolute;left:0;right:0;top:-4px;bottom:-4px}"))
    }
    @Test fun toDoAndAppsAreTheTopCornerButtons() {
        assertTrue(home.contains("$('tdbtn').onclick=function(){ openPanel('todo') }") && home.contains("$('appbtn').onclick=function(){ openPanel('apps') }"))
        assertTrue(css.contains("#tdbtn{inset-inline-start:20px} #appbtn{inset-inline-end:20px}"))
        // To-Do: only where a list is kept, with the number left; Apps: only when there is a list to show
        val badge = home.substring(home.indexOf("function tdBadge(n)"), home.indexOf("/* ---------- To-Do: the profile's task list."))
        assertTrue(badge.contains("bt.hidden=!ok;") && badge.contains("ok=tdOk(n)") && badge.contains("left?_f('To-Do: %1\$s left. Open the list',left):_t('To-Do. Open the list')"))
        assertTrue(home.contains("$('appbtn').hidden=!APPS;"))
        assertTrue("both start hidden", home.contains("id=\"tdbtn\" class=\"fab plate\" aria-label=\"To-Do\" hidden") && home.contains("id=\"appbtn\" class=\"fab plate\" aria-label=\"Apps\" hidden"))
        // they open on the side their button is on, as on the Material You page
        assertTrue(home.contains("<aside id=\"todo\" class=\"panel ls\"") && home.contains("<aside id=\"pside\" role=\"dialog\" class=\"panel ls\"") && home.contains("<aside id=\"apps\" class=\"panel\""))
        assertTrue(rule(".panel.ls").contains("inset-inline:8px auto") && rule(".panel").contains("inset-inline-end:8px"))
    }

    // ---- panels: none pushes the page
    @Test fun noPanelPushesThePageAndAllShareTheScrim() {
        assertFalse(css.contains(".shift")); assertFalse(home.contains("'shift'")); assertFalse(home.contains("padding-right:412px"))
        assertFalse("no panel gets a scrim of its own", home.contains("'dim'") || home.contains("#scrim.dim"))
        assertEquals("position:fixed;inset:0;z-index:5;background:rgba(0,0,0,.32);display:none", rule("#scrim"))
        val open = home.substring(home.indexOf("function openPanel("), home.indexOf("function closePanel("))
        assertTrue(open.contains("$('scrim').classList.add('on'); R.classList.add('lock');") && open.contains("send('panel:open')"))
        val close = home.substring(home.indexOf("function closePanel("), home.indexOf("$('scrim').onclick"))
        assertTrue(close.contains("$('scrim').classList.remove('on'); R.classList.remove('lock');") && close.contains("send('panel:closed')"))
        assertTrue(css.contains(":root.lock,:root.lock body{overflow:hidden}"))
        // one width rule for all of them; nothing about a panel moves the stage
        assertEquals(1, Regex("""width:min\(380px,calc\(100vw - 16px\)\)""").findAll(css).count())
        assertFalse(Regex("""#stage\{[^}]*transition""").containsMatchIn(css))
        assertTrue(home.contains("if(e.key==='Escape'&&openName){ e.preventDefault(); closePanel(); return }") && home.contains("$('scrim').onclick=function(){ closePanel() }") && home.contains("} else if (m.type === 'back') { closePanel();"))
    }

    // ---- the card row
    @Test fun theCardRowIsFourEqualCardsInOneRowOrTwoByTwo() {
        assertTrue(rule("#shelf").contains("display:grid;grid-template-columns:repeat(var(--wn,4),minmax(0,220px));justify-content:center"))
        assertTrue(home.contains("sh.setAttribute('data-n',list.length); sh.style.setProperty('--wn',list.length||1);"))
        assertTrue(css.contains(":root[data-form=tabp] #shelf{max-width:660px;grid-template-columns:repeat(2,minmax(0,1fr))}") && css.contains(":root[data-form=phone] #shelf{order:0;margin:0 0 var(--sp-shelf);max-width:none;grid-template-columns:repeat(2,minmax(0,1fr))}"))
        assertTrue("one height and one padding for every card", rule(".wg").contains("height:128px") && rule(".wg").contains("padding:14px 16px") && rule(".w-todo .open").contains("padding:14px 16px"))
        // a header, one primary line, one caption
        val build = home.substring(home.indexOf("function wBuild("), home.indexOf("function drawShelf("))
        assertEquals(3, Regex("""el\('div','pl',""").findAll(build).count()); assertTrue(build.contains("else if(k==='todo') w=todoBuild();"))
        assertFalse("no Clock card and no Dynamic Mack card", build.contains("k==='clock'") || build.contains("k==='proj'") || home.contains("w-clock") || home.contains(" w-proj") || home.contains(".w-proj"))
        assertTrue("the Turbo card says what is downloading now", build.contains("v.run?_f('%1\$s downloading',v.run):(t.mode||'')") && home.contains("if(NT&&was!==dlRun()){ drawShelf(NT); bandsDraw(NT) }"))
    }
    @Test fun theStatusLineIsUntouched() {
        assertEquals("display:inline-flex;align-items:center;height:40px;border-radius:20px;margin-top:var(--sp-line);padding:0 6px;max-width:100%", rule("#line"))
        assertTrue(home.contains("L.hidden=n.hero===false||!segs.length"))
    }

    // ---- the clock beside the logo
    @Test fun logoPlusClockIsTextOnlyWithADividerAndTheRealLogo() {
        assertTrue(home.contains("<button type=\"button\" role=\"radio\" data-v=\"both\">Logo + clock</button>"))
        for (h in StartLayout.HEADS) assertTrue(h, home.contains("data-v=\"$h\""))
        val head = home.substringAfter("<div id=\"head\">").substringBefore("<form class=\"search")
        assertTrue(head.indexOf("id=\"logo\"") < head.indexOf("id=\"hdiv\"") && head.indexOf("id=\"hdiv\"") < head.indexOf("id=\"clock\""))
        assertTrue("the real logo, never a drawn M", head.contains("<img class=\"mlogo\"") && !head.contains("<svg"))
        assertFalse("no card behind the clock", head.contains("plate"))
        for (sel in listOf("#clock", "#clock b", "#clock span", ":root[data-head=both] #clock", ":root[data-head=both] #clock b", ":root[data-head=both] #clock span"))
            assertFalse(sel, Regex("background|border|box-shadow").containsMatchIn(rule(sel)))
        assertTrue(rule("#head").contains("justify-content:center") && rule("#head").contains("text-shadow:var(--onwall-shadow)"))
        assertTrue(css.contains(":root[data-head=both] #hdiv{display:block}") && css.contains(":root[data-head=logo] #clock,:root[data-head=clock] #logo,:root[data-head=none] #head{display:none}"))
        assertTrue("it shrinks on a phone", css.contains(":root[data-form=phone][data-head=both] #clock b{font-size:32px"))
        // larger than before, in the bundled font, with every digit in a box of its own so the time never shifts
        assertTrue(rule(":root[data-head=both] #clock b").contains("font-size:56px") && rule("#clock").contains("font-family:MackClock"))
        assertTrue(css.contains("@font-face{font-family:MackClock;src:url(\"{{clockfont}}\")") && rule("#clock b i").contains("width:.64em"))
    }

    // ---- the shortcut row
    @Test fun favoritesAndMeetingsAreOneCentredRowThatScrollsSidewaysAndNeverWraps() {
        val tiles = rule(".tiles")
        for (p in listOf("display:flex", "flex-wrap:nowrap", "overflow-x:auto", "overflow-y:hidden", "scroll-snap-type:x proximity", "scrollbar-width:none")) assertTrue(p, tiles.contains(p))
        assertFalse(tiles.contains("grid")); assertFalse("no second row anywhere", Regex("""\.tiles[^{]*\{[^}]*(flex-wrap:wrap|grid-template)""").containsMatchIn(css))
        assertTrue(css.contains(".tiles::-webkit-scrollbar{display:none}"))
        assertTrue("centred by two equal springs, so the start is never cut off when the row overflows", css.contains(".tiles::before,.tiles::after{content:\"\";flex:1 0 0px}"))
        assertTrue(rule(".tile").contains("flex:0 0 84px") && rule(".tile").contains("scroll-snap-align:start") && rule("#rowwrap").contains("align-items:center"))
        // both tabs are the same element class, so the rule holds for both
        assertTrue(home.contains("<div class=\"tiles\" id=\"meet\"") && home.contains("<div class=\"tiles\" id=\"fav\""))
        // the edge that has more fades, in either reading direction
        assertTrue(css.contains(".tiles[data-more=l]{") && css.contains(".tiles[data-more=r]{") && css.contains(".tiles[data-more=lr]{"))
        assertTrue(home.contains("m=(a?(rtl?'r':'l'):'')+(z?(rtl?'l':'r'):'')") && home.contains("t.addEventListener('scroll',function(){ edge(t) },{passive:true})"))
        // every tile is a link or a button in page order: reachable by keyboard and TalkBack, which scroll it into view
        val fav = home.substring(home.indexOf("function favDraw()"), home.indexOf("function rowNow(n)"))
        assertTrue(fav.contains("a=el('a','tile plate'); a.href=e.u;") && fav.contains("add=el('button','tile plate')"))
        assertFalse(fav.contains("tabindex") || fav.contains("tabIndex=-1"))
    }

    // ---- Apps
    @Test fun theAppsPanelIsTheMaterialYouListWrittenInByTheAppNeverTypedIntoThePage() {
        assertTrue(home.contains("<div class=\"apgrid\" id=\"ap-grid\">{{apps}}</div>"))
        assertEquals("the page itself still links only to the seven meeting services", 7, Regex("href=\"https?://").findAll(home).count())
        val page = File("src/main/java/io/github/mackweb/browser/ui/HomePage.kt").readText()
        assertTrue(page.contains("withLogo.replace(\"{{apps}}\"") && page.contains("GoogleApps.html(GoogleApps.parse(asset(GoogleApps.INDEX), asset(GoogleApps.STYLE)))"))
        assertTrue(home.contains("var APPS=$('ap-grid').querySelectorAll('a.ap').length;"))
        assertTrue("search, as in the Material You panel", home.contains("id=\"ap-q\" type=\"search\" placeholder=\"Search apps\"") && home.contains("No app with that name."))
    }
    @Test fun bothPagesShowTheSameApps() {
        val assets = File("src/main/assets/material-you")
        val index = File(assets, "index.html").readText(); val style = File(assets, "my-mackdex.css").readText()
        val apps = GoogleApps.parse(index, style)
        val menu = index.substring(index.indexOf("id=\"iconContainer\""))
        assertEquals("every app of the Material You menu, in its order", Regex("""<a href="([^"]+)" class="icon-item">""").findAll(menu).map { it.groupValues[1] }.toList(), apps.map { it.url })
        assertEquals(36, apps.size); assertEquals(apps.size, apps.map { it.url }.toSet().size)
        assertTrue(apps.all { it.url.startsWith("https://") && it.name.isNotBlank() })
        // every app draws Google's bundled product icon; only Saved, for which Google serves none, keeps the menu's own drawing
        assertEquals(listOf("https://google.com/save/"), apps.filter { it.image.isEmpty() }.map { it.url })
        assertTrue(apps.single { it.image.isEmpty() }.icon.startsWith("<svg viewBox=\""))
        for (x in apps.filter { it.image.isNotEmpty() }) assertTrue(x.image, x.icon.isEmpty() && File(assets, x.image).isFile)
        val sources = File(assets, "images/gapps/SOURCES.json").readText()
        for (x in apps.filter { it.image.isNotEmpty() }) assertTrue(x.image, sources.contains("\"" + x.image.substringAfterLast('/') + "\""))
        assertTrue("only Google's own hosts", Regex(""""source": "([^"]+)\"""").findAll(sources).all { it.groupValues[1].startsWith("https://www.gstatic.com/") })
        val drawn = GoogleApps.html(apps) { "data:image/webp;base64,AA==" }
        assertFalse("nothing is fetched for an icon", Regex("""src="https?:""").containsMatchIn(drawn))
        assertEquals(35, Regex("""<img alt="" src="data:""").findAll(drawn).count())
        assertTrue("an icon that cannot be read leaves a letter", GoogleApps.html(apps).contains("<b>A</b>"))
        assertEquals("Account", apps.first().name); assertEquals("https://myaccount.google.com/", apps.first().url)
        assertEquals("the full name where the menu also keeps a cut-off one", "My Ad Center", apps.first { it.url.contains("myadcenter") }.name)
        assertFalse(apps.any { it.name.contains("...") || it.name.contains("<") })
        // the colours the Material You style sheet gives them
        assertEquals("#FF0000", apps.first { it.url == "https://www.youtube.com/" }.color); assertEquals("#EA4335", apps.first { it.url.contains("mail.google") }.color)
        assertEquals("#0F9D58", apps.first { it.url.endsWith("/spreadsheets/") }.color); assertEquals("#4285F4", apps.first { it.url == "https://google.com/" }.color)
        val html = GoogleApps.html(apps)
        assertEquals(36, Regex("""<a class="ap" href="https://[^"]+" style="--c:#[0-9A-Fa-f]{6}">""").findAll(html).count())
        assertFalse(Regex("""(?i)<script|javascript:|\son\w+=|<style|xlink|<image|<foreignObject|<a [^>]*target=""").containsMatchIn(html))
    }
    @Test fun anAppWhoseLinkOrDrawingIsNotPlainIsLeftOut() {
        fun menu(item: String) = "<div id=\"iconContainer\">$item</div>"
        fun item(href: String, svg: String, label: String = "Mail") = "<a href=\"$href\" class=\"icon-item\"><div class=\"menuicon\">$svg</div><div class=\"label short\">$label</div></a>"
        val good = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"40\" height=\"40\" viewBox=\"0 0 24 24\"><path fill=\"currentColor\" d=\"M2 2h20v20z\"/></svg>"
        assertEquals("<svg viewBox=\"0 0 24 24\" aria-hidden=\"true\"><path fill=\"currentColor\" d=\"M2 2h20v20z\"/></svg>", GoogleApps.parse(menu(item("https://mail.google.com/", good)), "").single().icon)
        for (href in listOf("http://mail.google.com/", "javascript:alert(1)", "https://mail.google.com/?x=<b>", "intent://x", "//evil.example/"))
            assertTrue(href, GoogleApps.parse(menu(item(href, good)), "").isEmpty())
        for (bad in listOf(
            good.replace("<path", "<script>alert(1)</script><path"), good.replace("<path", "<path onload=\"x()\""), good.replace("<path", "<image href=\"https://x.example/a.png\"/><path"),
            good.replace("fill=\"currentColor\"", "fill=\"url(https://x.example/a.svg#g)\""), good.replace("<path", "<a href=\"https://x.example\"><path").replace("</svg>", "</a></svg>"),
            good.replace("<path", "<path style=\"fill:red\""), good.replace("viewBox=\"0 0 24 24\"", "viewBox=\"0 0 24 24;x\""), good.replace("<path", "hello<path"),
        )) assertTrue(bad, GoogleApps.parse(menu(item("https://mail.google.com/", bad)), "").isEmpty())
        // a name is written as text
        val odd = GoogleApps.html(GoogleApps.parse(menu(item("https://mail.google.com/", good, "A &amp; B")), ""))
        assertTrue(odd.contains("<span class=\"an\">A &amp;amp; B</span>"))
        assertEquals("#123456", GoogleApps.parse(menu(item("https://mail.google.com/", good)), ".icon-item .menuicon { color: #4285F4; }\n.icon-item[href*=\"mail.google\"] .menuicon { color: #123456; }").single().color)
        assertTrue(GoogleApps.parse("<p>no menu here</p>", "").isEmpty())
    }
    // ---- the tablet layouts: one column on its side, clock hero upright, two columns only when chosen
    @Test fun theClockStyleIsStoredByTheBrowserAndPaintedFromTheFirstFrame() {
        assertTrue(controller.contains("message.startsWith(\"face:\") -> data.setClockStyle(profile, message.removePrefix(\"face:\"))"))
        assertTrue(controller.contains(".put(\"face\", data.clockStyle(profile))"))
        assertTrue(home.contains("radios('faces','data-v',st.face||'digital',function(v){ send('face:'+v) })"))
        for (s in StartLayout.CLOCK_STYLES) assertTrue(s, Regex("""var FACES=\{[^}]*\b$s:""").containsMatchIn(home))
        assertTrue("first paint", home.contains("seen.face=(n.start||{}).face||'digital'") && home.contains("setFace(c.face)"))
        assertTrue("the time stays as text for a screen reader", home.contains("<div id=\"ck-a\" aria-hidden=\"true\"></div>"))
    }

    @Test fun theTabletLayoutsNeverTouchAPhoneAndTwoColumnsIsAStoredChoice() {
        val controller = File("src/main/java/io/github/mackweb/browser/ui/NewTabController.kt").readText()
        assertTrue(controller.contains("message.startsWith(\"layout:\") -> data.setStartLayout(profile, message.removePrefix(\"layout:\"))"))
        assertTrue(controller.contains(".put(\"layout\", data.startLayout(profile))"))
        assertTrue(home.contains("radios('laysel','data-v',st.layout||'centred',function(v){ send('layout:'+v) })"))
        assertTrue(home.contains("Two columns applies when the tablet is on its side. Portrait and phone stay centred."))
        assertTrue("a phone and a short window get no tablet layout", home.contains("var l=f==='phone'||h<=480?'':f==='land'?'a':'b'"))
        assertTrue("on its side is one column, upright the clock hero, by the shape of the page", home.contains("(h>480?(w>h?'land':'tabp'):(w<1000?'tabp':'land'))"))
        // MackDex's TV or monitor (NT.big): the tablet / PC layout whatever the height, and never the short layout of a phone on its side
        assertTrue(home.contains("var big=!!(NT&&NT.big===true)&&w>=600;"))
        assertTrue(home.contains("if(big) f=w>h?'land':'tabp';")); assertTrue(home.contains("if(big) l=f==='land'?'a':'b';"))
        assertTrue("a phone on its side gets the short layout, a big screen never", home.contains("flag('data-sh',w>=600&&h<=400&&!big&&Math.min(screen.width,screen.height)<600)"))
        // every rule of the new layouts is keyed on data-lay, and two columns only while there are cards
        val block = home.substringAfter("the Start Page layouts of a tablet").substringBefore("a phone upright, clock hero").substringAfter("*/")
        assertFalse(block.contains("data-form"))
        assertTrue(Regex("""[^\n]*data-layout=two[^\n{]*\{""").findAll(block).filterNot { it.value.contains(":not([data-layout=two])") }.all { it.value.contains("[data-lay=a]") && it.value.contains(":has(#shelf .wg)") })
    }
    @Test fun thePhoneClockHeroIsKeptOnlyWhereItFits() {
        assertTrue(home.contains("function fitPhone(){ if(FORM!=='phone'||LH<=480){ R.removeAttribute('data-ph'); return }"))
        assertTrue("normal, then tighter, else the earlier phone layout", home.contains("var steps=['b','t'];") && home.contains("if(low<=$('cust').getBoundingClientRect().top) return }\n    R.removeAttribute('data-ph') }"))
        assertTrue("the long date in the hero, the short one only beside the logo", home.contains("&&!R.hasAttribute('data-ph'))?t[2]:t[1]"))
    }
    @Test fun cardsThatAreOnAreFullCardsAndWithEveryCardOffTheyAreTheSlimStatusLine() {
        assertTrue("a card that is on leaves the line, so with none on the line carries all three", listOf("if(!on.shields){", "if(!on.turbo&&t.mode){", "if(!on.share)").all { home.contains(it) })
        assertTrue(home.contains("L.hidden=n.hero===false||!segs.length"))
        assertTrue("no card, no card row", home.contains("#shelf:empty{display:none}"))
        assertTrue("one rule on every screen: the line is never hidden by a layout", !Regex("""data-(lay|ph)[^{}\n]*#line[^{}\n]*\{[^}]*display:none""").containsMatchIn(home))
    }
}
