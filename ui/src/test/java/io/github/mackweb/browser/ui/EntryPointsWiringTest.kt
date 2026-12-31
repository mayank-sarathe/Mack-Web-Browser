package io.github.mackweb.browser.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Share, "Search with Mack", web search, the QR code and the Home screen shortcut. */
class EntryPointsWiringTest {
    private fun read(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()
    private fun app(path: String) = File("../app/src/main/$path").readText()

    @Test fun textFromOtherAppsNeverOpensAPrivateTab() {
        val v = read("BrowserView.kt")
        val handler = v.substringAfter("fun handleIntent(intent: Intent?)").substringBefore("fun openTodo")
        assertTrue(handler.contains("val link = linkOf(intent) ?: return false") && handler.contains("val tab = tabs.openTab(link)\n"))
        assertFalse(handler.contains("private = true"))
        assertFalse(handler.contains("privateLock"))
        assertFalse(handler.contains("privateGate"))
    }

    @Test fun theEntryActivityTakesTheThreeActionsAndPassesOnlyText() {
        val manifest = app("AndroidManifest.xml")
        for (a in listOf("SEND", "PROCESS_TEXT", "WEB_SEARCH")) assertTrue(a, manifest.contains("android.intent.action.$a\""))
        val entry = app("java/io/github/mackweb/browser/EntryActivity.kt")
        assertTrue(entry.contains("IncomingIntent.read("))
        assertFalse(entry.contains("intent.data"))
        assertFalse(entry.contains("putExtras"))
    }

    @Test fun bothMenusOfferThePageActions() {
        for (f in listOf("MainMenu.kt", "MobileMenuSheet.kt")) assertTrue(f, read(f).contains("pageRows().forEach"))
        assertTrue(read("BrowserView.kt").contains("menu.pageRows = pageRows; mobileMenu.pageRows = pageRows"))
    }

    @Test fun theQrCodeDoesNotStayAboveTheLock() {
        val v = read("BrowserView.kt")
        assertTrue(v.substringAfter("c.privateLock.closeOverlays = {").substringBefore("c.orientation.start()").contains("c.pageEntry.dismiss()"))
        assertTrue(v.substringAfter("fun onStop()").substringBefore("fun onOwnScreenResult").contains("c.pageEntry.dismiss()"))
        assertTrue(read("PageEntryMenu.kt").contains("FLAG_SECURE"))
        assertTrue(read("PageEntryMenu.kt").contains("canAddToHome(url, false, private, profiles.isGuest)"))
    }
}
