package io.github.mackdex.browser.engine

import org.junit.Assert.*
import org.junit.Test

class SearchEnginesTest {
    private val all = SearchEngines.BUILT_IN + SearchEngine("c1", "YouTube", "@yt", "https://www.youtube.com/results?search_query=%s")

    @Test fun builtInsHaveOnePlaceholderAndUniqueKeywords() {
        SearchEngines.BUILT_IN.forEach { assertTrue(it.name, SearchEngines.isValidTemplate(it.template)) }
        assertEquals(all.size, all.map { it.keyword }.toSet().size)
    }
    @Test fun urlEncodesTheQuery() {
        assertEquals("https://www.google.com/search?q=cats+%26+dogs", all.first { it.id == "google" }.urlFor("cats & dogs"))
    }
    @Test fun bangParsing() {
        val b = SearchEngines.parseBang("@g kotlin flow", all)!!
        assertEquals("google", b.engine.id); assertEquals("kotlin flow", b.query)
        assertEquals("youtube", SearchEngines.parseBang("@YT  lofi  ", all)!!.engine.name.lowercase())
        assertNull(SearchEngines.parseBang("@zz hello", all))
        assertNull(SearchEngines.parseBang("@g", all))       // no space yet: not a bang
        assertNull(SearchEngines.parseBang("hello @g", all))
    }
    @Test fun chipAppearsOnlyAfterTheSpace() {
        assertNull(SearchEngines.chipTrigger("@g", all))
        assertEquals("google", SearchEngines.chipTrigger("@g ", all)?.id)
        assertNull(SearchEngines.chipTrigger("@g x ", all))
    }
    @Test fun keywordAndTemplateValidation() {
        assertEquals("@yt", SearchEngines.normalizeKeyword("YT")); assertEquals("@a1", SearchEngines.normalizeKeyword("@a1"))
        assertNull(SearchEngines.normalizeKeyword("a b")); assertNull(SearchEngines.normalizeKeyword("@"))
        assertFalse(SearchEngines.isValidTemplate("https://x.com/?q=")); assertFalse(SearchEngines.isValidTemplate("javascript:%s"))
        assertFalse(SearchEngines.isValidTemplate("https://x.com/%s/%s"))
    }
    @Test fun resolveInputUsesEngineAndBangs() {
        val g = all.first { it.id == "google" }
        assertEquals("https://www.google.com/search?q=hello+world", UrlPolicy.resolveInput("hello world", g, all))
        assertEquals("https://search.brave.com/search?q=privacy", UrlPolicy.resolveInput("@b privacy", g, all))
        assertEquals("https://example.com/path", UrlPolicy.resolveInput("example.com/path", g, all))
        assertEquals("https://www.google.com/search?q=javascript%3Aalert%281%29", UrlPolicy.resolveInput("javascript:alert(1)", g, all))
        assertEquals("https://duckduckgo.com/?q=hi", UrlPolicy.resolveInput("hi"))
    }
}
