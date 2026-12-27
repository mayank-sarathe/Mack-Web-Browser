package io.github.mackweb.browser.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** Calls in another site's frame are heard, and a share does not outlive Mack's task. */
class LiveMediaWiringTest {
    private fun read(path: String) = File("../$path").readText()
    private val share = "screenshare/src/main/java/io/github/mackweb/browser/screenshare"

    @Test fun aFrameIsHeardOnlyForItsReportAndGetsNoReply() {
        val tab = read("engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/WebViewTab.kt")
        assertTrue(tab.contains("if (!isMainFrame && !b.acceptFromFrame(message.data.orEmpty())) return@addWebMessageListener"))
        assertTrue(tab.contains("if (isMainFrame) replyProxies[b.name] = reply"))
        assertTrue(read("$share/ScreenShareController.kt").contains("acceptFromFrame = { CallBook.isFrameReport(it) }"))
    }

    @Test fun theChromeTellsWhatATabWasGiven() {
        assertTrue(File("src/main/java/io/github/mackweb/browser/ui/BrowserTabListener.kt").readText().contains("share.onMediaGranted(tab,"))
    }

    @Test fun swipingMackAwayStopsTheShare() {
        val s = read("$share/ProjectionService.kt").substringAfter("fun onTaskRemoved(").substringBefore("override fun onDestroy")
        assertTrue(s.contains("TaskRemoval.endsBrowser("))
        assertTrue(s.contains("onStopRequested?.invoke()") && s.contains("teardown(null)"))
    }
}
