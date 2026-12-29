package io.github.mackweb.browser.engine.webview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LateScriptletsTest {
    private val background = ArrayList<Runnable>()
    private val main = ArrayList<Runnable>()
    private val late = LateScriptlets({ background += it }, { main += it })
    private val ran = ArrayList<String>()
    private var waits = 0
    private fun waited(url: String): String { waits++; return "late($url)" }

    @Test fun whatIsKnownAtOnceRunsAtOnceAndNothingWaits() {
        late.start("https://a.example/", { "now()" }, ::waited, { true }) { ran += it }
        assertEquals(listOf("now()"), ran)
        assertTrue(background.isEmpty() && main.isEmpty())
        assertEquals(0, waits)
    }

    @Test fun noRuleForThePageRunsNothingAndAsksNoMore() {
        late.start("https://a.example/", { "" }, ::waited, { true }) { ran += it }
        assertTrue(ran.isEmpty() && background.isEmpty())
    }

    @Test fun whileTheListsLoadTheWaitIsLeftToTheBackground() {
        late.start("https://a.example/", { null }, ::waited, { true }) { ran += it }
        assertEquals("the caller's thread waited for nothing", 0, waits)
        assertTrue(ran.isEmpty())
        background.single().run()
        assertEquals(1, waits)
        assertTrue("and the page is touched on the main thread only", ran.isEmpty())
        main.single().run()
        assertEquals(listOf("late(https://a.example/)"), ran)
    }

    @Test fun aPageThatHasGoneGetsNothing() {
        var shown = "https://a.example/"
        late.start("https://a.example/", { null }, ::waited, { it == shown }) { ran += it }
        background.single().run()
        shown = "https://b.example/"
        main.single().run()
        assertTrue(ran.isEmpty())
    }

    @Test fun aFilterThatFailsOrFindsNothingLateRunsNothing() {
        late.start("https://a.example/", { null }, { throw IllegalStateException() }, { true }) { ran += it }
        late.start("https://a.example/", { null }, { "" }, { true }) { ran += it }
        background.forEach { it.run() }
        assertTrue(main.isEmpty() && ran.isEmpty())
    }
}
