package io.github.mackweb.browser.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Saved and collapsible groups are wired: what closes tabs keeps their pages, and every place shows the group. */
class TabGroupChipsWiringTest {
    private fun read(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()
    private val controller = read("TabController.kt")
    private fun body(from: String, to: String) = controller.substringAfter(from).substringBefore(to)

    @Test fun everyWayOfClosingKeepsTheGroupsPages() {
        assertTrue(body("fun closeTab(", "private fun remember(tab").contains("keepForGroup(tab)"))
        assertTrue(body("private fun closeThese(", "fun closeShown").contains("rememberEmptied(tabs)"))
        assertTrue(body("fun closeAll(keepHidden", "fun select(").contains("if (keepGroups) model.groups.all()"))
    }

    @Test fun aPrivateTabsPageIsNeverHandedToAGroup() {
        assertTrue(body("private fun remember(g", "private fun keepForGroup").contains("SavedGroups.keeps(it.url, it.isPrivate)"))
        assertTrue(body("private fun keepForGroup", "private fun rememberEmptied").contains("SavedGroups.keeps(tab.url, tab.isPrivate)"))
        assertTrue(controller.contains("if (!n.isPrivate) g.saved = SavedGroups.reopened"))
    }

    @Test fun aReopenedGroupComesBackAsleep() {
        val open = body("private fun openSaved", "fun openGroup")
        assertTrue(open.contains("restoreSaved(page.url, page.title, false)"))
        assertFalse(open.contains("select("))
        assertTrue(body("private fun show(", "private fun endSplitOutside").contains("::openSaved"))
    }

    @Test fun collapsingDoesNotCloseTheTabListItWasTappedIn() {
        assertTrue(body("fun toggleGroup(", "fun moveGroup").contains("changingScope {"))
        assertTrue(read("TabChips.kt").contains("actions.toggleGroup(groupId)"))
        assertTrue(read("TabPanelView.kt").contains("actions.toggleGroup(groupId)"))
    }

    @Test fun theGroupMenuHasEveryAction() {
        val menu = read("GroupSwitcher.kt").substringAfter("fun groupMenu(").substringBefore("private fun askName")
        for ((name, words) in listOf("rename_group_menu" to "Rename group", "change_colour_menu" to "Change colour", "new_tab_in_group" to "New tab in group",
            "ungroup" to "Ungroup", "close_group" to "Close group", "delete_group_menu" to "Delete group", "move_group_start" to "Move group towards the start")) {
            assertTrue(words, "context.getString(R.string.$name)" in menu)
            assertTrue(words, StringResources.en(name).startsWith(words))
        }
    }

    @Test fun savedGroupsAreInTheBarTheSidePanelAndThePhone() {
        assertTrue(read("BrowserComponent.kt").contains("bookmarksBar.groups = BookmarksBarGroups("))
        assertTrue(read("BrowserView.kt").contains("c.bookmarksBar.groupsChanged()"))
        assertTrue(read("TabPanelView.kt").contains("closedGroups.views(compact)"))
        assertTrue(read("MobileTabGrid.kt").contains("ClosedGroupRows("))
        for (grid in listOf("MobileTabGrid.kt", "TabSwitcher.kt")) assertTrue(grid, "groupDot(context" in read(grid))
        assertTrue(read("SiteForgetter.kt").contains("model.groups.forgetSaved"))
    }
}
