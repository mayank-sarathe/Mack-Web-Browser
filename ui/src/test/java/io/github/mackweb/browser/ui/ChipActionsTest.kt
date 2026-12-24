package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.HelperState
import io.github.mackweb.browser.engine.InternalPage
import io.github.mackweb.browser.engine.SearchEngine
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy

class ChipActionsTest {
    private fun JSONObject.label(k: String) = getJSONObject(k).getString("label")

    @Test fun onlyGpcAndMackDexAreStatusChips() {
        val j = ChipStates { HelperState.READY }.json()
        assertEquals(setOf("gpc", "mackdex"), j.keys().asSequence().toSet())
        assertEquals("GPC on", j.label("gpc")); assertEquals("MackDex connected", j.label("mackdex"))
    }
    @Test fun mackDexChipFollowsInstallAndTrust() {
        assertEquals("MackDex connected", ChipStates { HelperState.READY }.json().label("mackdex"))
        assertEquals("MackDex untrusted", ChipStates { HelperState.UNTRUSTED }.json().label("mackdex"))
        assertEquals("Get MackDex", ChipStates { HelperState.MISSING }.json().label("mackdex"))
    }

    // ---- MaterialYouBridge.handle, called directly ----
    private fun tab(): EngineTab = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(EngineTab::class.java)) { _, m, _ ->
        when (m.returnType) { java.lang.Boolean.TYPE -> false; Integer.TYPE -> 0; java.lang.Long.TYPE -> 0L; else -> null }
    } as EngineTab

    private class Recorder : ChipHandler { val got = mutableListOf<String>(); override fun handle(message: String) = true.also { got += message } }
    private class Backend : BookmarkBackend {
        override fun list() = emptyList<BrowserStore.Entry>(); override fun has(url: String) = false
        override fun add(title: String, url: String) {}; override fun remove(url: String) {}; override fun rename(url: String, title: String) {}
    }
    private fun bridge(pages: MutableList<Pair<InternalPage, String?>>, chips: ChipHandler) = MaterialYouBridge(
        ChromeBookmarksApi(Backend()),
        object : MySearch { override fun all() = emptyList<SearchEngine>(); override var defaultId = ""; override val suggestions = false; override fun fetchSuggestions(q: String) = emptyList<String>() },
        object : MyIcons { override fun iconsJson(hosts: Collection<String>) = JSONObject() },
        {}, { it }, { it() }, {}, object : MyPage { override fun pushMy(tab: EngineTab) {} }, {}, { p, s -> pages += p to s }, chips)

    @Test fun everyChipAndPageMessageReachesTheSharedHandlers() {
        val pages = mutableListOf<Pair<InternalPage, String?>>(); val rec = Recorder()
        val b = bridge(pages, rec); val t = tab()
        assertTrue(b.handle(t, "page:shields")); assertTrue(b.handle(t, "page:settings:privacy"))
        listOf("chip:gpc", "chip:mackdex").forEach { assertTrue(it, b.handle(t, it)) }
        assertEquals(listOf(InternalPage.SHIELDS to null, InternalPage.SETTINGS to "privacy"), pages)
        assertEquals(listOf("chip:gpc", "chip:mackdex"), rec.got)
        // the removed Camera and Microphone chips are no longer messages anyone answers
        assertFalse(b.handle(t, "chip:camera")); assertFalse(b.handle(t, "chip:mic")); assertFalse(b.handle(t, "chip:bogus")); assertEquals(2, rec.got.size)
    }

    // ---- both pages send exactly the messages the bridge dispatches ----
    private fun src(vararg candidates: String) = candidates.map { File(it) }.first { it.exists() }.readText()
    private val classic get() = src("src/main/res/raw/home.html", "ui/src/main/res/raw/home.html")
    private val my get() = src("src/main/assets/material-you/scripts/my-mackdex.js", "ui/src/main/assets/material-you/scripts/my-mackdex.js")

    @Test fun classicAndMaterialYouSendTheSameChipMessages() {
        // Classic builds 'chip:' + key for gpc/camera/mic/mackdex; Material You sends "chip:" + key for the same four keys.
        listOf("gpc", "mackdex").forEach { k ->
            assertTrue("classic $k", classic.contains("chip:$k")); assertTrue("my $k", my.contains("\"$k\""))
        }
        assertTrue(classic.contains("chip:gpc") && classic.contains("chip:mackdex")); assertTrue(my.contains("\"chip:\""))
        for (dead in listOf("chip:camera", "chip:mic", "\"camera\"", "\"mic\"")) { assertFalse(dead, my.contains(dead)); assertFalse(dead, classic.contains(dead)) }
        assertTrue(classic.contains("page:shields") && my.contains("page:shields") && my.contains("page:settings:privacy"))
        assertFalse(classic.contains("open:mack://") || my.contains("open:mack://"))
    }
    @Test fun noPlaceholderChipHandlersInProduction() {
        val ctl = src("src/main/java/io/github/mackweb/browser/ui/ChipsController.kt", "ui/src/main/java/io/github/mackweb/browser/ui/ChipsController.kt")
        listOf("TODO", "FIXME", "not implemented", "mock").forEach { assertFalse(it, ctl.contains(it, ignoreCase = true)) }
        assertTrue(ctl.contains("StartChip.GPC") && ctl.contains("StartChip.MACKDEX"))
        listOf("CAMERA", "RECORD_AUDIO", "requestPermission", "StartChip.MICROPHONE", "Open App Settings").forEach { assertFalse(it, ctl.contains(it)) }
    }
}
