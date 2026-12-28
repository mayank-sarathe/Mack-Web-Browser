package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test

class ClosedTabStackTest {
    private fun t(n: Int) = ClosedTab("https://e.com/$n", "T$n")

    @Test fun popReturnsMostRecentFirst() {
        val s = ClosedTabStack(); s.push(t(1)); s.push(t(2)); s.push(t(3))
        assertEquals("https://e.com/3", s.pop()?.url); assertEquals("https://e.com/2", s.pop()?.url); assertEquals("https://e.com/1", s.pop()?.url); assertNull(s.pop())
    }
    @Test fun keepsOnlyTwentyNewest() {
        val s = ClosedTabStack(); (1..25).forEach { s.push(t(it)) }
        assertEquals(20, s.size); assertEquals("https://e.com/25", s.peek()?.url); assertEquals("https://e.com/6", s.snapshot().last().url)
    }
    @Test fun blankAndInternalPagesAreNotRemembered() {
        val s = ClosedTabStack(); s.push(ClosedTab(UrlPolicy.BLANK)); s.push(ClosedTab("javascript:alert(1)")); s.push(ClosedTab("file:///etc/passwd")); assertTrue(s.isEmpty())
    }
    @Test fun metadataSurvives() {
        val s = ClosedTabStack(); s.push(ClosedTab("https://e.com/", "Home", groupId = 4, workspace = "Work", scrollY = 1200, pinned = true))
        val c = s.pop()!!; assertEquals(4, c.groupId); assertEquals("Work", c.workspace); assertEquals(1200, c.scrollY); assertTrue(c.pinned)
    }
    @Test fun oneCanBeTakenFromTheMiddle() {
        val s = ClosedTabStack(); s.push(t(1)); s.push(t(2)); s.push(t(3))
        assertTrue(t(2) in s); assertTrue(s.remove(t(2))); assertFalse(s.remove(t(2))); assertFalse(t(2) in s)
        assertEquals(listOf(t(3), t(1)), s.snapshot())
    }
    @Test fun clearingARangeDropsTheTabsClosedInIt() {
        val now = 100 * HistoryLogic.HOUR
        val s = ClosedTabStack()
        s.push(t(1)) // closing time not known
        s.push(t(2).copy(closedAt = now - 2 * HistoryLogic.HOUR)); s.push(t(3).copy(closedAt = now - 60_000))
        s.removeSince(HistoryLogic.HOUR, now)
        assertEquals(listOf("https://e.com/2", "https://e.com/1"), s.snapshot().map { it.url })
        s.removeSince(null, now); assertTrue(s.isEmpty())
    }
    @Test fun profilesAreSeparate() {
        val c = ClosedTabs(); c.of("a").push(t(1))
        assertNull(c.of("b").pop()); assertEquals("https://e.com/1", c.of("a").pop()?.url)
    }
}
