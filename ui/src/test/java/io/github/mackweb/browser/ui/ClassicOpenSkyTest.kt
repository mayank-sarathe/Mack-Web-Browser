package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.ZoneOffset

/** The Classic Start Page, "Open Sky": presets, the widget shelf, the payload it is drawn from, and the things it must never claim. */
class ClassicOpenSkyTest {
    private val src = "src/main/java/io/github/mackweb/browser/ui/"
    private val home = File("src/main/res/raw/home.html").readText()
    private val controller = File(src + "NewTabController.kt").readText()
    private class Mem : HistoryStorage { var t = ""; override fun read() = t; override fun write(text: String) { t = text } }

    // ---- presets
    @Test fun thePageOffersTheThreePresetsAndOnlySendsTheChoice() {
        assertTrue(home.contains("['minimal','balanced','everything'].forEach(") && home.contains("send('preset:'+k)"))
        assertEquals(listOf("minimal", "balanced", "everything"), StartLayout.PRESETS.map { it.id })
        // what a preset changes is decided natively, in one place, and stored
        assertTrue(controller.contains("message.startsWith(\"preset:\") -> applyPreset(profile, message.removePrefix(\"preset:\"))"))
        assertTrue(controller.contains("data.setHead(profile, p.head); layout.startHero = p.line; layout.startProjects = p.proj"))
        assertTrue(controller.contains("data.setWidgets(profile, StartLayout.apply(p, data.widgets(profile)))"))
        assertTrue("\"Custom\" beside the heading after any later change", home.contains("$('pcap').textContent=st.preset==='custom'?_t('Custom'):''"))
        assertTrue(home.contains("$('tidy').onclick=function(){ send('preset:balanced') }") && home.contains("Getting busy. This many widgets covers most of the wallpaper."))
    }

    // ---- widgets
    @Test fun theShelfHasExactlyTheWidgetsTheEngineKnowsAndNothingIsASample() {
        val inPage = Regex("""var WDEF=\{(.*?)\};""", RegexOption.DOT_MATCHES_ALL).find(home)!!.groupValues[1]
        val names = Regex("""(\w+):\{name:""").findAll(inPage).map { it.groupValues[1] }.toList()
        assertEquals(StartLayout.WIDGETS, names)
        // To-Do is on the shelf now that the browser keeps the list (see ClassicTodoTest); no widget shows sample content
        assertTrue(names.contains("todo")); assertFalse(home.contains("sample", ignoreCase = true))
    }
    @Test fun widgetSwitchesAndOrderAreStoredNativelyAndValidated() {
        assertTrue(home.contains("send('widget:'+k+':'+(on[k]?'off':'on'))") && home.contains("send('widgets:order:'+o.join(','))"))
        assertTrue(controller.contains("it[0] in StartLayout.WIDGETS && (it[1] == \"on\" || it[1] == \"off\")"))
        assertTrue(controller.contains("message.startsWith(\"widgets:order:\") -> data.setWidgets(profile, StartLayout.reorder(data.widgets(profile)"))
        // reordering uses buttons (never drag only), and each is a real 48 dp control with a spoken name
        assertTrue(home.contains("_f('Move %1\$s earlier',d.name)") && home.contains("_f('Move %1\$s later',d.name)") && home.contains("s.setAttribute('role','switch')"))
    }
    @Test fun aWidgetTakesItsOwnSegmentOutOfTheStatusLineSoNoFactShowsTwice() {
        val line = home.substring(home.indexOf("function drawLine(n)"), home.indexOf("/* ---------- widget shelf ---------- */"))
        assertTrue(line.contains("if(!on.shields){") && line.contains("if(!on.turbo&&t.mode)") && line.contains("if(!on.share)"))
        assertTrue("with every segment taken, or the line switched off, the line is gone", line.contains("L.hidden=n.hero===false||!segs.length"))
        assertFalse("payload text goes in as text", line.contains("innerHTML"))
    }
    @Test fun everyChoiceOfThePageHasAStoredHandler() {
        for ((sent, handled) in listOf(
            "send('head:'+v)" to "message.startsWith(\"head:\") -> data.setHead(profile",
            "send('row:'+v)" to "message.startsWith(\"row:\") -> data.setRow(profile",
            "send('rowtab:'+k)" to "message.startsWith(\"rowtab:\") -> { data.setTab(profile",
            "'bg:wall:'+k" to "message.startsWith(\"bg:wall:\") -> data.setWall(profile",
            "'bg:image:use'" to "message == \"bg:image:use\"",
            "send('favorite:add:'+JSON.stringify(" to "message.startsWith(\"favorite:add:\") -> addFavorite(",
            "send('panel:open')" to "message == \"panel:open\"", "send('panel:closed')" to "message == \"panel:closed\"",
        )) { assertTrue(sent, home.contains(sent)); assertTrue(handled, controller.contains(handled)) }
        // "tab:" is the Material You bridge's "open in a new tab": the row's tab must never be sent under that name
        assertFalse(home.contains("send('tab:"))
        // the choices live in the per-profile store, next to the wallpaper, and are dropped with the profile
        val prefs = File("../engine/src/main/java/io/github/mackweb/browser/engine/NewTabPrefs.kt").readText()
        assertTrue(prefs.contains("\"wall\", \"tone\", \"clock\", \"head\", \"row\", \"tab\", \"widgets\", \"scroll\", \"below\", \"layout\", \"face\")"))
    }

    // ---- payload additions
    @Test fun thePayloadCarriesTheLayoutTheWallpaperToneTheFavoritesAndTheKeyboard() {
        for (k in listOf("o.put(\"start\", startJson(profile))", "o.put(\"kbd\", hardKeyboard())", "o.put(\"favorites\", JSONArray()", ".put(\"wall\", wall)", ".put(\"hasImage\", imageFile().exists())", ".put(\"pool\", tone?.pool ?: 0.0)"))
            assertTrue(k, controller.contains(k))
        assertTrue(controller.contains(".put(\"preset\", StartLayout.presetOf(data.head(profile), layout.startHero, layout.startProjects, w))"))
        // a profile that never chose a backdrop gets the default wallpaper for its theme; one that chose Clean keeps Clean
        assertTrue(controller.contains("if (data.backgroundChosen(profile)) data.background(profile) else NewTabBackground.WALL"))
        assertTrue(File(src + "BrowserComponent.kt").readText().contains("newTab.favorites = StoreBookmarkBackend { profileSession.store }"))
    }
    @Test fun perDayBarsComeFromRealTotalsAndTravelToBothPages() {
        var now = 1_766_620_800_000L   // 2025-12-25 UTC
        val h = ShieldsHistory(Mem(), { now }, ZoneOffset.UTC)
        repeat(4) { h.record("a.example") }; now += 86_400_000L; repeat(9) { h.record("b.example") }
        val p = PrivacyPayload.json(PrivacyStatsSnapshot.of(h, true), true, true)
        val days = p.getJSONArray("days")
        assertEquals(2, days.length())
        assertEquals("2025-12-25", days.getJSONObject(0).getString("d")); assertEquals("T", days.getJSONObject(0).getString("w")); assertEquals(4L, days.getJSONObject(0).getLong("n"))
        assertEquals("F", days.getJSONObject(1).getString("w")); assertEquals(9L, days.getJSONObject(1).getLong("n")); assertEquals(p.getLong("today"), days.getJSONObject(1).getLong("n"))
        // the same object reaches the Material You page untouched
        assertEquals(days.toString(), MyState.build(JSONObject().put("privacy", p), emptyList(), "", { null }, "missing").getJSONObject("privacy").getJSONArray("days").toString())
        assertEquals(0, PrivacyPayload.days(emptyList()).length())
    }

    // ---- honesty rules
    @Test fun withFewerThanTwoDaysNoBarIsDrawn() {
        assertTrue(home.contains("var d=p.days||[], box=$('days'), has=d.length>=2;") && home.contains("box.hidden=!has; if(!has) return;"))
        assertTrue(home.contains("days=(p.days||[]).length>=2?p.days:[]"))                       // the Shields widget follows the same rule
        assertFalse("no day totals are written into the page", Regex("""\[\s*\[?'[MTWFS]',\s*\d+""").containsMatchIn(home))
    }
    @Test fun screenSharingNeverClaimsReady() {
        assertFalse(Regex("\\bReady\\b").containsMatchIn(home)); assertFalse(home.contains("IPC ready"))
        assertTrue(home.contains("_t('Screen sharing'),'',' \\u00b7 '+_t('no app needed')") && home.contains("Screen sharing &#xB7; no app needed") && home.contains("el('div','pl',_t('No app needed'))"))
        // the MackDex row shows the helper's real state, worded natively (ChipStates), and its dialog is the shared one
        assertTrue(home.contains("$('helper-t').textContent=_t(c.mackdex.label||'MackDex')") && home.contains("$('helper').className='rw s-'+s") && home.contains("send('chip:mackdex')"))
        assertEquals("Get MackDex", ChipStates { HelperState.MISSING }.json().getJSONObject("mackdex").getString("label"))
    }
    @Test fun noNumberIsShownBeforeTheFirstStateAndNoneIsTypedIntoThePage() {
        assertTrue(home.contains(":root.boot #stage,:root.boot .corner{visibility:hidden}") && home.contains("R.classList.add('boot')") && home.contains("if(FIRST){ FIRST=false; R.classList.remove('boot')"))
        assertFalse(Regex("""<b[^>]*id="n-[a-z]+"[^>]*>[^<]""").containsMatchIn(home))
        assertTrue("hidden numbers become dots everywhere", Regex("vis\\?fmtN\\(p\\.today\\|\\|0\\):DOTS").findAll(home).count() >= 3)
    }
    @Test fun listContentIsNeverWrittenAsHtml() {
        // innerHTML appears once, in the helper that builds the page's own icons and wallpapers from strings written in this file
        assertEquals(1, Regex("innerHTML").findAll(home).count())
        assertTrue(home.contains("function art(str){ var t=document.createElement('template'); t.innerHTML=str; return t.content.firstChild }"))
        assertTrue("a favorite is only ever a web link", home.contains("FAVS.filter(function(e){ return e&&/^https?:\\/\\//i.test(e.u||'') })"))
    }

    // ---- state aware: redrawn only when what a part shows changed
    @Test fun aPushRedrawsOnlyWhatChangedAndKeepsTheFocus() {
        assertTrue(home.contains("function changed(k,v){ if(SIG[k]===v) return false; SIG[k]=v; return true }"))
        for (part in listOf("changed('fav',", "changed('line',", "changed('wall',", "changed('wlist',", "changed('days',", "changed('pj',", "changed('tseg',")) assertTrue(part, home.contains(part))
        assertTrue(home.contains("function keepFocus(fn)"))
        // the shelf keeps one node per widget and rebuilds a widget only when what that widget shows changed
        assertTrue(home.contains("var WN={};") && home.contains("if(!cur||cur.sig!==s){ w=wBuild(k,n,v);") && home.contains("if(sh.children[i]!==w) sh.insertBefore(w,sh.children[i]||null)"))
        assertTrue("coming back to the tab asks for fresh state", home.contains("document.addEventListener('visibilitychange',again)"))
    }

    // ---- panels: one at a time; Escape, outside tap, close button, Android Back
    @Test fun androidBackClosesAnOpenPanelFirst() {
        assertTrue(controller.contains("fun closePanel(tab: EngineTab?): Boolean") && controller.contains("JSONObject().put(\"type\", \"back\")"))
        assertTrue(File(src + "BrowserView.kt").readText().contains("if (c.newTab.closePanel(model.current)) return true"))
        assertTrue(home.contains("} else if (m.type === 'back') { closePanel();"))
        assertTrue(home.contains("if(openName!==n){ if(openName) closePanel(true); else opener=document.activeElement;"))   // opening one closes the other; focus returns to the opener
        assertEquals("every panel is a labelled dialog", 6, Regex("""<aside id="[a-z]+" (?:role="dialog" class="panel(?: ls)?"|class="panel(?: dlg| ls)?" role="dialog") aria-modal="true" aria-labelledby=""").findAll(home).count())
    }

    // ---- wallpapers and readability
    @Test fun fiveBuiltInWallpapersAreDrawnInThePageWithNoFilesNoNetworkAndNoBlur() {
        val inPage = Regex("""\n   (\w+):\{name:_t\('""").findAll(home.substring(home.indexOf("var WALLS={"), home.indexOf("var WALL_ORDER"))).map { it.groupValues[1] }.toList()
        assertEquals(StartLayout.WALLS.keys.toList(), inPage)
        assertFalse("blur filters are slow to paint in System WebView", home.contains("feGaussianBlur") || home.contains("backdrop-filter"))
        assertTrue(home.contains("var WALL_ORDER=['clean','gradient','dusk','ribbon','aurora','dawn','tide','image']"))
    }
    @Test fun aUsersPictureGetsALocalPoolMeasuredNativelyNeverAPageWideVeil() {
        assertTrue(home.contains("R.style.setProperty('--pool',img&&bg.pool>0?") && home.contains("#head::before{") && home.contains("var(--pool,transparent)"))
        assertTrue(controller.contains("val tone = if (ok) measure(imageFile()) else null") && controller.contains("WallpaperTone.measure(IntArray(px.size) { px[it] and 0xFFFFFF })"))
        assertTrue("the wordmark is white or ink by the picture's tone, not the theme", home.contains("R.classList.toggle('wl',tone==='l')") && home.contains(":root.wl{--onwall:#1c2030"))
    }

    // ---- search focus
    @Test fun theSearchBoxTakesTheCaretOnlyWithAHardwareKeyboardAndNeverStealsIt() {
        assertTrue(home.contains("else if(n.kbd&&document.hasFocus()&&(!document.activeElement||document.activeElement===document.body)) $('q').focus({preventScroll:true})"))
        assertFalse(Regex("""<input id="q"[^>]*autofocus""").containsMatchIn(home))
        assertTrue(controller.contains("configuration.keyboard != android.content.res.Configuration.KEYBOARD_NOKEYS"))
    }

    // ---- tab layout: offered only when the browser says it can be chosen here
    @Test fun theTabsBlockIsDrawnFromThePayloadAndHiddenWithoutIt() {
        assertTrue(home.contains("<div id=\"tabsblk\" hidden>") && home.contains("tabsDraw(n.tabs);"))
        assertTrue(home.contains("var ok=!!t&&typeof t==='object'&&t.available!==false&&typeof t.position==='string'; $('tabsblk').hidden=!ok; if(!ok) return;"))
        for (k in listOf("TOP", "SIDE_START", "SIDE_END", "EXPANDED", "COMPACT", "AUTO_HIDE")) assertTrue(k, home.contains("data-k=\"$k\""))
        for (m in listOf("fill('tabpos',t.position,'tabs:')", "fill('tabmode',t.mode,'tabmode:')", "send('tabhover:'+(t.hover?'off':'on'))", "send('tabwidth:reset')")) assertTrue(m, home.contains(m))
        assertTrue("the note is shown as text when present", home.contains("$('tabnote').hidden=!note; $('tabnote').textContent=note"))
    }

    // ---- favorites
    @Test fun favoritesShowRealIconsAndTheAddPathIsARealBookmark() {
        val fav = home.substring(home.indexOf("function favDraw()"), home.indexOf("function rowNow(n)"))
        assertTrue(fav.contains("im.src=ICONS[host]") && fav.contains("else ic.appendChild(I('globe'))"))   // the real icon, or a plain globe until it arrives
        assertFalse(fav.contains("toUpperCase")); assertFalse(fav.contains("innerHTML"))
        assertTrue(fav.contains("'No favorites yet'") && fav.contains("add.onclick=function(){ openPanel('fav') }"))
        assertTrue("every favorite the app sends, in one line that scrolls sideways", fav.contains("list=ok.slice(0,12)"))
        assertTrue(controller.contains("if (!UrlPolicy.isNavigable(url) || url == UrlPolicy.BLANK) { signals.toast(context.getString(R.string.not_web_address)); return }"))
        assertEquals("That does not look like a web address", StringResources.en("not_web_address"))
        assertTrue(controller.contains("if (store.has(url)) { signals.toast(context.getString(R.string.already_favorite)); return }"))
        assertEquals("Already in Favorites", StringResources.en("already_favorite"))
    }
}
