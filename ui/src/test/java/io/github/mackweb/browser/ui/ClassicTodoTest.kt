package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.HomePageTarget
import io.github.mackweb.browser.engine.KeyValue
import io.github.mackweb.browser.engine.NewTabPrefs
import io.github.mackweb.browser.engine.StartLayout
import io.github.mackweb.browser.engine.TodoList
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** To-Do on the Classic Start Page: the bridge that checks every wish, the page that only draws the browser's state, the tab title and the wallpaper default. */
class ClassicTodoTest {
    private val src = "src/main/java/io/github/mackweb/browser/ui/"
    private val home = File("src/main/res/raw/home.html").readText()
    private val controller = File(src + "NewTabController.kt").readText()
    private class Mem : KeyValue { val m = HashMap<String, String?>(); override fun get(key: String) = m[key]; override fun put(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value } }
    private fun bridge(kv: Mem = Mem()) = TodoBridge(NewTabPrefs(kv))
    private fun texts(b: TodoBridge, profile: String = "a") = b.json(profile, true).getJSONArray("items").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("text") } }
    private fun ids(b: TodoBridge, profile: String = "a") = b.json(profile, true).getJSONArray("items").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } }

    // ---- the bridge: every wish is checked natively
    @Test fun aWishFromThePageIsStoredAndComesBackAsState() {
        val kv = Mem(); val b = bridge(kv)
        assertTrue(b.handle("a", true, "todo:add:Renew the domain", 1000).changed); assertTrue(b.handle("a", true, "todo:add:Pay rent", 2000).changed)
        val j = b.json("a", true)
        assertTrue(j.getBoolean("available")); assertEquals(2, j.getInt("left")); assertEquals(100, j.getInt("max")); assertFalse(j.getBoolean("full")); assertEquals(0, j.getInt("undo"))
        assertEquals(listOf("Renew the domain", "Pay rent"), texts(b)); assertEquals(listOf("t1000", "t2000"), ids(b))
        assertTrue(b.handle("a", true, "todo:done:t1000:1").changed); assertEquals(1, b.json("a", true).getInt("left")); assertTrue(b.json("a", true).getJSONArray("items").getJSONObject(0).getBoolean("done"))
        assertTrue(b.handle("a", true, "todo:order:t2000,t1000").changed); assertEquals(listOf("t2000", "t1000"), ids(b))
        assertEquals("the list is the profile's own and survives a new bridge (it is stored)", listOf("Pay rent", "Renew the domain"), texts(TodoBridge(NewTabPrefs(kv))))
        assertTrue(texts(b, "b").isEmpty())
    }
    @Test fun hostileTextIsMadePlainAndCapped() {
        val b = bridge()
        b.handle("a", true, "todo:add:\u202E<script>alert(1)</script>\n\tnext\u0000line  ", 1)
        assertEquals(listOf("<script>alert(1)</script> nextline"), texts(b))
        b.handle("a", true, "todo:add:" + "x".repeat(100_000), 2); assertEquals(TodoList.MAX_TEXT, texts(b)[1].length)
        b.handle("a", true, "todo:edit:t1:  a\tb  "); assertEquals("a b", texts(b)[0])
        assertFalse("blank text adds nothing", b.handle("a", true, "todo:add: \n ").changed); assertEquals(2, texts(b).size)
    }
    @Test fun unknownIdsAndMalformedMessagesChangeNothing() {
        val b = bridge(); b.handle("a", true, "todo:add:one", 1)
        for (bad in listOf("todo:done:t999:1", "todo:del:t999", "todo:edit:t999:x", "todo:del:../../x", "todo:done:t1:maybe", "todo:order:t1,<img>", "todo:wipe", "todo:", "todo:del:t1:extra", "todo:clear:all"))
            assertFalse(bad, b.handle("a", true, bad).changed)
        assertEquals(listOf("one"), texts(b)); assertEquals(0, b.json("a", true).getInt("undo"))
    }
    @Test fun theCapIsHeldAndSaidClearly() {
        val b = bridge()
        repeat(TodoList.MAX_ITEMS) { assertNull(b.handle("a", true, "todo:add:task $it", 1).toast) }
        assertTrue(b.json("a", true).getBoolean("full"))
        val over = b.handle("a", true, "todo:add:one more")
        assertFalse(over.changed); assertEquals("The list is full (100 tasks). Complete or delete one to add more.", over.toast); assertEquals(TodoList.MAX_ITEMS, texts(b).size)
        assertTrue("the page says the same thing while the list is full", home.contains("_f('The list is full (%1\$s tasks). Complete or delete one to add more.',t.max||items.length)"))
    }
    @Test fun deleteAndClearCompletedOfferUndoUntilItIsUsedOrForgotten() {
        val b = bridge(); listOf("one", "two", "three").forEachIndexed { i, t -> b.handle("a", true, "todo:add:$t", i + 1L) }
        assertTrue(b.handle("a", true, "todo:del:t2").changed); assertEquals(1, b.json("a", true).getInt("undo")); assertEquals(listOf("one", "three"), texts(b))
        assertTrue("another change keeps the offer", b.handle("a", true, "todo:done:t1:1").changed); assertEquals(1, b.json("a", true).getInt("undo"))
        assertTrue(b.handle("a", true, "todo:undo").changed); assertEquals(listOf("one", "two", "three"), texts(b)); assertEquals(0, b.json("a", true).getInt("undo"))
        b.handle("a", true, "todo:done:t3:1"); assertTrue(b.handle("a", true, "todo:clear").changed); assertEquals(listOf("two"), texts(b)); assertEquals(2, b.json("a", true).getInt("undo"))
        assertTrue("forgetting the offer is a change the page must hear about", b.handle("a", true, "todo:forget").changed); assertEquals(0, b.json("a", true).getInt("undo"))
        assertFalse(b.handle("a", true, "todo:undo").changed); assertEquals(listOf("two"), texts(b))
        assertEquals("an Undo offer never crosses profiles", 0, b.also { it.handle("a", true, "todo:del:t2") }.json("b", true).getInt("undo"))
    }
    @Test fun aGuestSessionAndAPrivateTabKeepNoList() {
        val kv = Mem(); val b = bridge(kv)
        b.handle("a", true, "todo:add:mine", 1)
        // not allowed: nothing is read, nothing is written, whatever is asked
        for (m in listOf("todo:add:secret", "todo:del:t1", "todo:clear", "todo:done:t1:1", "todo:order:t1")) assertFalse(m, b.handle("a", false, m).changed)
        val j = b.json("a", false)
        assertFalse(j.getBoolean("available")); assertEquals(0, j.getJSONArray("items").length()); assertEquals(0, j.getInt("left")); assertEquals(0, j.getInt("undo"))
        assertFalse(b.handle(ProfileRepository.GUEST, false, "todo:add:guest task").changed); assertNull(kv.get("nt_todo_" + ProfileRepository.GUEST))
        assertEquals(listOf("mine"), texts(b))
        // the controller decides "allowed" from the session and the asking tab, for the state and for every message
        assertTrue(controller.contains("TodoList.allowed(guest = activeProfile() == ProfileRepository.GUEST, privateTab = tab?.isPrivate == true)"))
        assertTrue(controller.contains("val out = todo.handle(profile, todoAllowed(tab), message)"))
        assertTrue(controller.contains("o.put(TodoBridge.STATE_KEY, todo.json(profile, todoAllowed(tab)))"))
        assertTrue("the asking tab is passed, so a private tab is told it has no list", File(src + "BrowserTabListener.kt").readText().contains(".put(\"newtab\", newTab.json(tab))"))
        assertTrue(controller.contains("private fun push(tab: EngineTab) = tab.postToPage(PrefKeys.HOME_BRIDGE, json(tab).put(\"type\", \"newtab\").toString())"))
    }
    @Test fun aChangeReachesEveryOpenStartPage() {
        assertTrue(controller.contains("todo.owns(message) -> { todoMessage(tab, profile, message); return true }"))
        assertTrue(controller.contains("val others = if (out.changed) openTabs().filter { it !== tab && it.url == UrlPolicy.BLANK } else emptyList()"))
        assertTrue(controller.contains("JSONObject().put(\"type\", TodoBridge.STATE_KEY).put(TodoBridge.STATE_KEY, todo.json(profile, todoAllowed(t)))"))
        assertTrue(File(src + "BrowserComponent.kt").readText().contains("newTab.openTabs = { model.tabs }"))
        assertTrue(home.contains("} else if (m.type === 'todo') { if(NT&&m.todo){ NT.todo=m.todo; todoFill(NT); todoDraw(NT) }"))
        // the list goes with the profile when the profile is deleted
        assertTrue(File("../engine/src/main/java/io/github/mackweb/browser/engine/NewTabPrefs.kt").readText().contains("\"shortcut_tombs\", \"todo\", \"wall\""))
    }

    // ---- the page: drawn only from the browser's state, text never as HTML
    @Test fun thePageOnlySendsWishesAndDrawsTaskTextAsText() {
        // a new task goes with or without a deadline (addMsg picks the message), so the page no longer writes 'todo:add:'+val at the call
        assertTrue(home.contains("function addMsg(val,due){ return TodoDue.valid(due)?'todo:addat:'+due+'|'+val:'todo:add:'+val }") && home.contains("send(addMsg(val,QDUE))") && home.contains("send(addMsg(val,ADDDUE))"))
        for (sent in listOf("send('todo:done:'+nx.id+':1')", "send('todo:done:'+x.id+':'+(x.done?0:1))", "send('todo:edit:'+e.id+':'+val)", "send('todo:del:'+x.id)",
            "send('todo:order:'+o.join(','))", "send('todo:clear')", "send('todo:undo')", "send('todo:forget')")) assertTrue(sent, home.contains(sent))
        for (m in listOf("add", "edit", "done", "del", "order", "clear", "undo", "forget")) assertNotNull(m, TodoList.parse("todo:$m:" + mapOf("add" to "x", "edit" to "t1:x", "done" to "t1:1", "del" to "t1", "order" to "t1").getOrDefault(m, "")).let { it ?: TodoList.parse("todo:$m") })
        val part = home.substring(home.indexOf("/* ---------- To-Do: the profile's task list."), home.indexOf("/* ---------- wallpaper: Clean, Gradient"))
        assertFalse("task text never goes in as HTML", part.contains("innerHTML") || part.contains("art(") || part.contains("insertAdjacentHTML"))
        assertTrue(part.contains("el('button','tx',x.text)") && part.contains("tx.textContent=nx?nx.text:"))
        assertFalse("no list is kept in the page", part.contains("localStorage") || part.contains("sessionStorage"))
        assertFalse("no sample task anywhere", home.contains("Reply to the client") || home.contains("Renew the domain"))
    }
    @Test fun theWidgetIsOnTheShelfInCustomizeAndInEverything() {
        assertTrue("todo" in StartLayout.WIDGETS); assertTrue("todo" in StartLayout.preset("everything")!!.on)
        assertTrue(home.contains("todo:{name:_t('To-Do'),desc:_t('Your next task'),icon:'todo'}"))
        // no list (Guest, private): the widget is not shown and its switch is disabled and says why
        assertTrue(home.contains("(w.id!=='todo'||tdOk(n))") && home.contains("function tdOk(n){ return td(n).available===true }"))
        assertTrue(home.contains("na?_t('Not kept in Guest or private tabs'):d.desc") && home.contains("s.disabled=na;"))
        // it counts towards "Getting busy" like any other widget
        assertTrue(home.contains("\$('busy').hidden=cnt<=busyAt()"))
        // typing in the quick-add field is never interrupted: the widget is built once and then only filled in
        assertTrue(home.contains("else if(k==='todo') w=todoBuild();") && home.contains("todo:0};") && home.contains("function todoFill(n)"))
        assertTrue("a phone slot has no room for a field: the plate opens the list", home.contains("if(small()){ o.appendChild(el('span','grow')); o.appendChild(el('span','linkish',_t('Open list'))) }")
            && home.contains("function small(){ return FORM==='phone'||R.hasAttribute('data-sh') }"))   // a phone upright, and a phone on its side
    }
    @Test fun thePanelUsesTheSharedShellAndEveryControlHasAName() {
        assertTrue(home.contains("<aside id=\"todo\" class=\"panel ls\" role=\"dialog\" aria-modal=\"true\" aria-labelledby=\"h-todo\" aria-hidden=\"true\">"))
        assertTrue(home.contains("var PANELS={cust:'drawer',today:'today',proj:'pside',todo:'todo',apps:'apps',fav:'favadd'}"))
        assertTrue(home.contains("aria-label=\"Close To-Do\" data-close"))
        for (name in listOf("'Mark done: %1\$s'", "'Mark not done: %1\$s'", "_f('Edit: %1\$s',x.text)", "_f('Delete: %1\$s',x.text)", "_f('Move up: %1\$s',x.text)", "_f('Move down: %1\$s',x.text)", "_t('Save the task')", "_t('Cancel the edit')", "aria-label=\"Add a task\"", "_t('Edit the task')"))
            assertTrue(name, home.contains(name))
        // Enter adds and saves; Escape leaves an edit first and the panel second
        assertTrue(home.contains("if(e.key==='Enter'){ e.preventDefault(); tdSave() } else if(e.key==='Escape'){ e.preventDefault(); e.stopPropagation(); tdCancel() }"))
        assertTrue(home.contains("if(e.key==='Escape'&&openName==='todo'&&TDED){ e.preventDefault(); tdCancel(); return }"))
        assertTrue("an unfinished edit is dropped when the panel closes", home.contains("if(openName==='todo'){ TDED=null; TDSORT=false; if(NT) todoDraw(NT) }"))
        assertTrue("Undo is the browser's offer, shown from state", home.contains("var cnt=ok?(t.undo||0):0; \$('td-undo').hidden=!cnt;"))
        assertTrue("a calm empty state", home.contains("<b>Nothing to do</b>Add a task above. Your list is kept on this device, for this profile only."))
        assertTrue("the list is the profile's, shared by both Start Pages", home.contains("This list is the same on both Start Pages.") && !home.contains("keeps a separate one"))
        // optional fields of the shared list: a pin on each task, and how many tasks Clear completed would remove
        assertTrue(home.contains("send('todo:pin:'+x.id+':'+(x.pinned?0:1))") && home.contains("pn.setAttribute('aria-pressed',!!x.pinned)"))
        assertTrue("without the new fields the page works as before", home.contains("var pins=typeof t.clearable==='number'||items.some(function(x){ return typeof x.pinned==='boolean' }), cl=typeof t.clearable==='number'?t.clearable:done;") && home.contains("if(pins){ var pn=icBtn("))
        assertTrue(home.contains("${'$'}('td-clear').disabled=!cl;"))
        // Material You draws this same list now (SharedTodoTest): it keeps none of its own
        assertFalse(File("src/main/assets/material-you/scripts/todo-list.js").readText().contains("localStorage.setItem(\"todoList\", JSON.stringify(todoList));"))
        assertTrue("reduced motion is respected by the page's one rule", home.contains("@media (prefers-reduced-motion:reduce){*,*::before,*::after{transition:none!important;animation:none!important}"))
    }

    // ---- the tab title and icon
    @Test fun theClassicStartPageIsCalledNewTabEverywhere() {
        assertEquals("New Tab", HomePageTarget.TITLE)
        assertTrue(home.contains("<title>New Tab</title>"))
        assertTrue("the same title as the Material You page", File("src/main/assets/material-you/index.html").readText().contains("<title>New Tab</title>"))
        assertTrue(File("../engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/WebViewTab.kt").readText().contains("currentTitle = io.github.mackweb.browser.engine.HomePageTarget.TITLE"))
        val all = File("../").walkTopDown().onEnter { it.name !in setOf("build", ".git", ".gradle", ".claude", "node_modules", "rustlibs") }.filter { it.isFile && (it.extension == "kt" || it.extension == "html" || it.extension == "xml") && !it.path.contains("/test/") }
        assertEquals("the old title is gone from the code", emptyList<String>(), all.filter { it.readText().contains("\"Meetings home\"") || it.readText().contains("<title>Meetings home") }.map { it.name }.toList())
        val chips = File(src + "TabChips.kt").readText()
        assertTrue(chips.contains("else context.shownTitle(tab.title, tab.url)"))
        assertTrue(File(src + "Words.kt").readText().contains("url == UrlPolicy.BLANK && (title.isBlank() || title == HomePageTarget.TITLE) -> getString(R.string.new_tab_title)"))
        assertEquals(HomePageTarget.TITLE, StringResources.en("new_tab_title"))
        // the tab icon of the Start Page is the real logo in every tab list, never a drawn mark or a letter
        assertTrue(chips.contains("if (tab.url == UrlPolicy.BLANK) return ImageView(context).apply {\n            setImageResource(R.drawable.brand_logo_clear)"))
        assertFalse(chips.contains("\\u2726"))
    }

    // ---- the wallpaper default for someone upgrading
    @Test fun theWallpaperDefaultFollowsTheUpgradeRule() {
        assertTrue(controller.contains("val kind = if (data.backgroundChosen(profile)) data.background(profile) else NewTabBackground.WALL"))
        assertTrue(controller.contains(".put(\"auto\", !data.backgroundChosen(profile))"))
        val p = NewTabPrefs(Mem().also { it.put("nt_bg_up", "GRADIENT"); it.put("nt_grad_up", "0"); it.put("nt_bg_pick", "GRADIENT"); it.put("nt_grad_pick", "4"); it.put("nt_bg_clean", "CLEAN") })
        assertFalse(p.backgroundChosen("new")); assertFalse(p.backgroundChosen("up")); assertTrue(p.backgroundChosen("pick")); assertTrue(p.backgroundChosen("clean"))
        // every way the page can pick a backdrop goes through the stamping setter
        for (m in listOf("message == \"bg:clean\" -> data.setBackground(profile, NewTabBackground.CLEAN)", "data.setBackground(profile, NewTabBackground.GRADIENT) }", "message.startsWith(\"bg:wall:\") -> data.setWall(profile"))
            assertTrue(m, controller.contains(m))
    }
}
