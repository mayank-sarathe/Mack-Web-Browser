package io.github.mackweb.browser.engine

import io.github.mackweb.browser.engine.TodoList.Item
import org.junit.Assert.*
import org.junit.Test

/** The To-Do list of a profile: the rules, the page messages, the stored form, and the wallpaper rule for someone upgrading. */
class TodoListTest {
    private class Mem : KeyValue { val m = HashMap<String, String?>(); override fun get(key: String) = m[key]; override fun put(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value } }
    private fun run(list: List<Item>, message: String, now: Long = 1000, undo: TodoList.Removed? = null) = TodoList.apply(list, TodoList.parse(message)!!, now, undo)
    private val three = listOf(Item("t1", "one"), Item("t2", "two", done = true), Item("t3", "three"))

    // ---- text
    @Test fun textIsPlainTextWithControlCharactersStrippedAndTheLengthCapped() {
        assertEquals("a b c", TodoList.clean("  a\tb\r\nc  "))
        assertEquals("ab", TodoList.clean("a\u0000\u0007\u001B\u007F\u0085b"))
        assertEquals("row reads forwards", TodoList.clean("\u202Erow\u2066 reads\u2069 forwards\u200F\uFEFF"))
        assertEquals("", TodoList.clean(" \n\t\u00A0\u2028 "))
        assertEquals(TodoList.MAX_TEXT, TodoList.clean("x".repeat(5000)).length)
        // the cut never splits a character in two, and a lone half is dropped
        val emoji = "\uD83D\uDE00"
        assertEquals(emoji.repeat(TodoList.MAX_TEXT), TodoList.clean(emoji.repeat(TodoList.MAX_TEXT + 7)))
        assertEquals("ab", TodoList.clean("a\uD83Db"))
        // markup is not special: it is kept as the text it is, and the page draws it as text
        assertEquals("<img src=x onerror=alert(1)> & \"quotes\"", TodoList.clean("<img src=x onerror=alert(1)> & \"quotes\""))
        assertEquals("family \uD83D\uDC68\u200D\uD83D\uDC69 stays joined", TodoList.clean("family \uD83D\uDC68\u200D\uD83D\uDC69 stays joined"))
    }

    // ---- messages
    @Test fun onlyWellFormedMessagesBecomeAWish() {
        assertEquals(TodoList.Add("buy milk: 2 litres"), TodoList.parse("todo:add:buy milk: 2 litres"))
        assertEquals(TodoList.Edit("t12", "a:b"), TodoList.parse("todo:edit:t12:a:b"))
        assertEquals(TodoList.Done("t12", true), TodoList.parse("todo:done:t12:1")); assertEquals(TodoList.Done("t12", false), TodoList.parse("todo:done:t12:0"))
        assertEquals(TodoList.Delete("t12"), TodoList.parse("todo:del:t12"))
        assertEquals(TodoList.Order(listOf("t3", "t1")), TodoList.parse("todo:order:t3,t1"))
        assertSame(TodoList.ClearDone, TodoList.parse("todo:clear")); assertSame(TodoList.Undo, TodoList.parse("todo:undo")); assertSame(TodoList.Forget, TodoList.parse("todo:forget"))
        for (bad in listOf("todo", "todo:", "todo:nope:t1", "tod:add:x", "todo:done:t1", "todo:done:t1:yes", "todo:done:1:1", "todo:done:t1:1:1", "todo:del:", "todo:del:t1,t2",
            "todo:del:../t1", "todo:del:t1\nt2", "todo:edit:x:text", "todo:edit::text", "todo:order:t1,<script>", "todo:order:", "todo:clear:all", "todo:undo:t1", "todo:del:t" + "9".repeat(16),
            "todo:order:" + (1..101).joinToString(",") { "t$it" }))
            assertNull(bad, TodoList.parse(bad))
    }
    @Test fun anIdTheListDoesNotHaveChangesNothing() {
        for (m in listOf("todo:done:t9:1", "todo:del:t9", "todo:edit:t9:new text")) { val r = run(three, m); assertFalse(m, r.changed); assertEquals(three, r.list); assertNull(r.removed) }
        val r = run(three, "todo:order:t9,t3,t3,t8")
        assertEquals("unknown and repeated ids are ignored; nothing is lost or invented", listOf("t3", "t1", "t2"), r.list.map { it.id })
    }

    // ---- the list
    @Test fun addEditTickAndReorder() {
        var l = run(emptyList(), "todo:add:  first\ttask ", 5000).list
        assertEquals(listOf(Item("t5000", "first task", false, 5000)), l)
        l = run(l, "todo:add:second", 5000).list
        assertEquals("the same millisecond still gives a new id", listOf("t5000", "t5001"), l.map { it.id })
        assertFalse("an empty task is not added", run(l, "todo:add: \n ").changed)
        l = run(l, "todo:done:t5000:1").list; assertTrue(l[0].done); assertEquals(1, TodoList.left(l))
        assertFalse("ticking a ticked task changes nothing", run(l, "todo:done:t5000:1").changed)
        l = run(l, "todo:edit:t5001:second, <b>edited</b>").list; assertEquals("second, <b>edited</b>", l[1].text)
        assertFalse("an edit to nothing keeps the old text", run(l, "todo:edit:t5001:   ").changed)
        assertFalse(run(l, "todo:edit:t5001:second, <b>edited</b>").changed)
        l = run(l, "todo:order:t5001,t5000").list; assertEquals(listOf("t5001", "t5000"), l.map { it.id })
        assertFalse(run(l, "todo:order:t5001,t5000").changed)
        // a new task joins the open ones, above the completed tasks at the end
        l = run(l, "todo:add:third", 6000).list; assertEquals(listOf("t5001", "t6000", "t5000"), l.map { it.id })
    }
    @Test fun deleteAndClearCompletedCanBeUndoneInPlace() {
        val del = run(three, "todo:del:t2")
        assertEquals(listOf("t1", "t3"), del.list.map { it.id }); assertEquals(listOf(1 to three[1]), del.removed!!.items)
        assertEquals(three, run(del.list, "todo:undo", undo = del.removed).list)
        val mixed = three + Item("t4", "four", done = true)
        val clr = run(mixed, "todo:clear")
        assertEquals(listOf("t1", "t3"), clr.list.map { it.id }); assertEquals(2, clr.removed!!.items.size)
        assertEquals(mixed, run(clr.list, "todo:undo", undo = clr.removed).list)
        assertFalse("nothing completed: nothing to clear", run(clr.list, "todo:clear").changed)
        assertFalse("nothing to undo", run(three, "todo:undo").changed)
        assertFalse("undo never brings back a task that is already there", run(three, "todo:undo", undo = del.removed).changed)
        assertFalse(run(three, "todo:forget", undo = del.removed).changed)
    }
    @Test fun theCapHoldsWithAClearMessage() {
        var l = emptyList<Item>()
        repeat(TodoList.MAX_ITEMS) { l = run(l, "todo:add:task $it", 1).list }
        assertEquals(TodoList.MAX_ITEMS, l.size); assertEquals(TodoList.MAX_ITEMS, l.map { it.id }.toSet().size)
        val over = run(l, "todo:add:one too many")
        assertFalse(over.changed); assertEquals(l, over.list); assertEquals(TodoList.FULL_MESSAGE, over.message)
        assertTrue(TodoList.FULL_MESSAGE.contains("100 tasks"))
        // undo cannot push the list over the cap either
        val gone = TodoList.Removed(listOf(0 to Item("t999999", "old")))
        assertFalse(run(l, "todo:undo", undo = gone).changed)
        // deleting one makes room again
        l = run(l, "todo:del:" + l[0].id).list; assertTrue(run(l, "todo:add:fits now", 9).changed)
    }

    // ---- the stored form
    @Test fun theStoredFormSurvivesHostileTextAndDamage() {
        val l = listOf(Item("t1", "plain", false, 11), Item("t2", "tab\tand\nnewline\u0000<script>", true, 22))
        val back = TodoList.decode(TodoList.encode(l))
        assertEquals(listOf(Item("t1", "plain", false, 11), Item("t2", "tab and newline<script>", true, 22)), back)
        assertEquals(emptyList<Item>(), TodoList.decode(null)); assertEquals(emptyList<Item>(), TodoList.decode("garbage\n\t\t\t\nt1\t2\t0\tx\nx1\t0\t0\ttext\nt1\t0\t0\t "))
        assertEquals("a repeated id is kept once", 1, TodoList.decode("t1\t0\t0\ta\nt1\t1\t0\tb").size)
        assertEquals(TodoList.MAX_ITEMS, TodoList.decode((1..150).joinToString("\n") { "t$it\t0\t0\ttask" }).size)
    }
    @Test fun eachProfileHasItsOwnListAndItGoesWithTheProfile() {
        val kv = Mem(); val p = NewTabPrefs(kv)
        assertTrue(p.todo("a").isEmpty())
        p.setTodo("a", three)
        assertEquals(three, p.todo("a")); assertTrue("profiles never share a list", p.todo("b").isEmpty())
        p.setTodo("b", listOf(Item("t7", "other")))
        p.forget("a"); assertTrue(p.todo("a").isEmpty()); assertEquals(1, p.todo("b").size)
        p.setTodo("b", emptyList()); assertNull("an empty list leaves nothing stored", kv.get("nt_todo_b"))
    }
    @Test fun aGuestSessionAndAPrivateTabHaveNoList() {
        assertTrue(TodoList.allowed(guest = false, privateTab = false))
        assertFalse(TodoList.allowed(guest = true, privateTab = false)); assertFalse(TodoList.allowed(guest = false, privateTab = true)); assertFalse(TodoList.allowed(guest = true, privateTab = true))
    }

    // ---- the wallpaper rule for someone upgrading from the page that had no wallpapers
    @Test fun aNewInstallShowsTheWallpaper() {
        val p = NewTabPrefs(Mem()); assertFalse(p.backgroundChosen("a")); assertEquals("", p.wall("a"))
    }
    @Test fun anUpgradeWithTheUntouchedGradientShowsTheWallpaperAndKeepsWhatWasStored() {
        val kv = Mem(); val p = NewTabPrefs(kv)
        kv.put("nt_bg_a", "GRADIENT"); kv.put("nt_grad_a", "0")          // what one tap on "Gradient" stored, before the wallpapers existed
        assertFalse(p.backgroundChosen("a"))
        assertEquals("the stored value is left alone", NewTabBackground.GRADIENT, p.background("a"))
        kv.put("nt_bg_b", "GRADIENT")                                     // the swatch key was never written at all
        assertFalse(p.backgroundChosen("b"))
    }
    @Test fun anUpgradeWithADeliberateChoiceKeepsIt() {
        val kv = Mem(); val p = NewTabPrefs(kv)
        kv.put("nt_bg_clean", "CLEAN"); assertTrue(p.backgroundChosen("clean")); assertEquals(NewTabBackground.CLEAN, p.background("clean"))
        kv.put("nt_bg_grad", "GRADIENT"); kv.put("nt_grad_grad", "3"); assertTrue("a swatch the user picked", p.backgroundChosen("grad")); assertEquals(3, p.gradient("grad"))
        kv.put("nt_bg_img", "IMAGE"); assertTrue(p.backgroundChosen("img")); assertEquals(NewTabBackground.IMAGE, p.background("img"))
    }
    @Test fun aChoiceMadeSinceTheWallpapersArrivedIsAlwaysKeptEvenTheFirstGradient() {
        val kv = Mem(); val p = NewTabPrefs(kv)
        kv.put("nt_bg_a", "GRADIENT"); kv.put("nt_grad_a", "0"); assertFalse(p.backgroundChosen("a"))
        p.setGradient("a", 0); p.setBackground("a", NewTabBackground.GRADIENT)          // the user taps Gradient in the new Customize
        assertTrue(p.backgroundChosen("a")); assertEquals(NewTabPrefs.BG_STAMP, kv.get("nt_bgv_a"))
        p.setWall("a", "tide"); assertTrue(p.backgroundChosen("a")); assertEquals(NewTabBackground.WALL, p.background("a"))
        p.setBackground("a", NewTabBackground.CLEAN); assertTrue(p.backgroundChosen("a"))
    }
    @Test fun theRuleIsPerProfileAndForgottenWithTheProfile() {
        val kv = Mem(); val p = NewTabPrefs(kv)
        kv.put("nt_bg_old", "GRADIENT"); p.setGradient("new", 0); p.setBackground("new", NewTabBackground.GRADIENT)
        assertFalse(p.backgroundChosen("old")); assertTrue(p.backgroundChosen("new")); assertFalse(p.backgroundChosen("third"))
        p.forget("new"); assertFalse(p.backgroundChosen("new")); assertNull(kv.get("nt_bgv_new"))
    }
}
