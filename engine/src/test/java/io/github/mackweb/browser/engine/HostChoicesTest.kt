package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostChoicesTest {
    @Test fun aPrivateChoiceIsNeverSavedNorSeenByNormalTabs() {
        val c = HostChoices<String>()
        c.set("a.example", "OFF", "STANDARD", private = true)
        assertEquals("OFF", c.get("a.example", private = true))
        assertNull(c.get("a.example", private = false))
        assertTrue(c.saved.isEmpty())
    }

    @Test fun aPrivateTabStartsFromTheSavedChoiceAndCanOverrideItWithoutChangingIt() {
        val c = HostChoices<String>()
        c.set("a.example", "OFF", "STANDARD", private = false)
        assertEquals("OFF", c.get("a.example", private = true))
        // back to the default, in the private tab only: it has to be remembered, or the saved "OFF" would show through
        c.set("a.example", "STANDARD", "STANDARD", private = true)
        assertEquals("STANDARD", c.get("a.example", private = true))
        assertEquals("OFF", c.get("a.example", private = false))
        // and choosing the saved value again drops the private copy
        c.set("a.example", "OFF", "STANDARD", private = true)
        c.set("a.example", "STRICT", "STANDARD", private = false)
        assertEquals("STRICT", c.get("a.example", private = true))
    }

    @Test fun aChoiceThatOnlyRepeatsTheFallbackIsDropped() {
        val c = HostChoices<Boolean>()
        c.set("a.example", true, true, private = false)
        c.set("b.example", false, false, private = true)
        assertTrue(c.hosts().isEmpty())
    }

    @Test fun removeAndClearEmptyBothLayers() {
        val c = HostChoices<Boolean>()
        c.set("a.example", true, false, private = false)
        c.set("b.example", true, false, private = true)
        assertEquals(setOf("a.example", "b.example"), c.hosts())
        assertEquals(2, c.values().size)
        c.remove("b.example")
        assertFalse("b.example" in c.hosts())
        c.clear()
        assertTrue(c.hosts().isEmpty())
    }
}
