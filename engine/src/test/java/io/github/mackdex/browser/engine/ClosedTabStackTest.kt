package io.github.mackdex.browser.engine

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
    @Test fun profilesAreSeparate() {
        val c = ClosedTabs(); c.of("a").push(t(1))
        assertNull(c.of("b").pop()); assertEquals("https://e.com/1", c.of("a").pop()?.url)
    }
}
