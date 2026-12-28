package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageTranslateTest {
    private val supported = listOf("de", "en", "fr", "he", "hi", "id", "nb", "tl", "zh-Hans", "zh-Hant")

    @Test fun tagsAndOldCodesBecomeModelLanguages() {
        assertEquals("zh-Hans", PageTranslate.language("zh-CN", supported))
        assertEquals("zh-Hans", PageTranslate.language("zh", supported))
        assertEquals("zh-Hant", PageTranslate.language("zh-TW", supported))
        assertEquals("zh-Hant", PageTranslate.language("zh-Hant-HK", supported))
        assertEquals("he", PageTranslate.language("iw", supported))
        assertEquals("nb", PageTranslate.language("no", supported))
        assertEquals("fr", PageTranslate.language(" FR ", supported))
        assertNull(PageTranslate.language("und", supported))
        assertNull(PageTranslate.language("", supported))
        assertNull(PageTranslate.language(null, supported))
    }

    @Test fun whatThePageDeclaresComesBeforeItsText() {
        assertEquals("en", PageTranslate.source("en", "fr", supported))
        assertEquals("de", PageTranslate.source("de-AT", null, supported))
        assertEquals("fr", PageTranslate.source("", "fr", supported))
        assertEquals("fr", PageTranslate.source("und", "fr", supported))
        assertNull(PageTranslate.source("la", "fr", supported))
        assertNull(PageTranslate.source("", null, supported))
    }

    @Test fun targetFallsBackToTheDeviceThenEnglish() {
        assertEquals("hi", PageTranslate.target("hi", "de", supported))
        assertEquals("de", PageTranslate.target(null, "de", supported))
        assertEquals("en", PageTranslate.target("xx", "yy", supported))
    }

    @Test fun sampleTakesTheLongestTextUpToTheLimit() {
        val sample = PageTranslate.sample(listOf("Home", "a much longer sentence of the article", "Menu"), 20)
        assertEquals("a much longer senten", sample)
    }

    @Test fun translationsCannotLeaveTheirString() {
        assertEquals("\"a\\\"b\\\\c\\u000a\\u003c/script>\\u2028\"", PageTranslate.quote("a\"b\\c\n</script>\u2028"))
        val js = PageTranslate.apply(3, 5, listOf("x\");alert(1);//", null), true)
        assertTrue(js.contains("[\"x\\\");alert(1);//\",null]"))
        assertTrue(js.contains("s.id!==3"))
        assertTrue(!js.contains("innerHTML"))
    }

    @Test fun collectingIsCappedAndSkipsWhatIsNotToBeTranslated() {
        val js = PageTranslate.collect(7)
        for (part in listOf("id:7", "texts.length<${PageTranslate.MAX_BLOCKS}", "total<${PageTranslate.MAX_PAGE_CHARS}", "[translate=no]", "textarea", "input", "checkVisibility"))
            assertTrue(part, js.contains(part))
    }

    @Test fun showingTheOriginalAndTheTranslationAreOpposites() {
        assertTrue(PageTranslate.show(1, true).contains("n.nodeValue=s.from[i]"))
        assertTrue(PageTranslate.show(1, false).contains("n.nodeValue=s.to[i]"))
    }
}
