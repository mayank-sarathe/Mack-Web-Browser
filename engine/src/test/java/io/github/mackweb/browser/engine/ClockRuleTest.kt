package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The clock is one setting for both Start Pages ([ClockRule]). */
class ClockRuleTest {
    private class Mem : KeyValue {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value }
    }

    @Test fun theLogoChoiceIsNeverLost() {
        for (h in StartLayout.HEADS) assertEquals(h, ClockRule.head(h, null))
        assertEquals("both", ClockRule.head("logo", true)); assertEquals("clock", ClockRule.head("none", true))
        assertEquals("logo", ClockRule.head("both", false)); assertEquals("none", ClockRule.head("clock", false))
        for (h in StartLayout.HEADS) assertEquals("off and on again returns the same top", ClockRule.head(h, true), ClockRule.head(ClockRule.head(ClockRule.head(h, true), false), true))
    }

    @Test fun onlyANonDefaultEarlierValueCountsAsAChoice() {
        assertNull(ClockRule.earlierChoice("logo", materialYouClock = true, materialYouInUse = false))
        assertNull(ClockRule.earlierChoice("none", materialYouClock = true, materialYouInUse = true))
        assertEquals(true, ClockRule.earlierChoice("both", true, true))
        assertEquals(true, ClockRule.earlierChoice("clock", true, false))
        assertEquals(false, ClockRule.earlierChoice("logo", false, false))
        assertEquals("they contradict: the page in use (Classic) wins", true, ClockRule.earlierChoice("both", false, false))
        assertEquals("they contradict: the page in use (Material You) wins", false, ClockRule.earlierChoice("both", false, true))
    }

    @Test fun unchosenKeepsEachPagesDefault() {
        val p = NewTabPrefs(Mem())
        p.adoptClock("a", materialYouClock = true, materialYouInUse = false)
        assertNull("Material You then shows its clock", p.clock("a")); assertEquals("the Classic top is the default: logo and clock", "both", p.head("a"))
    }

    @Test fun aChoiceOnEitherPageAppliesToBothAndKeepsTheLogo() {
        val p = NewTabPrefs(Mem())
        p.setClock("a", true); assertEquals("both", p.head("a"))           // switched on from Material You
        p.setClock("a", false); assertEquals("logo", p.head("a"))
        p.setHead("a", "clock"); assertEquals(true, p.clock("a"))          // chosen on Classic
        p.setClock("a", false); assertEquals("the logo stays hidden", "none", p.head("a"))
        p.setClock("a", true); assertEquals("clock", p.head("a"))
        p.setHead("a", "logo"); assertEquals(false, p.clock("a"))
        assertNull("another profile has not chosen", p.clock("b"))
        p.forget("a"); assertNull(p.clock("a"))
    }

    @Test fun anEarlierChoiceIsTakenOverOnce() {
        val kv = Mem(); kv.put("nt_head_a", "both")
        val p = NewTabPrefs(kv)
        p.adoptClock("a", materialYouClock = true, materialYouInUse = true)
        assertEquals(true, p.clock("a"))
        p.setClock("a", false); p.adoptClock("a", materialYouClock = true, materialYouInUse = true)
        assertEquals("never taken over again", false, p.clock("a")); assertEquals("logo", p.head("a"))
    }
}
