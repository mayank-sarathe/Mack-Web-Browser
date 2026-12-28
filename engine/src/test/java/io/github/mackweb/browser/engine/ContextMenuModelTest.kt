package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test
import io.github.mackweb.browser.engine.CtxAction.*

class ContextMenuModelTest {
    private val page = listOf(BACK, FORWARD, RELOAD, INSPECT)

    @Test fun plainPageOffersNavigationAndInspect() = assertEquals(page, ContextMenuModel.actions(ContextTarget()))
    @Test fun backAndForwardAreDisabledWhenThereIsNoHistory() {
        val items = ContextMenuModel.groups(ContextTarget()).flatten()
        assertFalse(items.first { it.action == BACK }.enabled); assertFalse(items.first { it.action == FORWARD }.enabled)
        val on = ContextMenuModel.groups(ContextTarget(canGoBack = true, canGoForward = true)).flatten()
        assertTrue(on.first { it.action == BACK }.enabled && on.first { it.action == FORWARD }.enabled)
    }
    @Test fun linkActions() = assertEquals(listOf(OPEN_LINK_TAB, OPEN_LINK_PRIVATE, OPEN_LINK_SPLIT, COPY_LINK, COPY_LINK_TEXT, SHARE_LINK, DOWNLOAD_LINK) + page,
        ContextMenuModel.actions(ContextTarget(linkUrl = "https://a.com/x", linkText = "Read more")))
    @Test fun linkWithoutTextHasNoCopyText() = assertFalse(COPY_LINK_TEXT in ContextMenuModel.actions(ContextTarget(linkUrl = "https://a.com/x")))
    @Test fun privateTabsDoNotOfferPrivateTab() = assertFalse(OPEN_LINK_PRIVATE in ContextMenuModel.actions(ContextTarget(linkUrl = "https://a.com/", privateTab = true)))
    @Test fun javascriptLinksGetNoLinkActions() = assertEquals(page, ContextMenuModel.actions(ContextTarget(linkUrl = "javascript:void(0)")))
    @Test fun imageActions() = assertEquals(listOf(OPEN_IMAGE_TAB, SAVE_IMAGE, COPY_IMAGE_URL, SHARE_IMAGE) + page, ContextMenuModel.actions(ContextTarget(imageUrl = "https://a.com/i.png")))
    @Test fun dataImagesCannotBeSavedOrCopiedByAddress() = assertEquals(listOf(OPEN_IMAGE_TAB, SHARE_IMAGE) + page, ContextMenuModel.actions(ContextTarget(imageUrl = "data:image/png;base64,AAAA")))
    @Test fun linkedImageGetsBothSets() {
        val a = ContextMenuModel.actions(ContextTarget(linkUrl = "https://a.com/", imageUrl = "https://a.com/i.png"))
        assertTrue(OPEN_LINK_TAB in a && SAVE_IMAGE in a && SHARE_LINK in a && SHARE_IMAGE in a && DOWNLOAD_LINK in a)
    }
    @Test fun onlyWebAddressesCanBeSharedOrDownloaded() {
        val blank = ContextMenuModel.actions(ContextTarget(linkUrl = "about:blank"))
        assertFalse(SHARE_LINK in blank || DOWNLOAD_LINK in blank)
        assertFalse(SHARE_IMAGE in ContextMenuModel.actions(ContextTarget(imageUrl = "blob:https://a.com/x")))
        assertFalse(SHARE_IMAGE in ContextMenuModel.actions(ContextTarget(imageUrl = "file:///data/x.png")))
        assertFalse(SHARE_IMAGE in ContextMenuModel.actions(ContextTarget(imageUrl = "data:text/html,<p>")))
    }
    @Test fun selectionOffersCopySearchAndNamesTheEngine() {
        val g = ContextMenuModel.groups(ContextTarget(selection = "kotlin coroutines", searchEngineName = "Brave Search")).flatten()
        assertEquals(listOf(COPY_SELECTION, SEARCH_SELECTION) + page, g.map { it.action })
        assertTrue(g[1].label, g[1].label.startsWith("Search Brave Search for \u201Ckotlin coroutines\u201D"))
    }
    @Test fun urlLikeSelectionOffersOpenAsUrl() {
        assertTrue(OPEN_SELECTION_URL in ContextMenuModel.actions(ContextTarget(selection = "example.com/path")))
        assertTrue(OPEN_SELECTION_URL in ContextMenuModel.actions(ContextTarget(selection = "https://example.com")))
        assertFalse(OPEN_SELECTION_URL in ContextMenuModel.actions(ContextTarget(selection = "hello world")))
        assertFalse(OPEN_SELECTION_URL in ContextMenuModel.actions(ContextTarget(selection = "hello")))
    }
    @Test fun inspectCanBeHidden() = assertFalse(INSPECT in ContextMenuModel.actions(ContextTarget(devToolsAvailable = false)))
    @Test fun longSelectionIsShortenedInTheLabel() {
        val l = ContextMenuModel.groups(ContextTarget(selection = "x".repeat(100))).flatten().first { it.action == SEARCH_SELECTION }.label
        assertTrue(l.length < 60)
    }
}
