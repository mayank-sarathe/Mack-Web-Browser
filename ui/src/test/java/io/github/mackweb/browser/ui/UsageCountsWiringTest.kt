package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.UsageShields
import io.github.mackweb.browser.engine.UsageLayout
import io.github.mackweb.browser.shields.ShieldsMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Where the usage counts are plugged in, read from the source. */
class UsageCountsWiringTest {
    private fun ui(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()
    private val overlay = ui("OverlayHost.kt")

    @Test fun theSettingsAreCountedUnderTheirOwnNames() {
        assertEquals(LayoutStyle.entries.map { it.name }, UsageLayout.entries.map { it.name })
        assertEquals(LayoutStyle.entries.drop(1).map { it.key }, UsageLayout.entries.drop(1).map { it.answer })
        assertEquals(ShieldsMode.entries.map { it.name }.sorted(), UsageShields.entries.map { it.name }.sorted())
    }

    @Test fun guestSessionsPrivateTabsAndTheGuideNeverCount() {
        val moment = overlay.substringAfter("fun usageMoment(").substringBefore("\n    }")
        assertTrue(moment.contains("guide.isOpen || session.profiles.isGuest || tab.isPrivate"))
        assertEquals("one way in", 1, Regex("usage\\.offer\\(\\)").findAll(overlay).count())
        assertTrue(ui("BrowserView.kt").contains("if (!tab.isPrivate) post { overlays.usageMoment(openedByLink) }"))
    }

    @Test fun nothingIsCountedWhileTheNoticeIsUpAndBackLeavesItOn() {
        val notice = ui("UsageNotice.kt")
        assertTrue(notice.contains("if (usage.store.noticed) used() else if (!asked) show()"))
        assertTrue(notice.contains("StyledDialog.Btn(\"Turn off\") { usage.setOn(false); changed() }"))
        assertTrue(notice.contains("setOnCancelListener { usage.setOn(true); changed(); used() }"))
    }

    @Test fun theSwitchTheViewerAndTheJobAreThere() {
        val settings = ui("SettingsPage.kt")
        assertTrue(settings.contains("\"Send anonymous usage counts\"") && settings.contains("host.showUsageCounts()"))
        assertTrue(File("../app/src/main/AndroidManifest.xml").readText().contains("io.github.mackweb.browser.ui.UsageCountsJob"))
    }
}
