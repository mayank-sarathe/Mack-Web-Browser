package io.github.mackweb.browser.engine

import io.github.mackweb.browser.engine.TodoList.Item
import org.junit.Assert.*
import org.junit.Test

/** The optional deadline of a task: what is accepted, the messages, the rules that must keep it, and the store beside the list. */
class TodoDeadlineTest {
    private class Mem : KeyValue { val m = HashMap<String, String?>(); override fun get(key: String) = m[key]; override fun put(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value } }
    private fun run(list: List<Item>, message: String, undo: TodoList.Removed? = null) = TodoList.apply(list, TodoList.parse(message)!!, 1000, undo)
    private val two = listOf(Item("t1", "one", due = "2026-12-28"), Item("t2", "two", done = true, due = "2027-01-03T17:00"))

    @Test fun onlyRealDatesInRangeInTheOneForm() {
        for (ok in listOf("2026-12-28", "2028-02-29", "2000-01-01", "2100-12-31", "2026-03-29T02:30", "2026-12-28T00:00", "2026-12-28T23:59")) assertTrue(ok, TodoList.validDue(ok))
        for (bad in listOf("", "2026-02-29", "2026-13-01", "2026-00-10", "2026-04-31", "1999-12-31", "2101-01-01", "26-12-28", "2026-12-28T24:00", "2026-12-28T12:60", "2026-12-28 12:00",
            "2026-12-28T12:00Z", "2026-12-28T12:00+05:30", "2026-12-28,t2=2026-12-28", "\u0662\u0660\u0662\u0666-12-28", "tomorrow")) assertFalse(bad, TodoList.validDue(bad))
    }
    @Test fun theMessages() {
        assertEquals(TodoList.Add("pay | rent: now", "2026-12-28T09:30"), TodoList.parse("todo:addat:2026-12-28T09:30|pay | rent: now"))
        assertEquals(TodoList.SetDue("t1", "2026-12-28T09:30"), TodoList.parse("todo:due:t1:2026-12-28T09:30"))
        assertEquals(TodoList.SetDue("t1", null), TodoList.parse("todo:due:t1:"))
        for (bad in listOf("todo:addat:|x", "todo:addat:2026-02-30|x", "todo:addat:x", "todo:due:t1", "todo:due:t1:soon", "todo:due:x:2026-12-28", "todo:due::2026-12-28")) assertNull(bad, TodoList.parse(bad))
    }
    @Test fun setChangeRemoveAndAdd() {
        var l = run(emptyList(), "todo:addat:2026-12-28|one").list
        assertEquals("2026-12-28", l[0].due)
        val id = l[0].id
        l = run(l, "todo:due:$id:2027-01-03T08:00").list; assertEquals("2027-01-03T08:00", l[0].due)
        assertFalse("the same again changes nothing", run(l, "todo:due:$id:2027-01-03T08:00").changed)
        l = run(l, "todo:due:$id:").list; assertNull(l[0].due)
        assertFalse(run(l, "todo:due:$id:").changed); assertFalse(run(l, "todo:due:t999:2026-12-28").changed)
        assertNull("a plain add has none", run(emptyList(), "todo:add:x").list[0].due)
        // the rules check again, whoever made the wish
        assertNull(TodoList.apply(emptyList(), TodoList.Add("x", "junk"), 1).list[0].due)
        assertFalse(TodoList.apply(two, TodoList.SetDue("t1", "junk"), 1).changed)
    }
    @Test fun everyOtherWishKeepsIt() {
        assertEquals("2026-12-28", run(two, "todo:edit:t1:renamed").list[0].due)
        assertEquals("2026-12-28", run(two, "todo:done:t1:1").list[0].due)
        assertEquals("2026-12-28", run(two, "todo:pin:t1:1").list[0].due)
        assertEquals("the user's order is the user's; only the order changes", two.reversed(), run(two, "todo:order:t2,t1").list)
        val del = run(two, "todo:del:t1"); assertEquals(two, run(del.list, "todo:undo", del.removed).list)
        val clr = run(two, "todo:clear"); assertEquals(two, run(clr.list, "todo:undo", clr.removed).list)
        assertEquals("a merge keeps the dates the list has", "2026-12-28", TodoImport.merge(two, listOf(TodoImport.Legacy(null, "one", false, true), TodoImport.Legacy(null, "new", false, false)), 5000).list.first { it.id == "t1" }.due)
    }
    @Test fun storedBesideTheListSoAnOlderBuildLosesNothing() {
        val kv = Mem(); val p = NewTabPrefs(kv)
        p.setTodo("a", two); assertEquals(two, p.todo("a"))
        assertEquals("t1=2026-12-28,t2=2027-01-03T17:00", kv.get("nt_tododue_a"))
        assertEquals("the list's own lines are exactly the old form", "t1\t0\t0\tone\nt2\t1\t0\ttwo", kv.get("nt_todo_a"))
        // an older build drops a task and never touches the deadlines: the leftover pair is ignored
        kv.put("nt_todo_a", "t2\t1\t0\ttwo"); assertEquals(listOf(two[1]), p.todo("a"))
        kv.put("nt_tododue_a", "t2=2026-02-30,junk,=,t9=2026-12-28"); assertNull("a damaged pair is dropped, the task stays", p.todo("a").single().due)
        p.setTodo("a", two); p.setTodo("b", two); p.forget("a")
        assertNull(kv.get("nt_tododue_a")); assertTrue(p.todo("a").isEmpty()); assertEquals(two, p.todo("b"))
        p.setTodo("b", listOf(Item("t3", "no date"))); assertNull(kv.get("nt_tododue_b"))
    }
}
