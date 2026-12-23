package io.github.mackdex.browser.engine

import org.junit.Assert.*
import org.junit.Test

class TabLimitTest {
    @Test fun internalPagesOpenAtTheCap() {
        for (p in InternalPage.entries) assertTrue(p.url, TabLimit.allows(p.url, 12))
        assertTrue(TabLimit.allows("mackdex://settings#appearance", 12))
        assertTrue(TabLimit.allows("MACKDEX://About", 20))
    }
    @Test fun webTabsStillRespectTheCap() {
        assertTrue(TabLimit.allows("https://example.com", 11))
        assertFalse(TabLimit.allows("https://example.com", 12))
        assertFalse(TabLimit.allows(null, 12))
        assertFalse(TabLimit.allows("mackdex://unknown", 12))
        assertFalse(TabLimit.allows("https://example.com/?u=mackdex://settings", 13))
    }
    @Test fun anInternalTabAlreadyOpenIsReusedNotDuplicated() {
        val tabs = (1..11).map { TabRef(it, "https://e$it.com") } + TabRef(12, "mackdex://settings")
        assertTrue(InternalRouting.plan(tabs, 1, InternalPage.SETTINGS) is InternalPlan.Switch)
        assertTrue(InternalRouting.plan(tabs, 1, InternalPage.ABOUT) is InternalPlan.Open)
    }
}
