package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.KeyValue
import io.github.mackweb.browser.engine.NewTabPrefs
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/** Deadlines on both Start Pages: the optional payload field, the shared rules file (run in Node when it is there), and the wiring. */
class TodoDeadlineWiringTest {
    private val home = File("src/main/res/raw/home.html").readText()
    private val my = "src/main/assets/material-you/"
    private val dueJs = File(my + "scripts/todo-due.js")
    private val list = File(my + "scripts/todo-list.js").readText()
    private class Mem : KeyValue { val m = HashMap<String, String?>(); override fun get(key: String) = m[key]; override fun put(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value } }

    @Test fun thePayloadAddsDueOnlyWhereThereIsOne() {
        val b = TodoBridge(NewTabPrefs(Mem()))
        b.handle("a", true, "todo:addat:2026-12-28T17:00|dated", 1); b.handle("a", true, "todo:add:plain", 2)
        val items = b.json("a", true).getJSONArray("items")
        assertEquals("2026-12-28T17:00", items.getJSONObject(0).getString("due")); assertFalse(items.getJSONObject(1).has("due"))
        assertTrue(b.handle("a", true, "todo:due:t2:2027-01-03").changed); assertEquals("2027-01-03", b.json("a", true).getJSONArray("items").getJSONObject(1).getString("due"))
        assertFalse(b.handle("a", false, "todo:due:t2:2027-01-04").changed); assertEquals(0, b.json("a", false).getJSONArray("items").length())
    }
    @Test fun bothPagesUseTheOneRulesFile() {
        assertTrue(home.contains("<script>{{tododue}}</script>"))
        assertTrue(File("src/main/java/io/github/mackweb/browser/ui/HomePage.kt").readText().contains("context.assets.open(\"material-you/scripts/todo-due.js\")"))
        val index = File(my + "index.html").readText()
        assertTrue(index.indexOf("scripts/todo-due.js") in 0 until index.indexOf("scripts/todo-list.js"))
        assertFalse("written into an inline script", dueJs.readText().contains("</script"))
        assertFalse(dueJs.readText().contains("innerHTML"))
    }
    @Test fun setChangeAndRemoveAreOnBothPages() {
        assertTrue(home.contains("send('todo:due:'+e.id+':'+e.due)") && home.contains("id=\"td-due\"") && home.contains("id=\"td-pick-x\""))
        assertTrue(list.contains("send(\"todo:addat:\" + addDue + \"|\" + text)") && list.contains("wish(\"due\", x.id, v)") && list.contains("\"todoDueClear\", _t(\"Remove\")"))
        assertTrue("redrawn when the day or the minute turns", home.contains("setInterval(todoTick,20000)") && list.contains("setInterval(tick, 20000)"))
        assertTrue("Back closes the picker first", home.contains("m.type === 'back' && TodoDue.back()") && File(my + "scripts/my-mackdex.js").readText().contains("window.TodoDue && TodoDue.back()"))
    }
    @Test fun theCardKeepsItsSizeWhateverTheTaskIs() {
        assertTrue(home.contains(".wg{height:128px;") && home.contains(".w-todo{overflow:hidden;min-height:0}"))
        assertTrue(home.contains("margin-top:6px;height:46px;min-width:0;overflow:hidden;flex:none}"))
        assertTrue(home.contains(".w-todo .nx{display:block;") && home.contains("white-space:nowrap;overflow:hidden;text-overflow:ellipsis"))
    }

    private val script = """
        require(process.argv[1]); const D = globalThis.TodoDue, assert = require('assert');
        const at = (y, mo, d, h, mi) => new Date(y, mo - 1, d, h || 0, mi || 0);
        const words = (due, now) => D.line(due, now).text.replace(/[\u00a0\u202f]/g, ' ');
        // a date-only deadline is the local calendar day, on both sides of midnight
        assert.strictEqual(words('2026-12-27', at(2026,12,27,0,0)), 'Due today');
        assert.strictEqual(words('2026-12-27', at(2026,12,27,23,59)), 'Due today');
        assert.strictEqual(words('2026-12-27', at(2026,12,28,0,0)), 'Overdue by 1 day');
        assert.strictEqual(words('2026-12-28', at(2026,12,27,23,59)), 'Due tomorrow');
        assert.strictEqual(words('2026-12-25', at(2026,12,27,12,0)), 'Overdue by 2 days');
        assert.ok(/^Due (3 Jan|Jan 3)$/.test(words('2027-01-03', at(2026,12,27))), words('2027-01-03', at(2026,12,27)));
        // days are counted on the calendar: the short and long days of DST change nothing
        for (const [a, b] of [['2026-03-07','2026-03-09'], ['2026-03-28','2026-03-30'], ['2026-10-24','2026-10-26'], ['2026-10-31','2026-11-02']]) {
            const p = a.split('-').map(Number);
            assert.strictEqual(words(a, at(+b.slice(0,4), +b.slice(5,7), +b.slice(8), 0, 0)), 'Overdue by 2 days', a);
            assert.ok(words(b, at(p[0], p[1], p[2], 23, 59)).startsWith('Due '), a);
            assert.strictEqual(D.addDays(a, 2), b);
        }
        // a timed deadline passes at its minute
        assert.ok(words('2026-12-27T17:00', at(2026,12,27,17,0)).startsWith('Due today 5:00'));
        assert.ok(words('2026-12-27T17:00', at(2026,12,27,17,1)).startsWith('Overdue since 5:00'));
        assert.strictEqual(D.line('2026-12-27T17:00', at(2026,12,27,17,1)).late, true);
        assert.strictEqual(D.line('2026-12-20', at(2026,12,27), true).late, false, 'a completed task is never overdue');
        assert.ok(words('2026-12-20', at(2026,12,27)).startsWith('Overdue'));
        for (const bad of ['', '2026-02-30', '1999-01-01', '2101-01-01', undefined]) assert.strictEqual(D.line(bad, at(2026,1,1)), null);
        // the headline: oldest overdue, else nearest; a day without a time is its end; without dates the pinned, else the first
        const t = (id, due, extra) => Object.assign({ id, due, done: false, pinned: false }, extra);
        const pick = l => D.headline(l).id;
        assert.strictEqual(pick([t('a', '2026-12-30'), t('b', '2026-12-20'), t('c', '2026-12-10'), t('d', '2026-12-01', { done: true })]), 'c');
        assert.strictEqual(pick([t('a', '2026-12-28'), t('b', '2026-12-28T09:00'), t('c')]), 'b');
        assert.strictEqual(pick([t('a'), t('b', '', { pinned: true })]), 'b');
        assert.strictEqual(pick([t('a', '', { done: true }), t('b'), t('c')]), 'b');
        assert.strictEqual(D.headline([t('a', '', { done: true })]), null);
        assert.strictEqual(D.summary([t('a', '2026-12-26'), t('b', '2026-12-27'), t('c', '2026-12-01', { done: true })], at(2026,12,27,9)), '1 overdue \u00b7 1 due today');
        assert.notStrictEqual(D.stamp([t('a', '2026-12-28')], at(2026,12,27,23,59)), D.stamp([t('a', '2026-12-28')], at(2026,12,28)));
    """.trimIndent()

    @Test fun theRulesAroundMidnightAndDaylightSaving() {
        val hasNode = runCatching { ProcessBuilder("node", "--version").start().waitFor(10, TimeUnit.SECONDS) }.getOrDefault(false)
        Assume.assumeTrue("Node is not installed: the script's rules are not run here", hasNode)
        for (zone in listOf("UTC", "Asia/Kolkata", "America/New_York", "Europe/London", "Pacific/Auckland", "America/Santiago")) {
            val p = ProcessBuilder("node", "-e", script, dueJs.absolutePath).redirectErrorStream(true).also { it.environment()["TZ"] = zone; it.environment()["LANG"] = "en_US.UTF-8"; it.environment()["LC_ALL"] = "en_US.UTF-8" }.start()
            val out = p.inputStream.bufferedReader().readText(); assertTrue(p.waitFor(30, TimeUnit.SECONDS)); assertEquals("$zone: $out", 0, p.exitValue())
        }
    }
}
