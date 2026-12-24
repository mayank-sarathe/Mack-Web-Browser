package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test

class StartPageChipsTest {
    @Test fun grantedIsReadyWhateverElseIsTrue() {
        assertEquals(PermState.READY, PermissionChip.state(granted = true, requestedBefore = true, showRationale = false))
        assertEquals(PermState.READY, PermissionChip.state(true, false, true))
    }
    @Test fun neverAskedOrRationaleAvailableAsksFirst() {
        assertEquals(PermState.ASKS_FIRST, PermissionChip.state(false, requestedBefore = false, showRationale = false)) // fresh install
        assertEquals(PermState.ASKS_FIRST, PermissionChip.state(false, requestedBefore = true, showRationale = true)) // denied once, Android will still ask
    }
    @Test fun deniedWithoutRationaleAfterAskingIsBlocked() {
        assertEquals(PermState.BLOCKED, PermissionChip.state(false, requestedBefore = true, showRationale = false))
    }
    @Test fun backingOutOfTheDialogIsNotAPermanentDenial() {
        assertFalse(PermissionChip.deniedForGood(false, rationaleBefore = false, rationaleAfter = false, instant = false)) // dismissed with Back
        assertFalse(PermissionChip.deniedForGood(false, false, true, false)) // first "Don't allow": Android will still ask
        assertTrue(PermissionChip.deniedForGood(false, rationaleBefore = true, rationaleAfter = false, instant = false)) // second "Don't allow"
        assertTrue(PermissionChip.deniedForGood(false, false, false, instant = true)) // Android showed no dialog at all
        assertFalse(PermissionChip.deniedForGood(true, true, false, true))
    }
    @Test fun labelsMatchTheThreeStates() {
        assertEquals("Camera ready", PermissionChip.label("Camera", PermState.READY))
        assertEquals("Camera asks first", PermissionChip.label("Camera", PermState.ASKS_FIRST))
        assertEquals("Microphone blocked", PermissionChip.label("Microphone", PermState.BLOCKED))
    }
    @Test fun grantedNoteIsHonestAboutSiteAsking() {
        assertEquals("Android camera permission granted. Sites still ask before accessing the camera.", PermissionChip.grantedNote("camera"))
        assertTrue(PermissionChip.blockedNote("microphone").contains("Open App Settings"))
    }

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
        assertEquals(StartChip.GPC, StartChip.parse("chip:gpc")); assertEquals(StartChip.CAMERA, StartChip.parse("chip:camera"))
        assertEquals(StartChip.MICROPHONE, StartChip.parse("chip:mic")); assertEquals(StartChip.MACKDEX, StartChip.parse("chip:mackdex"))
        assertNull(StartChip.parse("chip:other")); assertNull(StartChip.parse("page:shields"))
        StartChip.values().forEach { assertEquals(it, StartChip.parse(it.message)) }
    }
}
