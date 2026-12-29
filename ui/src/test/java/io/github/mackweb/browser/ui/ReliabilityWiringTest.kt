package io.github.mackweb.browser.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ReliabilityWiringTest {
    private fun read(path: String) = File("../$path").readText()
    private fun ui(name: String) = read("ui/src/main/java/io/github/mackweb/browser/ui/$name")
    private val webview = "engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/"
    private val manifest = read("app/src/main/AndroidManifest.xml")

    @Test fun theAppAndTheRetryJobAreDeclared() {
        assertTrue(manifest.contains("android:name=\".MackApp\""))
        assertTrue(Regex("<service[^>]*ui.DeviceSyncJob\"[^>]*exported=\"false\"[^>]*BIND_JOB_SERVICE[^>]*/>").containsMatchIn(manifest))
        assertTrue(read("app/src/main/java/io/github/mackweb/browser/MackApp.kt").contains("if (!android.os.Process.isIsolated()) CrashReports.install"))
    }

    @Test fun theListIsQueuedBeforeTheUploadOnLeavingAndDroppedBeforeADelete() {
        val s = ui("DeviceSync.kt")
        assertTrue(s.indexOf("queueRetry(mine)") in 0 until s.indexOf("run(deliver = false)"))
        assertTrue(Regex("dropPending\\(id\\)[^\\n]*\\n\\s*withDrive\\(\\{ DeviceRounds.removeDevice").containsMatchIn(s))
        assertTrue(s.contains("if (token == null && err == DriveSync.NEEDS_CONSENT) dropPending(id)"))
        assertTrue(ui("BrowserComponent.kt").contains("DeviceSync.followRemoval(app, it.id, removal)"))
    }

    @Test fun theBackgroundTryShowsNothingAndOpensNoTab() {
        val job = ui("DeviceSyncJob.kt")
        assertTrue(job.contains("DriveSync.authorizeQuietly"))
        for (no in listOf("Toast", "Dialog", "openTab", "startActivity", "startIntentSender")) assertFalse(no, job.contains(no))
    }

    @Test fun aFramesMessageOnlySetsATime() {
        val bridge = read(webview + "FrameAudioBridge.kt")
        assertTrue(bridge.contains("if (!isMainFrame && message.type == WebMessageCompat.TYPE_STRING) beats.message("))
        for (no in listOf("onPageMessage", "TabListener", "evaluateJavascript")) assertFalse(no, bridge.contains(no))
        val tab = read(webview + "WebViewTab.kt")
        assertTrue(tab.contains("frameAudio.install(webView)"))
        assertTrue(tab.contains("|| frameAudio.audible)"))
        val playback = ui("PlaybackController.kt")
        assertTrue(playback.contains("tab.resumeMedia()"))
        assertTrue(playback.contains("tab.pauseMedia()"))
        assertTrue(playback.contains("it.pauseMedia()"))
    }

    @Test fun theCrashLogLeavesTheDeviceOnlyByTheUsersOwnTap() {
        for (name in listOf("CrashRecorder.kt", "CrashLogSection.kt")) for (no in listOf("http://", "https://", "URL(", "HttpURLConnection", "issues/new"))
            assertFalse("$name $no", ui(name).contains(no))
        assertFalse(ui("CrashRecorder.kt").contains("ACTION_SEND"))
        assertTrue(ui("AboutPage.kt").contains("CrashLogSection(context, kit, host, ::open, ::renderContent)"))
        // The GitHub page is opened from one place, the confirmation that says the address carries the log.
        val section = ui("CrashLogSection.kt")
        assertTrue(Regex("\\bopen\\(").findAll(section).count() == 1)
        assertTrue(section.substringAfter("fun confirmReport").substringBefore("fun confirmDelete").contains("open(CrashLog.issueUrl(report(entries)))"))
        assertTrue(read("PRIVACY.md").contains("## Crash log (on your device only)"))
    }

    @Test fun noInjectedNameIsMadeUpPerTab() {
        for (name in listOf("FrameAudioBridge.kt", "WebViewTab.kt")) assertFalse(name, read(webview + name).contains("randomUUID"))
    }

    @Test fun cachedFilesFollowTabsAndClearedData() {
        val tabs = ui("TabController.kt")
        assertTrue("closed, discarded and all closed", Regex("pageGone\\((tab|t)\\)").findAll(tabs).count() >= 3)
        assertTrue(ui("BrowserComponent.kt").contains("tabs.pageGone = { fileUpload.tabClosed(it); shareImage.tabClosed(it) }"))
        assertTrue(ui("BrowserComponent.kt").contains("tabs.cachedFilesCleared = { fileUpload.clear(); shareImage.clear() }"))
        assertTrue(ui("MainMenu.kt").contains("tabs.cachedFilesCleared()"))
        assertTrue(ui("ProfileSession.kt").contains("tabsCtl.cachedFilesCleared()"))
        assertTrue(ui("ShareImage.kt").contains("ImageShare.cookies(page, blocksThirdPartyCookies(tab))"))
    }

    @Test fun theLockDoesNotLoseWhatItMust() {
        val lock = ui("PrivateTabLock.kt")
        assertTrue(lock.substringAfter("private fun release()").substringBefore("private fun dropHeld()").contains("tabs.applyDefaults(t)"))
        assertTrue(lock.substringAfter("private fun unlocked()").substringBefore("// ---- asking").contains("onReleased()"))
        assertTrue(ui("BrowserComponent.kt").contains("privateLock.onReleased = fileUpload::privateUnlocked"))
        assertTrue("a page loaded again is not handed the file", ui("FileUpload.kt").contains("k.tab.view === k.page) k.give() else signals.toast(context.said(UploadFlow.LOST))"))
        val view = ui("BrowserView.kt")
        assertTrue(view.substringAfter("c.privateLock.closeOverlays = {").substringBefore("c.orientation.start()").contains("c.fileUpload.dismissSheet()"))
        assertTrue(view.substringAfter("private fun closeOverlays()").substringBefore("// ---- ShellOps").contains("c.fileUpload.dismissSheet()"))
    }
}
