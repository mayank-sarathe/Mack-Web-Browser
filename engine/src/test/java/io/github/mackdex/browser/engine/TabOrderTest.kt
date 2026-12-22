package io.github.mackdex.browser.engine

import org.junit.Assert.*
import org.junit.Test

class TabOrderTest {
    @Test fun pinnedTabsComeFirstKeepingOrder() = assertEquals(listOf(3, 1, 2, 4), TabOrder.pinnedFirst(listOf(1, 2, 3, 4), setOf(3)))
    @Test fun twoPinnedKeepRelativeOrder() = assertEquals(listOf(2, 4, 1, 3), TabOrder.pinnedFirst(listOf(1, 2, 3, 4), setOf(4, 2)))
    @Test fun pinGoesAfterExistingPinned() = assertEquals(2, TabOrder.insertionIndexForPin(listOf(1, 2, 3, 4), setOf(1, 2)))
    @Test fun duplicateOpensRightNextToTheOriginal() { assertEquals(2, TabOrder.duplicateIndex(listOf(1, 2, 3), 2)); assertEquals(3, TabOrder.duplicateIndex(listOf(1, 2, 3), 3)) }
    @Test fun closeOthersSparesPinnedAndTheKept() = assertEquals(listOf(2, 4), TabOrder.others(listOf(1, 2, 3, 4, 5), keep = 3, pinned = setOf(1, 5)))
    @Test fun closeToTheRightSparesPinned() = assertEquals(listOf(4), TabOrder.toTheRight(listOf(1, 2, 3, 4, 5), 2, setOf(3, 5)))
    @Test fun flagsRoundTrip() {
        val f = listOf(true, false, false, true); val s = TabFlagsCodec.encode(f)
        assertEquals("1001", s); assertEquals(f, TabFlagsCodec.decode(s, 4))
        assertEquals(listOf(false, false, false), TabFlagsCodec.decode(null, 3)); assertEquals(listOf(true, false, false), TabFlagsCodec.decode("1", 3))
    }
}
