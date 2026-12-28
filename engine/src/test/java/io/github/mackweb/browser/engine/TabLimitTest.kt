package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test

class TabLimitTest {
    private val max = TabLimit.MAX_TABS

    @Test fun upToAHundredTabs() { assertEquals(100, max) }
    @Test fun internalPagesOpenAtTheCap() {
        for (p in InternalPage.entries) assertTrue(p.url, TabLimit.allows(p.url, max))
        assertTrue(TabLimit.allows("mackdex://settings#appearance", max))
        assertTrue(TabLimit.allows("MACKDEX://About", max + 8))
    }
    @Test fun webTabsStillRespectTheCap() {
        assertTrue(TabLimit.allows("https://example.com", max - 1))
        assertFalse(TabLimit.allows("https://example.com", max))
        assertFalse(TabLimit.allows(null, max))
        assertFalse(TabLimit.allows("mackdex://unknown", max))
        assertFalse(TabLimit.allows("https://example.com/?u=mackdex://settings", max + 1))
    }
    @Test fun aRefusedPopupIsNamedWithTheLimit() { assertTrue(TabLimit.POPUP_REFUSED.contains("($max)") && TabLimit.POPUP_REFUSED.contains("new window")) }
    @Test fun anInternalTabAlreadyOpenIsReusedNotDuplicated() {
        val tabs = (1 until max).map { TabRef(it, "https://e$it.com") } + TabRef(max, "mackdex://settings")
        assertTrue(InternalRouting.plan(tabs, 1, InternalPage.SETTINGS) is InternalPlan.Switch)
        assertTrue(InternalRouting.plan(tabs, 1, InternalPage.ABOUT) is InternalPlan.Open)
    }
}
