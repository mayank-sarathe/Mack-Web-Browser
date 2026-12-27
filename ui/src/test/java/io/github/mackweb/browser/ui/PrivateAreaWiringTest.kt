package io.github.mackweb.browser.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Private tabs are set up and managed inside the private area; Settings only opens it. */
class PrivateAreaWiringTest {
    private fun read(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()

    @Test fun settingsShowsNoChoiceOfTheLock() {
        val s = read("SettingsPage.kt")
        for (word in listOf("PrivateLockSettings", "lockWhen", "onClose", "biometric", "passcode", "LOCK_NOW", "SETTING_NOTE")) {
            assertFalse(word, s.contains(word))
        }
        assertTrue(s.contains("openPrivateTabs"))
    }

    @Test fun bothLayoutsAndBothMenusHaveTheActions() {
        for (f in listOf("MobileTabGrid.kt", "TabSwitcher.kt")) assertTrue(f, read(f).contains("privateActions(context, kit,"))
        for (f in listOf("MainMenu.kt", "MobileMenuSheet.kt")) assertTrue(f, read(f).contains("privateRows().forEach"))
    }
}
