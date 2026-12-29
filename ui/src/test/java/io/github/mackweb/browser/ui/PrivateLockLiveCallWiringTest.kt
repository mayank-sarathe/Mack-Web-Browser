package io.github.mackweb.browser.ui

import java.io.File
import io.github.mackweb.browser.engine.PrivateLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A locked private tab's call or share can be ended from the lock screen and the notification, and neither shows the page. */
class PrivateLockLiveCallWiringTest {
    private fun read(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()
    private fun share(name: String) = File("../screenshare/src/main/java/io/github/mackweb/browser/screenshare/$name").readText()
    private val cover by lazy { read("PrivateTabLock.kt").substringAfter("private fun showCover()").substringBefore("private fun hideCover()") }

    @Test fun theLockScreenOffersThemOnlyForLockedLiveTabs() {
        assertTrue(cover.contains("PrivateLock.liveActions(model.tabs.any { hides(it) && onCall(it) }, sharingTab()?.let(::hides) == true)"))
        assertTrue(cover.contains("endCalls(::hides) else stopSharing()"))
        assertTrue("redrawn when a call or share ends", cover.contains("running, live)"))
    }

    @Test fun theyAskForNoPasscodeAndDoNotUnlock() {
        val enders = cover.substringAfter("val enders").substringBefore("(listOf(unlock)")
        for (word in listOf("unlock", "authenticate", "askPasscode", "onUnlocked", "release(")) assertFalse(word, enders.contains(word))
    }

    @Test fun theLockScreenSaysNothingAboutThePage() {
        for (word in listOf(".title", ".url", "favicon", "thumb", "origin")) assertFalse(word, cover.contains(word))
    }

    @Test fun theChromeConnectsTheLockAndTheShare() {
        val c = read("BrowserComponent.kt")
        for (line in listOf("share.isLocked = privateLock::hides", "privateLock.onCall = share::inCall", "privateLock.endCalls = share::endCalls",
            "privateLock.sharingTab = { share.sharingTab }", "privateLock.stopSharing = share::stop")) assertTrue(line, c.contains(line))
        assertTrue(read("BrowserView.kt").contains("c.share.close()"))
    }

    @Test fun endingACallUnloadsALockedTab() {
        val end = share("ScreenShareController.kt").substringAfter("fun endCalls(").substringBefore("fun close()")
        assertTrue(end.contains("if (isLocked(tab)) tab.sleep() else tab.reload()"))
        assertTrue("a sharing tab refuses to sleep", end.indexOf("updateCall(tab)") < end.indexOf("tab.sleep()"))
        assertTrue(end.contains("end(notifyPage = true)"))
    }

    @Test fun bothNotificationsHaveTheAction() {
        assertTrue(share("CaptureService.kt").contains("Builder(null, getString(R.string.call_end), end)"))
        assertEquals(PrivateLock.END_CALL, shareEnglish("call_end"))
        assertTrue(share("ProjectionService.kt").contains("Builder(null, getString(R.string.share_stop), stop)"))
        assertEquals(PrivateLock.STOP_SHARING, shareEnglish("share_stop"))
        for (f in listOf("CaptureService.kt", "ProjectionService.kt")) {
            val s = share(f)
            assertTrue(f, s.contains("PendingIntent.getService(") && s.contains("FLAG_IMMUTABLE"))
            assertFalse("no page in the notification: $f", s.contains("origin"))
        }
    }

    private fun shareEnglish(name: String): String =
        Regex("<string name=\"$name\">([^<]*)</string>").find(java.io.File("../screenshare/src/main/res/values/strings_share.xml").readText())!!.groupValues[1]
}
