package io.github.mackweb.browser.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one-time removal of what deleted profiles left: what it asks before it removes anything, and in which order. */
class OrphanCleanupWiringTest {
    private fun ui(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()
    private val sweep = ui("ProfileSession.kt").substringAfter("private fun removeOldLeftovers()").substringBefore("/** Bookmarks, history, saved pages and cookies")

    @Test fun nothingIsRemovedWithoutAReliableProfileList() {
        assertTrue(sweep.indexOf("?: return") in 0 until sweep.indexOf("OrphanProfiles.find("))
        assertTrue("the file and its backup, not what the app made of them", sweep.contains("text(\"profiles.json\"), text(\"profiles.json.bak\")"))
        assertTrue(sweep.contains("known + profiles.all().map { it.id }"))
        assertTrue("done only after the work", sweep.indexOf("for (id in gone)") < sweep.indexOf("putBoolean(PrefKeys.ORPHANS_REMOVED, true)"))
    }

    @Test fun theStoreThatMarksTheIdGoesLast() {
        assertTrue(sweep.indexOf("engine.deleteProfile(") < sweep.indexOf("deleteSharedPreferences(\"browser_data\$suffix\")"))
        assertTrue(sweep.indexOf("forgetStored(id)") < sweep.indexOf("deleteSharedPreferences(\"browser_data\$suffix\")"))
    }

    @Test fun theNamesItChecksAreTheNamesTheAppWrites() {
        assertEquals("session_urls" to "session_index", PrefKeys.SESSION to PrefKeys.INDEX)
        assertEquals("session_groups" to "link_offer_declined_", PrefKeys.GROUPS to PrefKeys.LINK_OFFER_DECLINED)
        assertEquals(listOf("close_clears_history", "close_clears_tabs", "close_clears_cookies"), listOf(PrefKeys.CLOSE_CLEARS_HISTORY, PrefKeys.CLOSE_CLEARS_TABS, PrefKeys.CLOSE_CLEARS_COOKIES))
        assertTrue(ui("ProfileSession.kt").contains("\"drive_sync_\$id\""))
        assertTrue(ui("AccountSessionManager.kt").contains("\"web_accounts_\$profileId\""))
        assertTrue(ui("BrowserStore.kt").contains("\"browser_data\$suffix\""))
        assertTrue(ui("SqliteHistory.kt").contains("\"history\$suffix.db\""))
        assertTrue(ui("SiteStore.kt").contains("\"site_settings\$suffix\""))
        assertTrue(ui("SavedPageStore.kt").contains("\"saved_pages\$suffix\""))
        assertTrue(ui("TabStateStore.kt").contains("\"tabstate/profile\$suffix\""))
        assertTrue(ui("PrivateSessionStore.kt").contains("\"private_tabs\$suffix.bin\""))
    }
}
