package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class TabTitlesCodecTest {
    @Test fun titlesStayOnTheirOwnLine() {
        val saved = TabTitlesCodec.encode(listOf("One", "", "Two\nlines\r", "Four"))
        assertEquals(listOf("One", "", "Two lines ", "Four"), TabTitlesCodec.decode(saved, 4))
    }

    @Test fun aSessionSavedWithoutTitlesGivesEmptyOnes() = assertEquals(listOf("", ""), TabTitlesCodec.decode(null, 2))
}
