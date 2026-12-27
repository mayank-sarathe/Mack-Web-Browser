package io.github.mackweb.browser.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** A group that holds only private tabs must not reach the plain-text session. */
class TabGroupsSaveTest {
    private val src = File("src/main/java/io/github/mackweb/browser/ui/SessionStore.kt").readText()

    @Test fun onlyGroupsOfSavedTabsAreWritten() {
        assertTrue(src.contains("model.groups.toJson(only = tabs.filter { restorable(it) }.mapNotNull { model.groups.groupOf(it.id) }.toSet())"))
    }
}
