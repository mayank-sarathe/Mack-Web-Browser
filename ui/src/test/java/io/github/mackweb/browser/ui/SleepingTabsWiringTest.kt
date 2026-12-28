package io.github.mackweb.browser.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A hundred tabs: what the chrome tells the sleeper, and pictures only for the cards near the screen. */
class SleepingTabsWiringTest {
    private fun read(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()

    @Test fun everyUseThatSleepWouldBreakKeepsATabAwake() {
        val inUse = read("BrowserComponent.kt").substringAfter("fun inUse(tab: EngineTab)").substringBefore("fun pinned")
        for (use in listOf("model.current", "model.split", "isAudible", "share.keepsRunning", "playback.uses", "downloads.fetchingFrom", "MeetingSites.needsDesktop", "tab.progress in 1..99", "loadingRequested"))
            assertTrue(use, use in inUse)
    }

    @Test fun tabsAreSleptFromTheLimitAndFromMemoryPressure() {
        val controller = read("TabController.kt")
        assertTrue(controller.substringAfter("fun select(").substringBefore("fun cycle").contains("residency.used(tab); residency.enforceSoon()"))
        assertTrue(controller.substringAfter("fun closeTab(").substringBefore("private fun remember").contains("residency.forget(tab)"))
        assertTrue(read("BrowserTabListener.kt").contains("tabs.residency.enforceSoon()"))
        val view = read("BrowserView.kt")
        assertTrue(view.contains("memoryIsLow()) sleepBackgroundTabs(spare = { false })"))
        assertTrue(view.contains("c.thumbs.onTrim(level) { sleepBackgroundTabs() }"))
    }

    @Test fun aRefusedPopupSaysSo() {
        assertTrue(read("TabController.kt").contains("if (popup) io.github.mackweb.browser.engine.TabLimit.POPUP_REFUSED"))
    }

    @Test fun cardsHoldAPictureOnlyNearTheScreen() {
        assertTrue(CardPictures.near(0, 200, 0, 800))
        assertTrue("a screen below", CardPictures.near(1500, 1700, 0, 800))
        assertFalse(CardPictures.near(1700, 1900, 0, 800))
        assertTrue("a screen above", CardPictures.near(1300, 1500, 2000, 800))
        assertFalse(CardPictures.near(900, 1100, 2000, 800))
        for (grid in listOf("TabSwitcher.kt", "MobileTabGrid.kt")) {
            val g = read(grid)
            assertTrue(grid, "pictures.add(" in g && "pictures.clear()" in g)
            assertFalse("$grid reads a picture for every card at once", "thumbs.thumbFor" in g)
            assertTrue("$grid builds every card at once", "pictures.cell(context, cardW, now = " in g)
        }
    }
}
