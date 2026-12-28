package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Clearing history and "Forget this site" leave no icon file or miss note that names a visited host. */
class FaviconForgetTest {
    @get:Rule val tmp = TemporaryFolder()
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private fun cache() = FaviconCache(tmp.root)
    private fun onDisk() = tmp.root.listFiles().orEmpty().map { it.name }.sorted()
    private fun filled() = cache().also { c ->
        listOf("www.saved.example", "visited.example", "mail.visited.example", "other.example").forEach { c.put(it, png, IconRank.TAB) }
        c.markMissed("noicon.example"); c.markMissed("saved.example.org")
    }

    @Test fun clearingKeepsOnlyTheSavedHosts() {
        val c = filled()
        c.keepOnly(listOf("saved.example", "WWW.saved.example.org"))
        assertEquals(listOf("saved.example.org.miss", "saved.example~1.img"), onDisk())
        assertNull(c.peek("visited.example")) // gone from memory too
        assertNotNull(c.peek("saved.example"))
        assertFalse(c.recentlyMissed("noicon.example"))
        assertNull(cache().peek("other.example"))
    }

    @Test fun withNothingSavedNothingIsLeft() {
        filled().keepOnly(emptyList())
        assertTrue(onDisk().isEmpty())
    }

    @Test fun forgettingASiteTakesItsSubdomainsAndNothingElse() {
        val c = filled()
        c.forgetSite("visited.example", emptyList())
        assertNull(c.peek("visited.example")); assertNull(c.peek("mail.visited.example"))
        assertNotNull(c.peek("other.example")); assertNotNull(c.peek("saved.example"))
        assertTrue(c.recentlyMissed("noicon.example"))
        assertFalse(onDisk().any { "visited" in it })
    }

    @Test fun aSavedHostOfTheForgottenSiteKeepsItsIcon() {
        val c = filled()
        c.forgetSite("visited.example", listOf("mail.visited.example"))
        assertNull(c.peek("visited.example")); assertNotNull(c.peek("mail.visited.example"))
    }

    @Test fun anIconFetchedBeforeTheClearIsNotWrittenAfterIt() {
        val c = cache()
        val since = c.age
        c.keepOnly(emptyList())
        assertFalse(c.put("late.example", png, IconRank.TAB, since))
        c.markMissed("late-miss.example", since)
        assertTrue(onDisk().isEmpty())
        assertTrue(c.put("new.example", png, IconRank.TAB)) // what comes after is stored as before
    }
}
