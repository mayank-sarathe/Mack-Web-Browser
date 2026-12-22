package io.github.mackdex.browser.engine

import io.github.mackdex.browser.engine.TabGroupLogic.Item
import org.junit.Assert.assertEquals
import org.junit.Test

class TabGroupLogicTest {
    private val groups = mapOf(2 to 10, 4 to 10, 5 to 11)

    @Test fun membersAreGatheredBehindOneHeader() {
        val r = TabGroupLogic.arrange(listOf(1, 2, 3, 4, 5), { groups[it] }, { false })
        assertEquals(listOf(Item(null, 1), Item(10, null, 2), Item(10, 2), Item(10, 4), Item(null, 3), Item(11, null, 1), Item(11, 5)), r)
    }

    @Test fun collapsedGroupKeepsOnlyHeaderAndTheTabInUse() {
        val r = TabGroupLogic.arrange(listOf(1, 2, 3, 4), { groups[it] }, { it == 10 })
        assertEquals(listOf(Item(null, 1), Item(10, null, 2), Item(null, 3)), r)
        val k = TabGroupLogic.arrange(listOf(1, 2, 3, 4), { groups[it] }, { it == 10 }, keepVisible = 4)
        assertEquals(listOf(Item(null, 1), Item(10, null, 2), Item(10, 4), Item(null, 3)), k)
    }

    @Test fun orderIncludesCollapsedTabs() {
        assertEquals(listOf(1, 2, 4, 3, 5), TabGroupLogic.order(listOf(1, 2, 3, 4, 5), { groups[it] }))
    }

    @Test fun nextColorPicksFreeSlot() {
        assertEquals(0, TabGroupLogic.nextColor(emptyList()))
        assertEquals(2, TabGroupLogic.nextColor(listOf(0, 1, 3)))
        assertEquals(1, TabGroupLogic.nextColor((0..7).toList() + 8))
    }
}
