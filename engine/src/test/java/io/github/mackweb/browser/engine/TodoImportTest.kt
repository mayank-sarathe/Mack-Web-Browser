package io.github.mackweb.browser.engine

import io.github.mackweb.browser.engine.TodoImport.Legacy
import io.github.mackweb.browser.engine.TodoList.Item
import org.junit.Assert.*
import org.junit.Test

/** The one list both Start Pages share: pins, and the one-time move of the tasks the Material You page used to keep itself. */
class TodoImportTest {
    private class Mem : KeyValue { val m = HashMap<String, String?>(); override fun get(key: String) = m[key]; override fun put(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value } }
    private fun old(title: String, done: Boolean = false, pinned: Boolean = false, id: String? = null) = Legacy(id, title, done, pinned)

    // ---- the move: merge, never drop, never double
    @Test fun theOldTasksAreAddedAndTheListTheBrowserHasIsLeftAsItIs() {
        val have = listOf(Item("t1", "Pay rent", false, 1), Item("t2", "Call mum", true, 2))
        val r = TodoImport.merge(have, listOf(old("Buy milk", id = "t1700000000001"), old("Old and done", done = true, id = "t1700000000002"), old("Kept", pinned = true, id = "t1700000000003")), now = 1_800_000_000_000)
        // open tasks go after the last open one, completed ones at the end: the places a typed task would take
        assertEquals(listOf("Pay rent", "Buy milk", "Kept", "Call mum", "Old and done"), r.list.map { it.text })
        assertEquals(have[0], r.list[0]); assertEquals(have[1], r.list[3])
        assertEquals(3, r.added); assertEquals(0, r.same); assertTrue(r.left.isEmpty()); assertTrue(r.changed)
        assertTrue(r.list[2].pinned); assertTrue(r.list[4].done); assertFalse(r.list[1].done)
        // a well-formed id that is free is kept, and its time is the task's age
        assertEquals("t1700000000001", r.list[1].id); assertEquals(1_700_000_000_001, r.list[1].created)
    }
    @Test fun aTaskTheListAlreadyHasIsNotAddedTwice() {
        val have = listOf(Item("t1", "Buy milk", true, 1))
        val r = TodoImport.merge(have, listOf(old("  Buy   milk "), old("Buy milk"), old("buy milk"), old("New one"), old("New one")), 50)
        assertEquals(listOf("buy milk", "New one", "Buy milk"), r.list.map { it.text })
        assertEquals(2, r.added); assertEquals(3, r.same)
        assertTrue("done stays as the browser has it: its list is the newer one", r.list.last().done)
        // nothing new at all: nothing changes
        val again = TodoImport.merge(r.list, listOf(old("Buy milk"), old("New one")), 60)
        assertFalse(again.changed); assertEquals(r.list, again.list)
    }
    @Test fun aPinIsCarriedOverToATaskTheListAlreadyHas() {
        val r = TodoImport.merge(listOf(Item("t1", "Water plants", false, 1)), listOf(old("Water plants", pinned = true)), 5)
        assertEquals(0, r.added); assertTrue(r.changed); assertTrue(r.list.single().pinned)
    }

    // ---- text, not markup
    @Test fun oneLevelOfTheOldPagesEscapingIsUndone() {
        assertEquals("Tom & Jerry", TodoImport.unescape("Tom &amp; Jerry"))
        assertEquals("<b>bold</b> a > b", TodoImport.unescape("&lt;b&gt;bold&lt;/b&gt; a &gt; b"))
        assertEquals("exactly one level: the user typed &lt;", "&lt;", TodoImport.unescape("&amp;lt;"))
        assertEquals("a b \"q\" it's", TodoImport.unescape("a&nbsp;b &quot;q&quot; it&#39;s"))
        assertEquals("unknown entities and bare ampersands stay as typed", "R&D &copy; &#128512; &", TodoImport.unescape("R&D &copy; &#128512; &"))
        val r = TodoImport.merge(emptyList(), listOf(old("&lt;img src=x onerror=alert(1)&gt; &amp; more"), old("<script>alert(1)</script>\u202E\n next")), 5)
        // markup is only ever text here; the pages draw it as text (SharedTodoTest checks the page)
        assertEquals(listOf("<img src=x onerror=alert(1)> & more", "<script>alert(1)</script> next"), r.list.map { it.text })
    }
    @Test fun emptyAndHostileEntriesNeverBreakTheList() {
        val r = TodoImport.merge(emptyList(), listOf(old(""), old(" \n\t "), old("&nbsp;"), old("ok", id = "../../etc"), old("two", id = "t1"), old("three", id = "t1"), old("four", id = "t99999999999999999999")), 7)
        assertEquals(3, r.empty); assertEquals(listOf("ok", "two", "three", "four"), r.list.map { it.text })
        assertTrue("every id is the browser's own shape", r.list.all { TodoList.validId(it.id) }); assertEquals(4, r.list.map { it.id }.toSet().size)
        assertEquals("a taken id gets a fresh one", "t1", r.list[1].id); assertNotEquals("t1", r.list[2].id)
        assertEquals("an id from the future does not date the task", 7L, TodoImport.merge(emptyList(), listOf(old("x", id = "t9999999999999")), 7).list.single().created)
        assertEquals(r.list, TodoList.decode(TodoList.encode(r.list)).map { it.copy(pinned = false) })
    }

    // ---- the cap: held, and nothing lost without saying so
    @Test fun aFullListTakesWhatFitsAndNamesTheRest() {
        val have = (1..98).map { Item("t$it", "have $it", false, it.toLong()) }
        val r = TodoImport.merge(have, listOf(old("a"), old("have 5"), old("b"), old("c"), old("d"), old("have 6")), 1000)
        assertEquals(TodoList.MAX_ITEMS, r.list.size); assertEquals(2, r.added); assertEquals(2, r.same)
        assertEquals("the positions that did not fit, so the page keeps exactly those", listOf(3, 4), r.left)
        assertEquals(listOf("a", "b"), r.list.takeLast(2).map { it.text })
        // room appeared: the rest goes in on the next ask
        val later = TodoImport.merge(r.list.drop(3), listOf(old("c"), old("d")), 2000)
        assertEquals(2, later.added); assertTrue(later.left.isEmpty()); assertEquals(99, later.list.size)
    }
    @Test fun aTitleOverTheLimitIsShortenedAndCounted() {
        val long = "word ".repeat(100)   // 499 characters
        val r = TodoImport.merge(emptyList(), listOf(old(long), old("x".repeat(TodoList.MAX_TEXT)), old("short"), old("y".repeat(TodoImport.MAX_RAW + 1))), 5)
        assertEquals(4, r.added); assertEquals(2, r.cut)
        assertTrue(r.list.all { it.text.length <= TodoList.MAX_TEXT }); assertEquals(TodoList.MAX_TEXT, r.list[1].text.length)
        assertFalse("exactly at the limit is not a cut", TodoImport.text("x".repeat(TodoList.MAX_TEXT)).second)
        assertFalse("stripped control characters are not a cut", TodoImport.text("a" + "\u0000".repeat(500) + "b").second)
    }
    @Test fun oneMessageCarriesABoundedBatchAndTheRestIsLeft() {
        val many = (1..TodoImport.MAX_BATCH + 20).map { old("task $it") }
        val r = TodoImport.merge(emptyList(), many, 5)
        assertEquals(TodoList.MAX_ITEMS, r.list.size); assertEquals(TodoImport.MAX_BATCH + 20 - TodoList.MAX_ITEMS, r.left.size)
        assertEquals((TodoList.MAX_ITEMS until TodoImport.MAX_BATCH + 20).toList(), r.left)
    }

    // ---- pins: carried by the store, kept by Clear completed, invisible to a build that does not know them
    @Test fun pinsAreStoredBesideTheListAndTheListKeepsItsOldForm() {
        val kv = Mem(); val prefs = NewTabPrefs(kv)
        val list = listOf(Item("t1", "one", false, 1, pinned = true), Item("t2", "two", true, 2), Item("t3", "three", true, 3, pinned = true))
        prefs.setTodo("a", list)
        assertEquals(list, prefs.todo("a"))
        assertEquals("the stored list is exactly what earlier builds wrote and read", "t1\t0\t1\tone\nt2\t1\t2\ttwo\nt3\t1\t3\tthree", kv.get("nt_todo_a"))
        assertEquals("t1,t3", kv.get("nt_todopins_a"))
        assertEquals(listOf("one", "two", "three"), TodoList.decode(kv.get("nt_todo_a")).map { it.text })
        prefs.setTodo("a", list.map { it.copy(pinned = false) }); assertNull(kv.get("nt_todopins_a"))
        // a damaged or hostile pins value pins nothing it should not
        kv.put("nt_todopins_a", "t2,<x>,../t1,t77,"); assertEquals(listOf(false, true, false), prefs.todo("a").map { it.pinned })
        // per profile, and gone with the profile
        prefs.setTodo("b", list); prefs.setTodoImported("b"); assertTrue(prefs.todoImported("b")); assertFalse(prefs.todoImported("a"))
        prefs.forget("b"); assertTrue(prefs.todo("b").isEmpty()); assertFalse(prefs.todoImported("b")); assertTrue(kv.m.keys.none { it.endsWith("_b") })
    }
    @Test fun pinIsAWishLikeAnyOtherAndClearCompletedKeepsAPinnedTask() {
        assertEquals(TodoList.Pin("t12", true), TodoList.parse("todo:pin:t12:1")); assertEquals(TodoList.Pin("t12", false), TodoList.parse("todo:pin:t12:0"))
        for (bad in listOf("todo:pin:t12", "todo:pin:t12:yes", "todo:pin:x:1", "todo:pin:t12:1:1", "todo:pin::1")) assertNull(bad, TodoList.parse(bad))
        var l = listOf(Item("t1", "one", true, 1), Item("t2", "two", true, 2), Item("t3", "three", false, 3))
        assertFalse(TodoList.apply(l, TodoList.Pin("t9", true), 5).changed)
        l = TodoList.apply(l, TodoList.Pin("t2", true), 5).also { assertTrue(it.changed) }.list
        assertFalse(TodoList.apply(l, TodoList.Pin("t2", true), 5).changed)
        assertEquals(1, TodoList.clearable(l))
        val cleared = TodoList.apply(l, TodoList.ClearDone, 6)
        assertEquals(listOf("two", "three"), cleared.list.map { it.text }); assertEquals(listOf("one"), cleared.removed!!.items.map { it.second.text })
        assertFalse("only pinned ones are done: nothing to clear", TodoList.apply(cleared.list, TodoList.ClearDone, 7).changed)
        // a deleted pinned task comes back pinned
        val del = TodoList.apply(cleared.list, TodoList.Delete("t2"), 8)
        assertTrue(TodoList.apply(del.list, TodoList.Undo, 9, del.removed).list.first { it.id == "t2" }.pinned)
        // editing, ticking and reordering never drop a pin
        var m = TodoList.apply(cleared.list, TodoList.Edit("t2", "two!"), 9).list
        m = TodoList.apply(m, TodoList.Done("t2", false), 9).list; m = TodoList.apply(m, TodoList.Order(listOf("t3", "t2")), 9).list
        assertTrue(m.first { it.id == "t2" }.pinned)
    }
}
