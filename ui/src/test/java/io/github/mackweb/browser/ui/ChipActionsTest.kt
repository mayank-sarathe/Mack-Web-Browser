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
    private val CAM = "android.permission.CAMERA"; private val MIC = "android.permission.RECORD_AUDIO"

    private class FakeHost : BrowserHost {
        val granted = mutableSetOf<String>(); val rationale = mutableSetOf<String>()
        override fun hasPermission(permission: String) = permission in granted
        override fun shouldShowRationale(permission: String) = permission in rationale
        override fun requestPermissions(permissions: Array<String>, done: (Boolean) -> Unit) = done(false)
        override fun pickFiles(mimeTypes: List<String>, multiple: Boolean, result: (List<String>?) -> Unit) {}
        override fun saveFile(name: String, mime: String, result: (String?) -> Unit) {}
        override fun setFullscreen(on: Boolean) {}
    }
    private class MemAsked : AskedStore { val m = mutableSetOf<String>(); override fun asked(key: String) = key in m; override fun setAsked(key: String, value: Boolean) { if (value) m += key else m -= key } }

    private fun states(h: FakeHost, a: MemAsked, helper: HelperState = HelperState.READY) = ChipStates(h, a, { helper })
    private fun JSONObject.label(k: String) = getJSONObject(k).getString("label")

    @Test fun cameraAndMicStatesFollowAndroidIncludingAfterAResume() {
        val h = FakeHost(); val a = MemAsked(); val s = states(h, a)
        assertEquals("Camera asks first", s.json().label("camera")); assertEquals("Microphone asks first", s.json().label("mic"))
        // user taps, Android's dialog is answered "Deny" and no rationale is offered any more: permanently denied
        s.markAsked(s.camera)
        assertEquals("Camera blocked", s.json().label("camera")); assertEquals("blocked", s.json().getJSONObject("camera").getString("state"))
        assertEquals("Microphone asks first", s.json().label("mic"))
        // user allows it in Android Settings and returns to Mack: the next refresh (onResume) reads it live
        h.granted += CAM
        assertEquals("Camera ready", s.json().label("camera"))
        // later revokes it in Settings: the asked marker was dropped while granted, so the prompt is offered again
        h.granted -= CAM
        assertEquals("Camera asks first", s.json().label("camera"))
        // denied once with the rationale still available stays "asks first"
        s.markAsked(s.mic); h.rationale += MIC
        assertEquals("Microphone asks first", s.json().label("mic"))
    }
    @Test fun mackDexChipFollowsInstallAndTrust() {
        val h = FakeHost(); val a = MemAsked()
        assertEquals("MackDex connected", states(h, a, HelperState.READY).json().label("mackdex"))
        assertEquals("MackDex untrusted", states(h, a, HelperState.UNTRUSTED).json().label("mackdex"))
        assertEquals("Get MackDex", states(h, a, HelperState.MISSING).json().label("mackdex"))
        assertEquals("GPC on", states(h, a).json().label("gpc"))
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
        listOf("chip:gpc", "chip:camera", "chip:mic", "chip:mackdex").forEach { assertTrue(it, b.handle(t, it)) }
        assertEquals(listOf(InternalPage.SHIELDS to null, InternalPage.SETTINGS to "privacy"), pages)
        assertEquals(listOf("chip:gpc", "chip:camera", "chip:mic", "chip:mackdex"), rec.got)
        assertFalse(b.handle(t, "chip:bogus")); assertEquals(4, rec.got.size)
    }

    // ---- both pages send exactly the messages the bridge dispatches ----
    private fun src(vararg candidates: String) = candidates.map { File(it) }.first { it.exists() }.readText()
    private val classic get() = src("src/main/res/raw/home.html", "ui/src/main/res/raw/home.html")
    private val my get() = src("src/main/assets/material-you/scripts/my-mackdex.js", "ui/src/main/assets/material-you/scripts/my-mackdex.js")

    @Test fun classicAndMaterialYouSendTheSameChipMessages() {
        // Classic builds 'chip:' + key for gpc/camera/mic/mackdex; Material You sends "chip:" + key for the same four keys.
        listOf("gpc", "camera", "mic", "mackdex").forEach { k ->
            assertTrue("classic $k", classic.contains("'$k'")); assertTrue("my $k", my.contains("\"$k\""))
        }
        assertTrue(classic.contains("'chip:'")); assertTrue(my.contains("\"chip:\""))
        assertTrue(classic.contains("page:shields") && my.contains("page:shields") && my.contains("page:settings:privacy"))
        assertFalse(classic.contains("open:mack://") || my.contains("open:mack://"))
    }
    @Test fun noPlaceholderChipHandlersInProduction() {
        val ctl = src("src/main/java/io/github/mackweb/browser/ui/ChipsController.kt", "ui/src/main/java/io/github/mackweb/browser/ui/ChipsController.kt")
        listOf("TODO", "FIXME", "not implemented", "mock").forEach { assertFalse(it, ctl.contains(it, ignoreCase = true)) }
        assertTrue(ctl.contains("StartChip.GPC") && ctl.contains("StartChip.CAMERA") && ctl.contains("StartChip.MICROPHONE") && ctl.contains("StartChip.MACKDEX"))
    }
}
