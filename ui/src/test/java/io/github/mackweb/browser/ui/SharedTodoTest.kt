package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.KeyValue
import io.github.mackweb.browser.engine.NewTabPrefs
import io.github.mackweb.browser.engine.TodoImport
import io.github.mackweb.browser.engine.TodoList
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * Classic and Material You are two layouts of one user's data. The To-Do list is the browser's, one per profile: the Material You page
 * draws it and sends wishes over the same bridge as Classic, hands over the tasks it used to keep itself exactly once, and keeps no list.
 */
class SharedTodoTest {
    private val src = "src/main/java/io/github/mackweb/browser/ui/"
    private val my = "src/main/assets/material-you/"
    private val controller = File(src + "NewTabController.kt").readText()
    private val page = File(my + "scripts/todo-list.js").readText()
    private val shim = File(my + "scripts/my-shim.js").readText()
    private val layer = File(my + "scripts/my-mackdex.js").readText()
    private val css = File(my + "my-mackdex.css").readText()
    private val index = File(my + "index.html").readText()
    private class Mem : KeyValue { val m = HashMap<String, String?>(); override fun get(key: String) = m[key]; override fun put(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value } }
    private fun texts(b: TodoBridge, profile: String = "a") = b.json(profile, true).getJSONArray("items").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("text") } }
    private fun item(title: Any?, done: Any? = false, pinned: Any? = false, id: Any? = null) = JSONObject().put("title", title).put("done", done).put("pinned", pinned).also { if (id != null) it.put("id", id) }
    private fun import(vararg items: JSONObject, more: Boolean = false) = "todo:import:" + JSONObject().put("items", JSONArray(items.toList())).put("more", more)

    // ---- the hand-over, through the bridge
    @Test fun theOldPageListIsMergedOnceAndTheProfileIsMarked() {
        val kv = Mem(); val b = TodoBridge(NewTabPrefs(kv))
        b.handle("a", true, "todo:add:Pay rent", 1000)
        assertFalse(b.json("a", true).getBoolean("imported"))
        val out = b.handle("a", true, import(item("Buy milk &amp; eggs", pinned = true, id = "t1700000000001"), item("Pay rent"), item("&lt;b&gt;done&lt;/b&gt;", done = true)), 2_000_000_000_000)
        assertTrue(out.changed); assertNull(out.toast)
        val imp = out.imp!!
        assertTrue(imp.getBoolean("done")); assertEquals(2, imp.getInt("added")); assertEquals(1, imp.getInt("same")); assertEquals(0, imp.getInt("cut")); assertEquals(0, imp.getJSONArray("left").length())
        assertEquals(listOf("Pay rent", "Buy milk & eggs", "<b>done</b>"), texts(b))
        val j = b.json("a", true)
        assertTrue(j.getBoolean("imported")); assertTrue(j.getJSONArray("items").getJSONObject(1).getBoolean("pinned")); assertEquals(1, j.getInt("clearable"))
        assertEquals("1", kv.get("nt_todomy_a"))
        // once per profile: a later hand-over changes nothing, so a task deleted here can never come back from an old page copy
        b.handle("a", true, "todo:del:t1700000000001")
        val again = b.handle("a", true, import(item("Buy milk &amp; eggs"), item("Brand new")), 2_000_000_000_001)
        assertFalse(again.changed); assertTrue(again.imp!!.getBoolean("done")); assertEquals(0, again.imp!!.getInt("added")); assertEquals(listOf("Pay rent", "<b>done</b>"), texts(b))
        // another profile has its own list and its own mark
        assertFalse(b.json("b", true).getBoolean("imported")); assertTrue(texts(b, "b").isEmpty())
        assertTrue(b.handle("b", true, import(item("Other profile"))).imp!!.getBoolean("done")); assertEquals(listOf("Other profile"), texts(b, "b")); assertEquals(2, texts(b).size)
    }
    @Test fun aPageWithNothingToHandOverStillMarksTheProfile() {
        val b = TodoBridge(NewTabPrefs(Mem()))
        val out = b.handle("a", true, import())
        assertTrue("the mark is a change every open page must hear about", out.changed); assertTrue(out.imp!!.getBoolean("done")); assertTrue(b.json("a", true).getBoolean("imported")); assertTrue(texts(b).isEmpty())
    }
    @Test fun atTheCapWhatFitsIsTakenTheRestIsNamedAndTheMoveStaysOpen() {
        val kv = Mem(); val b = TodoBridge(NewTabPrefs(kv))
        repeat(TodoList.MAX_ITEMS - 1) { b.handle("a", true, "todo:add:have $it", it + 1L) }
        val out = b.handle("a", true, import(item("first"), item("second"), item("have 3"), item("third")), 5000)
        val imp = out.imp!!
        assertFalse(imp.getBoolean("done")); assertEquals(1, imp.getInt("added")); assertEquals(1, imp.getInt("same")); assertEquals("[1,3]", imp.getJSONArray("left").toString())
        assertEquals(TodoList.MAX_ITEMS, texts(b).size); assertTrue(b.json("a", true).getBoolean("full")); assertFalse(b.json("a", true).getBoolean("imported")); assertNull(kv.get("nt_todomy_a"))
        // room appears; the page asks again with what it kept, and only then is the profile marked
        b.handle("a", true, "todo:done:t1:1"); b.handle("a", true, "todo:done:t2:1"); b.handle("a", true, "todo:clear")
        val rest = b.handle("a", true, import(item("second"), item("third")), 6000)
        assertTrue(rest.imp!!.getBoolean("done")); assertEquals(2, rest.imp!!.getInt("added")); assertTrue(texts(b).containsAll(listOf("first", "second", "third"))); assertTrue(b.json("a", true).getBoolean("imported"))
        // "more": the page says it has tasks it did not send, so the move stays open even when everything sent fitted
        val c = TodoBridge(NewTabPrefs(Mem()))
        assertFalse(c.handle("a", true, import(item("one"), more = true)).imp!!.getBoolean("done")); assertFalse(c.json("a", true).getBoolean("imported"))
        // a shortened title is counted, never silent
        assertEquals(1, c.handle("a", true, import(item("x".repeat(500)))).imp!!.getInt("cut"))
    }
    @Test fun everythingInTheHandOverIsUntrusted() {
        val kv = Mem(); val b = TodoBridge(NewTabPrefs(kv)); b.handle("a", true, "todo:add:mine", 1)
        // not JSON, the wrong shape, far too large: nothing changes, nothing is marked, and there is no import answer
        for (bad in listOf("todo:import:", "todo:import:{", "todo:import:[]", "todo:import:{\"items\":\"x\"}", "todo:import:{\"more\":false}", "todo:import:" + "x".repeat(TodoBridge.IMPORT_MAX_CHARS + 1),
            "todo:import:{\"items\":[" + "{\"title\":\"" + "y".repeat(3000) + "\"},".repeat(1) + "{}],\"pad\":\"" + "z".repeat(TodoBridge.IMPORT_MAX_CHARS) + "\"}")) {
            val out = b.handle("a", true, bad); assertFalse(bad.take(40), out.changed); assertNull(out.imp)
        }
        assertEquals(listOf("mine"), texts(b)); assertFalse(b.json("a", true).getBoolean("imported"))
        // wrong types inside: numbers, nulls, nested objects and arrays become nothing or plain text, ids are never trusted
        val odd = JSONArray().put(item(42)).put(item(JSONObject.NULL)).put(JSONObject()).put("just a string").put(JSONArray()).put(item(JSONObject().put("x", 1)))
            .put(item("ok", done = "true", pinned = 1, id = "<img src=x>")).put(item("with tab\tand\nbreak", id = "t1")).put(item("\u202Eevil", id = "t1".repeat(40)))
        val out = b.handle("a", true, "todo:import:" + JSONObject().put("items", odd).put("more", "no"), 9000)
        assertEquals(listOf("mine", "ok", "with tab and break", "evil"), texts(b))
        assertEquals("a wrong type counts as no text at all", 6, out.imp!!.getInt("empty")); assertTrue("\"no\" is not true", out.imp!!.getBoolean("done"))
        val items = b.json("a", true).getJSONArray("items")
        for (i in 0 until items.length()) { val o = items.getJSONObject(i); assertTrue(TodoList.validId(o.getString("id"))); assertFalse("only a real true ticks or pins", i > 0 && (o.getBoolean("done") || o.getBoolean("pinned"))) }
        assertEquals("the stored form is intact", texts(b), TodoList.decode(kv.get("nt_todo_a")).map { it.text })
        // more than one batch is never read
        val c = TodoBridge(NewTabPrefs(Mem()))
        val big = c.handle("a", true, import(*Array(TodoImport.MAX_BATCH + 50) { item("same text") }))
        assertEquals(1, texts(c).size); assertFalse("the page had more than was read", big.imp!!.getBoolean("done"))
    }
    @Test fun aGuestSessionAndAPrivateTabHandOverNothingAndAreToldNothing() {
        val kv = Mem(); val b = TodoBridge(NewTabPrefs(kv))
        val out = b.handle("a", false, import(item("secret")))
        assertFalse(out.changed); assertNull("no answer: the page leaves its storage alone", out.imp); assertTrue(kv.m.isEmpty())
        assertFalse(b.handle(ProfileRepository.GUEST, false, import(item("guest"))).changed); assertFalse(b.handle("a", false, "todo:pin:t1:1").changed)
        val j = b.json("a", false)
        assertFalse(j.getBoolean("available")); assertFalse(j.getBoolean("imported")); assertEquals(0, j.getInt("clearable")); assertEquals(0, j.getJSONArray("items").length())
        // the mark of a normal profile is not shown to a private tab of it either
        b.handle("a", true, import()); assertTrue(b.json("a", true).getBoolean("imported")); assertFalse(b.json("a", false).getBoolean("imported"))
    }
    @Test fun wishesFromTheMaterialYouPageAreCheckedLikeClassics() {
        val b = TodoBridge(NewTabPrefs(Mem())); b.handle("a", true, "todo:add:one", 1); b.handle("a", true, "todo:add:two", 2)
        for (bad in listOf("todo:pin:t9:1", "todo:pin:t1", "todo:pin:t1:2", "todo:pin:<x>:1", "todo:pin:t1:1:1", "todo:edit:t9:x", "todo:done:../t1:1", "todo:del:t1,t2", "todo:order:t1;t2", "todo:import"))
            assertFalse(bad, b.handle("a", true, bad).changed)
        assertTrue(b.handle("a", true, "todo:pin:t1:1").changed); assertFalse("already pinned", b.handle("a", true, "todo:pin:t1:1").changed)
        b.handle("a", true, "todo:edit:t1:" + "é".repeat(5000)); assertEquals(TodoList.MAX_TEXT, texts(b)[0].length)
        b.handle("a", true, "todo:done:t1:1"); b.handle("a", true, "todo:done:t2:1")
        assertEquals("Clear completed leaves the pinned task", 1, b.json("a", true).getInt("clearable"))
        assertTrue(b.handle("a", true, "todo:clear").changed); assertEquals(1, texts(b).size); assertEquals(1, b.json("a", true).getInt("undo"))
        assertTrue(b.handle("a", true, "todo:pin:t1:0").changed); assertEquals(1, b.json("a", true).getInt("clearable"))
    }
    @Test fun theStateKeepsEveryFieldClassicReadsAndOnlyAddsOptionalOnes() {
        val b = TodoBridge(NewTabPrefs(Mem())); b.handle("a", true, "todo:add:one", 1)
        val j = b.json("a", true)
        assertEquals(setOf("available", "items", "left", "max", "full", "undo", "clearable", "imported"), j.keys().asSequence().toSet())
        assertEquals(setOf("id", "text", "done", "pinned"), j.getJSONArray("items").getJSONObject(0).keys().asSequence().toSet())
        // the Classic page is not changed by this work: the messages it sends and the fields it reads are still the bridge's
        for (m in listOf("add:x", "edit:t1:x", "done:t1:1", "del:t1", "order:t1", "clear", "undo", "forget")) assertNotNull(m, TodoList.parse("todo:$m"))
    }

    // ---- one list reaches both kinds of Start Page, live
    @Test fun aChangeIsSentToEveryOpenStartPageOfEitherLayout() {
        // the browser: the asking page always gets an answer, every other open Start Page (Classic or Material You: both are the blank address) gets the new list
        assertTrue(controller.contains("val others = if (out.changed) openTabs().filter { it !== tab && it.url == UrlPolicy.BLANK } else emptyList()"))
        assertTrue(controller.contains("(others + tab).forEach { t -> t.postToPage(PrefKeys.HOME_BRIDGE, JSONObject().put(\"type\", TodoBridge.STATE_KEY).put(TodoBridge.STATE_KEY, todo.json(profile, todoAllowed(t)))"))
        assertTrue("the import answer goes only to the page that asked", controller.contains(".also { o -> if (t === tab) out.imp?.let { o.put(\"imp\", it) } }.toString()) }"))
        // the Material You page's own state carries the same list, decided per tab (a private tab is told it has none)
        assertTrue(controller.contains(".put(TodoBridge.STATE_KEY, todo.json(activeProfile(), todoAllowed(tab))).toString())"))
        assertTrue(controller.contains("override fun pushMy(tab: EngineTab) = tab.postToPage(PrefKeys.HOME_BRIDGE, myState().also"))
        // the page's bridge passes the message on, and the To-Do script draws from all three carriers
        assertTrue(shim.contains("m.type === \"dl\" || m.type === \"todo\") { listeners.forEach("))
        assertTrue(page.contains("if (m.type === \"todo\") apply(m.todo, m.imp);"))
        assertTrue(page.contains("else if ((m.type === \"my\" || m.type === \"newtab\") && m.todo) apply(m.todo);"))
        assertTrue("an unchanged state redraws nothing (the page asks every few seconds)", page.contains("if (sig === drawn) return; drawn = sig;"))
        assertTrue("an open edit is never redrawn away", page.contains("if (editing && T.items.some(function (x) { return x.id === editing; })) return;"))
    }

    // ---- the Material You page keeps no list of its own
    @Test fun thePageOnlyDrawsTheBrowsersStateAndSendsWishes() {
        for (sent in listOf("send(\"todo:add:\" + text)", "wish(\"edit\", x.id, text)", "wish(\"done\", x.id, x.done ? 0 : 1)", "wish(\"pin\", x.id, x.pinned ? 0 : 1)", "wish(\"del\", x.id)",
            "send(\"todo:order:\" + T.items.map(function (y) { return y.id; }).join(\",\"))", "send(\"todo:clear\")", "send(\"todo:undo\")", "send(\"todo:forget\")", "send(\"todo:import:\" + JSON.stringify({")) assertTrue(sent, page.contains(sent))
        assertTrue("a wish names only an id the browser handed out", page.contains("function wish(verb, id, rest) { if (T && T.available && ID.test(id) && find(id)) send(\"todo:\" + verb + \":\" + id"))
        assertTrue(page.contains("var ID = /^t[0-9]{1,15}\$/;"))
        // nothing of the old self-kept list is left: no list variable, no save, no load from storage, no daily clear
        for (gone in listOf("SaveToDoData", "ShowToDoList", "todoLastUpdateDate", "localStorage.setItem(\"todoList\"", "let todoList", "toLocaleDateString", "sanitizeInput"))
            assertFalse(gone, page.contains(gone))
        // the only storage the script touches is the old list on its way out: read once, a backup kept, what did not fit left for later
        val writes = Regex("localStorage\\.(setItem|removeItem)\\(([^,)]*)").findAll(page).map { it.groupValues[1] + " " + it.groupValues[2] }.toList()
        assertEquals(listOf("setItem BACKUP", "setItem LEGACY", "removeItem LEGACY"), writes)
        assertEquals(listOf("LEGACY", "BACKUP", "BACKUP"), Regex("localStorage\\.getItem\\(([^)]*)\\)").findAll(page).map { it.groupValues[1] }.toList())
        assertTrue("no backup, no change", page.contains("if (!keepBackup(raw)) return;"))
        assertTrue("the list drawn is never read from storage", page.contains("var T = null;") && !page.contains("T = JSON.parse"))
        // task text goes in as text
        val draw = page.substring(page.indexOf("// ---- drawing"), page.indexOf("// ---- wishes out"))
        assertFalse(draw.contains("innerHTML") || draw.contains("insertAdjacentHTML") || draw.contains("outerHTML")); assertFalse(page.contains("innerHTML"))
        assertTrue(draw.contains("li.appendChild(document.createTextNode(x.text));"))
    }
    @Test fun theHandOverIsAskedOnlyWhenTheBrowserSaysThisTabHasAListAndCannotLoop() {
        assertTrue(page.contains("if (!T || !T.available || asked) return;"))
        assertTrue("a finished profile: an old copy is only put aside", page.contains("if (T.imported) { settle(L.raw, []); return; }"))
        assertTrue(page.contains("if (waiting && T.full) return;") && page.contains("if (rounds >= MAX_ROUNDS) return;"))
        assertTrue("positions come back as numbers and are checked", page.contains("if (typeof i === \"number\" && i >= 0 && i < MAX_BATCH) keep[i] = true;"))
        assertTrue(page.contains("MAX_BATCH = 150, MAX_RAW = 2000")); assertEquals(150, TodoImport.MAX_BATCH); assertEquals(2000, TodoImport.MAX_RAW)
        assertTrue("the browser reads at least what the page may send", TodoBridge.IMPORT_MAX_CHARS >= TodoImport.MAX_BATCH * (TodoImport.MAX_RAW + 200))
    }
    @Test fun noListMeansNoButtonOnMaterialYouToo() {
        assertTrue(layer.contains("if (id === \"todo\" && window.mdxTodo && window.mdxTodo.available === false) return false;"))
        assertTrue(layer.contains("document.addEventListener(\"mdx:todo\", function () { syncCorners(); });") && page.contains("document.dispatchEvent(new CustomEvent(\"mdx:todo\"))"))
        assertTrue("the count is the browser's", layer.contains("function todoCount() { return window.mdxTodo ? window.mdxTodo.left || 0 : 0; }"))
        assertTrue(page.contains("To-Do is not kept in a Guest session or a private tab."))
        assertTrue(page.contains("_f(\"The list is full (%1\$s tasks). Complete or delete one to add more.\", T.max)")); assertEquals("The list is full (100 tasks). Complete or delete one to add more.", TodoList.FULL_MESSAGE)
    }
    @Test fun thePanelHasNamesForEveryControl() {
        for (name in listOf("_f(\"Edit: %1\$s\", x.text)", "_f(\"Delete: %1\$s\", x.text)", "\"Pin: %1\$s\"", "\"Unpin: %1\$s\"", "_f(\"Move up: %1\$s\", x.text)", "_f(\"Move down: %1\$s\", x.text)", "_t(\"Edit the task\")", "button(\"todoUndo\", _t(\"Undo\"))", "button(\"todoSort\", _t(\"Reorder\"))", "button(\"todoClear\", _t(\"Clear completed\"))"))
            assertTrue(name, page.contains(name))
        assertTrue(page.contains("s.setAttribute(\"role\", \"button\"); s.setAttribute(\"tabindex\", \"0\"); s.setAttribute(\"aria-label\", label);"))
        for (rule in listOf("#mdxPanel #todoFoot {", "#mdxPanel #todoFoot button { min-height: 48px;", "#mdxPanel #todoNote {", "#mdxPanel #todoEmpty {", "#mdxPanel #todoullist li .todoupbtn { right: 46px; }")) assertTrue(rule, css.contains(rule))
    }

    // ---- shortcuts: the page's copy never replaces the browser's list before it has seen it
    @Test fun aStalePageCopyOfTheShortcutsIsNeverPushedFirst() {
        assertTrue(layer.contains("if (!sc.synced) return;   // never before the browser's list has been seen"))
        assertTrue(layer.contains("function syncShortcuts(list) {\n        if (!list) return;\n        sc.synced = true;"))
    }

    // ---- the corner buttons float: nothing can scroll them away, in any form
    @Test fun theCornerButtonsAreAFixedLayerOutsideTheOnlyScrollingElement() {
        val main = index.substring(index.indexOf("<main id=\"mdxCanvas\">"), index.indexOf("</main>"))
        assertFalse("the buttons are not inside the canvas", main.contains("mdxCorners"))
        assertTrue(index.indexOf("<nav id=\"mdxCorners\"") > index.indexOf("</main>") && index.indexOf("<nav id=\"mdxCorners\"") < index.indexOf("<div id=\"mdxScrim\""))
        assertTrue(css.contains("#mdxCorners { position: fixed; inset: 0; pointer-events: none;"))
        assertTrue(css.contains(".mdx-cb { position: absolute; z-index: 3; pointer-events: auto;"))
        assertTrue("the page itself never scrolls; only the canvas can", css.contains("html, body { overflow: hidden; }") && css.contains("#mdxCanvas { position: fixed; inset: 0; overflow: hidden auto;"))
        // phone: the row sits under the canvas, which ends above it, so a short screen or the keyboard scrolls the content and never the buttons
        assertTrue(css.contains("html.mdx-phone #mdxCorners { inset: auto 16px 10px 16px; display: grid;"))
        assertTrue(css.contains("box-sizing: border-box; bottom: var(--mdx-nav, 89px); }"))
        assertTrue(layer.contains("var want = (nav.offsetHeight ? nav.offsetHeight + 22 : 89) + \"px\";") && layer.contains("new ResizeObserver(navRoom).observe(navEl);"))
        assertTrue("the form is decided from the whole page, not the shortened canvas", layer.contains("var f = formOf(W, root.clientHeight || H);"))
        // the layer shares the canvas's button reset and focus ring, and rests while a panel is open
        assertTrue(css.contains(":where(#mdxCanvas, #mdxPanel, #mdxCorners) button {") && css.contains("#mdxCorners :focus-visible {"))
        assertTrue(layer.contains("if (nv) nv.inert = true;") && layer.contains("if (nv2) nv2.inert = false;"))
    }
}
