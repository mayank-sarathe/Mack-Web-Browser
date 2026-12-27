package io.github.mackweb.browser.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Saving a page for offline reading: never from private or guest tabs, file access only in the viewer, gone with the profile. */
class SavedPagesWiringTest {
    private fun read(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()
    private fun webview(name: String) = File("../engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/$name").readText()

    @Test fun privateAndGuestTabsAreOfferedNothing() {
        val action = read("SavePageAction.kt")
        assertTrue(action.contains("if (hidden(tab) || tab.isPrivate || profiles.isGuest) return emptyList()"))
        assertTrue(action.substringAfter("private fun save(tab: EngineTab) {").trimStart().startsWith("if (!SavedPages.canSave(tab.url, tab.isErrorPage, tab.isPrivate, profiles.isGuest)) return"))
        assertTrue(read("PageEntryMenu.kt").contains("saved.rows(hidden)"))
    }

    @Test fun onlyTheViewerMayOpenAFileAndItRunsNothing() {
        val hardening = webview("Hardening.kt")
        assertEquals(1, Regex("allowFileAccess = true").findAll(hardening).count())
        val viewer = hardening.substringAfter("fun hardenArchiveViewer").substringBefore("private const val ARCHIVE_PROFILE")
        for (line in listOf("javaScriptEnabled = false", "blockNetworkLoads = true", "allowFileAccess = true")) assertTrue(line, viewer.contains(line))
        assertFalse(webview("WebViewTab.kt").contains("allowFileAccess"))
        assertFalse(webview("SavedPageViewer.kt").contains("addJavascriptInterface"))
        assertTrue(webview("SavedPageViewer.kt").contains("SavedPages.viewerMayRead("))
    }

    @Test fun savedPagesGoWithTheProfile() {
        val session = read("ProfileSession.kt")
        assertTrue(session.substringAfter("fun removeProfile(").substringBefore("fun clearProfileData(").contains("SavedPageStore(context, suffix).wipe()"))
        assertTrue(session.substringAfter("fun clearProfileData(").substringBefore("fun showCard(").contains("SavedPageStore(context, profiles.suffix(id)).wipe()"))
    }

    @Test fun closingTheTabThrowsTheViewerAway() {
        assertTrue(read("InternalPageViews.kt").contains("InternalPage.SAVED -> saved.close()"))
        assertTrue(read("SavedPagesPage.kt").substringAfter("fun close() {").substringBefore("fun restyle").contains("viewer?.destroy()"))
    }
}
