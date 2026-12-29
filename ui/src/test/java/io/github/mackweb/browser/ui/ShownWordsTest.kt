package io.github.mackweb.browser.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The ways English still reached a Hindi screen, so that none of them comes back. */
class ShownWordsTest {
    private val folder = File("src/main/java/io/github/mackweb/browser/ui")
    private val sources = folder.listFiles().orEmpty().filter { it.extension == "kt" }.associate { it.name to it.readText() }

    private fun none(pattern: Regex, why: String, skip: Set<String> = emptySet()) {
        val found = sources.filterKeys { it !in skip }.flatMap { (name, text) -> pattern.findAll(text).map { "$name: ${it.value}" }.toList() }
        assertTrue("$why\n${found.joinToString("\n")}", found.isEmpty())
    }

    @Test fun anEnginesWordIsNeverComparedWithItsTranslation() {
        none(Regex("[=!]= t\\(GuideText\\.\\w+\\)"), "compare the constant, translate only what is shown")
    }

    @Test fun aCountIsAPluralResource() {
        none(Regex("== 1\\) \"[a-z]+\" else \"[a-z]+s\""), "use a <plurals> resource")
    }

    @Test fun aSentenceJoinedOntoAnotherKeepsItsSpaceInBothLanguages() {
        val english = StringResources.of("values")
        for ((name, hindi) in StringResources.of("values-hi")) for ((quantity, text) in hindi) {
            val original = english[name]?.get(quantity) ?: continue
            assertEquals("$name starts", original.startsWith(" "), text.startsWith(" "))
            assertEquals("$name ends", original.endsWith(" "), text.endsWith(" "))
        }
        assertTrue(sources.getValue("GroupSwitcher.kt").contains("context.getString(R.string.ungroup_body) + \" \" + forgotten(kept)"))
    }

    @Test fun whatTheEngineSaysIsTranslatedWhereItIsShown() {
        val sync = sources.getValue("DeviceSync.kt")
        assertTrue("context.accountMessage(err)" in sync && "context.accountMessage(drive.explain(it))" in sync)
        assertTrue("toast(err)" !in sync && "toast(drive.explain" !in sync)
        assertTrue("out.toast?.let { signals.toast(signals.said(it)) }" in sources.getValue("NewTabController.kt"))
        assertTrue("to R.string.todo_list_full" in sources.getValue("EngineSaid.kt"))
        assertTrue(Regex("The list is full \\((\\d+) tasks\\)\\. Complete or delete one to add more\\.").matches(io.github.mackweb.browser.engine.TodoList.FULL_MESSAGE))
        none(Regex("DownloadFlyoutText\\.friendlyError\\("), "use Context.downloadError", setOf("DownloadWords.kt", "DownloadsPayload.kt"))
        none(Regex("createBlockedReason\\([^)]*\\)\\?\\.let \\{ toast\\(it\\)"), "wrap in said")
        assertTrue(sources.getValue("TabController.kt").contains("TabLimit.POPUP_REFUSED.let(signals::said)"))
        val said = sources.getValue("EngineSaid.kt")
        assertTrue("to R.string.popup_refused" in said && "ProfilePolicy.createBlockedReason(false)!! to R.string.profiles_blocked" in said)
        val popup = Regex("Tab limit reached \\((\\d+)\\)\\. The page's new window was not opened\\.")
        assertTrue("the pattern still reads the engine's sentence", popup.matches(io.github.mackweb.browser.engine.TabLimit.POPUP_REFUSED))
    }

    @Test fun everyReasonADownloadFailsWithHasWords() {
        val words = sources.getValue("DownloadWords.kt")
        val reasons = listOf("SegmentDownloader.kt", "HttpDownloadJob.kt").flatMap { name ->
            val text = File("../engine/src/main/java/io/github/mackweb/browser/engine/$name").readText()
            Regex("FAILED, (?:e\\.message \\?: )?\"([^\"$]+)\"").findAll(text).map { it.groupValues[1] }.toList()
        }.toSet()
        assertTrue("$reasons", reasons.size >= 8)
        // an HTTP status is first reworded by friendlyError, and its sentences are matched by their beginnings
        reasons.map { io.github.mackweb.browser.engine.DownloadFlyoutText.friendlyError(it)!! }.filter { "(HTTP " !in it }
            .forEach { assertTrue("no words for: $it", "\"$it\" to R.string." in words) }
    }

    @Test fun keptRowsAndTheMediaChannelTakeANewLanguage() {
        val panel = sources.getValue("TabPanelView.kt")
        assertEquals("row and tile name their actions again", 2, Regex("sayActions\\(view, tabId, actionIds\\)").findAll(panel).count())
        assertTrue("getNotificationChannel(" !in sources.getValue("MediaPlaybackService.kt"))
    }
}
