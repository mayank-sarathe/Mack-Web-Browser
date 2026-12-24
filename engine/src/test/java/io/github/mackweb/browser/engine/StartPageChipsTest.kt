package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test

class StartPageChipsTest {
    @Test fun helperStateFromInstallAndSignature() {
        assertEquals(HelperState.READY, HelperState.of(installed = true, trusted = true))
        assertEquals(HelperState.UNTRUSTED, HelperState.of(true, false))
        assertEquals(HelperState.MISSING, HelperState.of(false, false))
        assertEquals(HelperState.MISSING, HelperState.of(false, true)) // not installed beats any signature answer
    }
    @Test fun mackDexChipLabels() {
        assertEquals("MackDex connected", MackDexChip.label(HelperState.READY))
        assertEquals("MackDex untrusted", MackDexChip.label(HelperState.UNTRUSTED))
        assertEquals("Get MackDex", MackDexChip.label(HelperState.MISSING))
    }
    @Test fun installedAndTrustedModalIsHonestAboutWorkMode() {
        val idle = MackDexChip.modal(HelperState.READY, workModeActive = false)
        assertEquals("Installed & trusted \u00b7 Work Mode IPC ready \u00b7 FrameService screen sharing ready", idle.status)
        assertTrue(idle.headline!!.contains("not opened from it") && idle.headline!!.contains("Nothing is being streamed"))
        assertEquals("Open MackDex", idle.primary); assertEquals("Close", idle.secondary); assertEquals(MackDexModal.Action.OPEN_MACKDEX, idle.primaryAction)
        assertTrue(idle.bullets.size in 3..4)
        assertTrue(MackDexChip.modal(HelperState.READY, true).headline!!.contains("opened from MackDex Work Mode"))
    }
    @Test fun untrustedModalOffersTheOfficialDownloadNotLaunch() {
        val m = MackDexChip.modal(HelperState.UNTRUSTED, false)
        assertEquals(MackDexModal.Action.DOWNLOAD, m.primaryAction); assertTrue(m.status!!.contains("not signed with the same key"))
    }
    @Test fun standaloneConversionModalHasFourBulletsAndTheRealUrl() {
        val m = MackDexChip.modal(HelperState.MISSING, false)
        assertEquals("Download MackDex", m.primary); assertEquals("Maybe later", m.secondary); assertEquals(MackDexModal.Action.DOWNLOAD, m.primaryAction)
        assertEquals(4, m.bullets.size)
        assertTrue(m.bullets[0].contains("desktop workspace and taskbar")); assertTrue(m.bullets[1].contains("Work Mode"))
        assertTrue(m.bullets[2].contains("FrameService") && m.bullets[2].contains("consent")); assertTrue(m.bullets[3].contains("freeform"))
        assertEquals("https://github.com/mayank-sarathe/MackDex/releases", MackDexChip.DOWNLOAD_URL)
        assertEquals("io.github.mackdex", MackDexChip.PACKAGE)
    }

    @Test fun gpcPopoverStatesTheRealScopeAndLimits() {
        val sends = GpcInfo.SENDS.joinToString(" "); val limits = GpcInfo.LIMITS.joinToString(" ")
        assertTrue(sends.contains("Sec-GPC: 1") && sends.contains("main-frame") && sends.contains("navigator.globalPrivacyControl = true"))
        listOf("sub-resources", "redirects", "form POSTs", "back/forward", "X-Requested-With: io.github.mackweb.browser", "WebView limitation").forEach { assertTrue(it, limits.contains(it)) }
        assertEquals("page:settings:privacy", GpcInfo.SETTINGS_ROUTE)
        assertEquals(InternalPage.SETTINGS to "privacy", PageRoutes.parse(GpcInfo.SETTINGS_ROUTE))
    }

    @Test fun chipMessagesParseAndRejectUnknownOnes() {
        assertEquals(StartChip.GPC, StartChip.parse("chip:gpc")); assertEquals(StartChip.MACKDEX, StartChip.parse("chip:mackdex"))
        assertEquals(2, StartChip.values().size)
        assertNull(StartChip.parse("chip:camera")); assertNull(StartChip.parse("chip:mic")); assertNull(StartChip.parse("chip:other")); assertNull(StartChip.parse("page:shields"))
        StartChip.values().forEach { assertEquals(it, StartChip.parse(it.message)) }
    }
}
