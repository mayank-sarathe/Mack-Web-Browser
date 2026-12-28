package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSearchTest {
    private val engines = SearchEngines.BUILT_IN
    private val engine = engines.first { it.id == SearchEngines.DEFAULT_ID }

    @Test fun theMicIsOffByDefaultAndNeverInAPrivateTab() {
        assertFalse(VoiceSearch.DEFAULT_ON)
        assertTrue(VoiceSearch.micOffered(enabled = true, focused = true, textEmpty = true, privateTab = false))
        assertFalse(VoiceSearch.micOffered(enabled = false, focused = true, textEmpty = true, privateTab = false))
        assertFalse(VoiceSearch.micOffered(enabled = true, focused = false, textEmpty = true, privateTab = false))
        assertFalse(VoiceSearch.micOffered(enabled = true, focused = true, textEmpty = false, privateTab = false))
        assertFalse(VoiceSearch.micOffered(enabled = true, focused = true, textEmpty = true, privateTab = true))
    }

    @Test fun theScanButtonNeedsACameraAndAnEmptyFocusedBar() {
        assertTrue(VoiceSearch.scanOffered(focused = true, textEmpty = true, hasCamera = true))
        assertFalse(VoiceSearch.scanOffered(focused = true, textEmpty = true, hasCamera = false))
        assertFalse(VoiceSearch.scanOffered(focused = true, textEmpty = false, hasCamera = true))
        assertFalse(VoiceSearch.scanOffered(focused = false, textEmpty = true, hasCamera = true))
    }

    @Test fun spokenWordsSearchOrOpenAWebPageOnly() {
        assertEquals(engine.urlFor("weather today"), VoiceSearch.target(" weather today ", null, engine, engines))
        assertEquals("https://example.com", VoiceSearch.target("example.com", null, engine, engines))
        assertTrue(VoiceSearch.target("mack://settings", null, engine, engines)!!.startsWith("https://"))
        assertNull(VoiceSearch.target("  ", null, engine, engines))
        assertNull(VoiceSearch.target(null, null, engine, engines))
    }

    @Test fun aPickedEngineSearchesForTheWords() {
        val chip = engines.last()
        assertEquals(chip.urlFor("example.com"), VoiceSearch.target("example.com", chip, engine, engines))
        assertNull(VoiceSearch.target(" ", chip, engine, engines))
    }
}
