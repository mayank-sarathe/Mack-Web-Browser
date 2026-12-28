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
        assertTrue(moment.contains("!tourDone() || guide.isOpen || session.profiles.isGuest || tab.isPrivate"))
        assertEquals("one way in", 1, Regex("\\.used\\(usageState\\(\\)\\)").findAll(overlay).count())
        assertTrue(ui("BrowserView.kt").contains("if (!tab.isPrivate) post { overlays.usageMoment() }"))
    }

    @Test fun nothingIsCountedBeforeTheGuideIsFinishedOrSkipped() {
        val done = overlay.substringAfter("private fun tourDone() =").substringBefore("\n\n")
        assertTrue(done.contains("PrefKeys.ONBOARDED, false") && done.contains("PrefKeys.ONBOARDED_V2, false"))
        assertTrue("an interrupted guide is not a finished one", done.contains("prefs.getString(PrefKeys.SETUP_STEP, null) == null"))
    }

    @Test fun thereIsNoPopUpAndOnlyTheFinishButtonAsksAndroid() {
        assertTrue(!File("src/main/java/io/github/mackweb/browser/ui/UsageNotice.kt").exists())
        val view = ui("SetupGuideView.kt")
        assertTrue(view.contains("if (move == GuideNav.Move.NEXT && leaving.id == SetupGuide.DONE) SetupGuide.permissionsWanted(env, switchedOff) else emptyList()"))
        assertEquals(1, Regex("host\\.requestSetupPermissions").findAll(view).count())
        assertTrue(view.contains("if (usage) host.usageOn else r.toggle !in switchedOff"))
    }

    @Test fun theSwitchTheViewerAndTheJobAreThere() {
        val settings = ui("SettingsPage.kt")
        assertTrue(settings.contains("\"Send anonymous usage counts\"") && settings.contains("host.showUsageCounts()"))
        assertTrue(File("../app/src/main/AndroidManifest.xml").readText().contains("io.github.mackweb.browser.ui.UsageCountsJob"))
    }
}
