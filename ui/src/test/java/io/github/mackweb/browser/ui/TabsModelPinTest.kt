package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.TabFlagsCodec
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class TabsModelPinTest {
    /** A tab that only knows its id, address and mute flag; every other member answers with a neutral default. */
    private class FakeState(val id: Int, var muted: Boolean = false)
    private fun tab(id: Int): EngineTab {
        val st = FakeState(id)
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(EngineTab::class.java)) { self, m, args ->
            when (m.name) {
                "getId" -> st.id; "getUrl" -> "https://e.com/$id"; "isMuted" -> st.muted; "setMuted" -> { st.muted = args[0] as Boolean; null }
                "hashCode" -> st.id; "equals" -> (args[0] === self); "toString" -> "tab$id"
                else -> when (m.returnType) { java.lang.Boolean.TYPE -> false; Integer.TYPE -> 0; java.lang.Long.TYPE -> 0L; else -> null }
            }
        } as EngineTab
    }
    private fun ids(m: TabsModel) = m.tabs.map { it.id }

    private fun model(vararg n: Int): Pair<DefaultTabsModel, Map<Int, EngineTab>> {
        val m = DefaultTabsModel(); val tabs = n.associateWith { tab(it) }; n.forEach { m.add(tabs.getValue(it)) }; return m to tabs
    }

    @Test fun pinMovesTheTabToTheEndOfThePinnedBlock() {
        val (m, t) = model(1, 2, 3, 4)
        m.pin(t.getValue(3)); assertEquals(listOf(3, 1, 2, 4), ids(m))
        m.pin(t.getValue(4)); assertEquals(listOf(3, 4, 1, 2), ids(m))
        assertTrue(m.isPinned(t.getValue(3)) && m.isPinned(t.getValue(4)) && !m.isPinned(t.getValue(1)))
    }
    @Test fun unpinPutsTheTabRightAfterThePinnedBlock() {
        val (m, t) = model(1, 2, 3); m.pin(t.getValue(2)); m.pin(t.getValue(3)); m.unpin(t.getValue(2))
        assertEquals(listOf(3, 2, 1), ids(m)); assertFalse(m.isPinned(t.getValue(2)))
    }
    @Test fun closingAPinnedTabForgetsThePin() {
        val (m, t) = model(1, 2); m.pin(t.getValue(2)); m.remove(t.getValue(2)); assertTrue(m.pinned.isEmpty())
    }
    @Test fun duplicateIsInsertedNextToTheOriginalButNotInsideThePinnedBlock() {
        val (m, t) = model(1, 2, 3); m.pin(t.getValue(1))
        m.addAt(tab(9), 0); assertEquals(listOf(1, 9, 2, 3), ids(m)) // an unpinned tab cannot land before a pinned one
        m.addAt(tab(8), 3); assertEquals(listOf(1, 9, 2, 8, 3), ids(m))
    }
    @Test fun pinAndMuteStateSurviveAnEncodeDecodeRoundTrip() {
        val (m, t) = model(1, 2, 3); m.pin(t.getValue(3)); t.getValue(2).setMuted(true)
        val order = m.tabs
        val pins = TabFlagsCodec.encode(order.map { m.isPinned(it) }); val mutes = TabFlagsCodec.encode(order.map { it.isMuted })
        val (m2, t2) = model(3, 1, 2)
        TabFlagsCodec.decode(pins, 3).forEachIndexed { i, p -> if (p) m2.pin(m2.tabs[i]) }
        TabFlagsCodec.decode(mutes, 3).forEachIndexed { i, mu -> if (mu) m2.tabs[i].setMuted(true) }
        assertEquals(listOf(3, 1, 2), ids(m2)); assertTrue(m2.isPinned(t2.getValue(3))); assertTrue(t2.getValue(2).isMuted); assertFalse(t2.getValue(1).isMuted)
    }
}
