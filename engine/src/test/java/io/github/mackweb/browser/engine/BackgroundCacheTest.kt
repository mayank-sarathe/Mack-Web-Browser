package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackgroundCacheTest {
    private val background = ArrayDeque<Runnable>()
    private val main = ArrayDeque<Runnable>()
    private val cache = BackgroundCache<String, String>(2, "", { background.addLast(it) }, { main.addLast(it) })
    private var builds = 0
    private var told = ArrayList<String>()

    private fun get(key: String, who: Any = 1) = cache.get(key, who, { builds++; "css of $key" }) { told += "$who:$key" }
    private fun finish() { while (background.isNotEmpty()) background.removeFirst().run(); while (main.isNotEmpty()) main.removeFirst().run() }

    @Test fun nothingIsBuiltOnTheAskingThreadAndOneBuildServesEveryAsker() {
        assertNull(get("a")); assertNull(get("a")); assertNull(get("a", 2))
        assertEquals(0, builds)
        finish()
        assertEquals(1, builds)
        assertEquals("one answer per asker", listOf("1:a", "2:a"), told)
        assertEquals("css of a", get("a")); assertEquals(1, builds)
    }

    @Test fun anotherKeyNeverGetsAnOldValueAndOnlyTheLastOnesAreKept() {
        get("a"); finish()
        assertNull(get("b")); finish()
        get("c"); finish()
        assertNull("the oldest went", get("a"))
    }

    @Test fun aBuildThatFailsIsNotRepeatedForEver() {
        cache.get("x", 1, { error("no engine") }) {}
        finish()
        assertEquals("", cache.get("x", 1, { error("again") }) {})
    }
}
