package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderPrefsTest {
    @Test fun themeFollowsTheAppUntilOneIsChosen() {
        assertEquals(ReaderTheme.DARK, ReaderTheme.of(null, appDark = true))
        assertEquals(ReaderTheme.LIGHT, ReaderTheme.of("nonsense", appDark = false))
        assertEquals(ReaderTheme.SEPIA, ReaderTheme.of("sepia", appDark = true))
        assertEquals(listOf(ReaderTheme.SEPIA, ReaderTheme.DARK, ReaderTheme.LIGHT), ReaderTheme.entries.map { it.next() })
    }
    @Test fun sizeAndSpeedStayInRange() {
        assertEquals(ReaderPrefs.MAX_SIZE, ReaderPrefs.stepSize(ReaderPrefs.MAX_SIZE, 1))
        assertEquals(ReaderPrefs.MIN_SIZE, ReaderPrefs.stepSize(ReaderPrefs.MIN_SIZE, -1))
        assertEquals(21, ReaderPrefs.stepSize(ReaderPrefs.DEFAULT_SIZE, 1))
        assertEquals(1f, ReaderPrefs.rate(7f), 0f)
        assertEquals(0.75f, ReaderPrefs.nextRate(2f), 0f)
        assertEquals(listOf("0.75×", "1×", "1.25×", "1.5×", "2×"), ReaderPrefs.RATES.map { ReaderPrefs.rateLabel(it) })
    }
}

class ReaderTextTest {
    private fun v(name: String, tag: String, quality: Int = 300, network: Boolean = false, installed: Boolean = true) = SpeechVoice(name, tag, quality, network, installed)

    @Test fun shortSentencesAreSpokenTogetherAndEmptyBlocksAreDropped() {
        assertEquals(listOf("One. Two!", "Three?"), ReaderText.pieces(listOf("One.\n  Two!", "  ", "— * —", "Three?")))
    }
    @Test fun noPieceIsLongerThanTheLimitAndNoWordIsLost() {
        val text = "alpha beta gamma delta. " + "epsilon ".repeat(30) + "x".repeat(50) + ". end."
        val pieces = ReaderText.pieces(listOf(text), max = 20)
        assertTrue(pieces.all { it.length <= 20 })
        assertEquals(text.replace(" ", ""), pieces.joinToString("").replace(" ", ""))
    }
    @Test fun hindiAndChineseSentenceEndsSplit() {
        assertEquals(2, ReaderText.pieces(listOf("यह पहला है। यह दूसरा है।"), max = 14).size)
        assertEquals(listOf("第一句。", "第二句。"), ReaderText.pieces(listOf("第一句。第二句。"), max = 5))
    }
    @Test fun onlyOfflineInstalledVoicesAreUsed() {
        val voices = listOf(v("net", "en-US", 500, network = true), v("missing", "en-US", 500, installed = false))
        assertNull(ReaderText.voiceFor(voices, "en", "en-US"))
        assertEquals("local", ReaderText.voiceFor(voices + v("local", "en-GB", 100), "en", "en-US")?.name)
    }
    @Test fun thePageLanguageWinsAndAnotherLanguageIsNeverSubstituted() {
        val voices = listOf(v("en", "en-US"), v("hi", "hi-IN"))
        assertEquals("hi", ReaderText.voiceFor(voices, "hi", "en-US")?.name)
        assertNull(ReaderText.voiceFor(voices, "fr-FR", "en-US"))
        assertEquals("en", ReaderText.voiceFor(voices, "", "en-US")?.name)
        assertEquals("three letters", ReaderText.voiceFor(listOf(v("three letters", "eng")), "en", "en-US")?.name)
    }
    @Test fun countryThenEngineDefaultThenQuality() {
        val voices = listOf(v("us", "en-US", 500), v("in-low", "en-IN", 200), v("in-high", "en-IN", 400), v("gb", "en-GB", 500))
        assertEquals("in-high", ReaderText.voiceFor(voices, "en", "en-IN")?.name)
        assertEquals("in-low", ReaderText.voiceFor(voices, "en", "en-IN", preferred = "in-low")?.name)
        assertEquals("gb", ReaderText.voiceFor(voices, "en-GB", "en-IN")?.name)
        assertEquals("French", ReaderText.languageName("fr", "en-US"))
    }
}

class ReaderScriptTest {
    @Test fun theArticleIsNeverWrittenAsAnHtmlString() {
        val js = ReaderScript.enter("function Readability(){}", ReaderTheme.SEPIA, 19)
        assertFalse(js.contains("innerHTML"))
        assertTrue(js.contains("function Readability(){}"))
        assertTrue(js.contains("background:#f4ecd8"))
    }
    @Test fun restyleCarriesTheThemeAndAClampedSize() {
        val js = ReaderScript.restyle(ReaderTheme.DARK, 99)
        assertTrue(js.contains("color-scheme:dark")); assertTrue(js.contains("font:31px"))
    }
    @Test fun aFragmentIsTheSamePage() {
        assertTrue(ReaderScript.samePage("https://a.example/x", "https://a.example/x#note1"))
        assertFalse(ReaderScript.samePage("https://a.example/x", "https://a.example/y"))
    }
}
