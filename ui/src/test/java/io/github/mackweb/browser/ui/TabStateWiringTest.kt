package io.github.mackweb.browser.ui

import android.content.SharedPreferences
import io.github.mackweb.browser.engine.ClearOnClose
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.NoTabStates
import io.github.mackweb.browser.engine.TabStates
import java.io.File
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Saved Back history in the chrome and the WebView engine: keys with the session, removal with what it belongs to, no view for a sleeping tab. */
class TabStateWiringTest {
    @get:Rule val tmp = TemporaryFolder()

    private class Prefs : SharedPreferences {
        val map = HashMap<String, Any?>()
        override fun getAll() = map
        override fun getString(k: String, d: String?) = map[k] as String? ?: d
        @Suppress("UNCHECKED_CAST") override fun getStringSet(k: String, d: MutableSet<String>?) = map[k] as MutableSet<String>? ?: d
        override fun getInt(k: String, d: Int) = map[k] as Int? ?: d
        override fun getLong(k: String, d: Long) = map[k] as Long? ?: d
        override fun getFloat(k: String, d: Float) = map[k] as Float? ?: d
        override fun getBoolean(k: String, d: Boolean) = map[k] as Boolean? ?: d
        override fun contains(k: String) = k in map
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) {}
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            fun put(k: String, v: Any?) = also { map[k] = v }
            override fun putString(k: String, v: String?) = put(k, v)
            override fun putStringSet(k: String, v: MutableSet<String>?) = put(k, v)
            override fun putInt(k: String, v: Int) = put(k, v)
            override fun putLong(k: String, v: Long) = put(k, v)
            override fun putFloat(k: String, v: Float) = put(k, v)
            override fun putBoolean(k: String, v: Boolean) = put(k, v)
            override fun remove(k: String) = also { map.remove(k) }
            override fun clear() = also { map.clear() }
            override fun commit() = true
            override fun apply() {}
        }
    }

    private val prefs = Prefs()
    private val profiles by lazy { ProfileRepository(FileProfileStorage(File(tmp.root, "profiles.json")), tmp.root, null) {} }

    private fun tab(id: Int, url: String, private: Boolean = false): EngineTab =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(EngineTab::class.java)) { self, m, args ->
            when (m.name) {
                "getId" -> id; "getUrl" -> url; "getTitle" -> ""; "isPrivate" -> private
                "hashCode" -> id; "equals" -> (args[0] === self); "toString" -> "tab$id"
                else -> when (m.returnType) { java.lang.Boolean.TYPE -> false; Integer.TYPE -> 0; java.lang.Long.TYPE -> 0L; else -> null }
            }
        } as EngineTab

    private class Keys : TabStates by NoTabStates {
        val adopted = ArrayList<Pair<String, String>>()
        var retained: Set<String>? = null
        override fun keyFor(tab: EngineTab) = "key${tab.id}"
        override fun adopt(tab: EngineTab, key: String) { adopted += tab.url to key }
        override fun retain(keys: Set<String>) { retained = keys }
    }

    @Test fun eachSavedTabHasItsOwnKeyAndGetsItBack() {
        val states = Keys()
        val first = DefaultTabsModel()
        listOf(tab(1, "https://a.example/"), tab(2, "https://p.example/", private = true), tab(3, ""), tab(4, "https://b.example/")).forEach { first.add(it) }
        SessionStore(prefs, first, profiles, states).save()
        assertEquals("key1\nkey4", prefs.map[PrefKeys.SESSION_STATE])
        assertEquals(setOf("key1", "key4"), states.retained)

        val model = DefaultTabsModel(); var id = 0
        SessionStore(prefs, model, profiles, states).restore { url, _, _ -> tab(++id, url).also { model.add(it) } }
        assertEquals(listOf("https://a.example/" to "key1", "https://b.example/" to "key4"), states.adopted)
    }

    @Test fun clearingHistoryOrTabsOnCloseRemovesTheSavedState() {
        for ((choice, expected) in listOf(ClearOnClose.Choice(history = true) to listOf(""), ClearOnClose.Choice(tabs = true) to listOf(""), ClearOnClose.Choice(cookies = true) to emptyList())) {
            prefs.map.clear()
            val wiped = ArrayList<String>()
            val cleaner = CloseCleaner(prefs, profiles, {}, { wiped += it })
            cleaner.set(choice)
            cleaner.onDestroy(true) {}
            assertEquals("$choice", expected, wiped)
        }
        assertTrue(PrefKeys.SESSION_STATE in CloseCleaner.SESSION_KEYS)
    }

    private fun read(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name.kt").readText()
    private fun webview(name: String) = File("../engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/$name.kt").readText()

    @Test fun aSleepingTabGetsNoViewUntilItWakesAndItsWorkersAreFilteredThen() {
        val engine = webview("WebViewEngine")
        val sleeping = engine.substringAfter("override fun createSleepingTab").substringBefore("private fun newTab")
        assertTrue(sleeping.contains("view = null, asleep = true"))
        assertFalse(sleeping.contains("warm.take") || sleeping.contains("ShareAwareWebView"))
        assertTrue(engine.substringAfter("onAwake = {").substringBefore("}").contains("filterServiceWorkers("))
        val tab = webview("WebViewTab")
        assertTrue(tab.contains("if (startAsleep) null else warm ?: ShareAwareWebView(ctx)"))
        val wake = tab.substringAfter("override fun wake()").substringBefore("override fun destroy()")
        assertTrue(wake.indexOf("setup()") < wake.indexOf("onAwake()") && wake.indexOf("onAwake()") < wake.indexOf("restoreState("))
        val controller = read("TabController")
        assertEquals(2, Regex("engine\\.createSleepingTab\\(").findAll(controller).count())
        assertFalse(controller.contains("restoreAsleep("))
    }

    @Test fun theStateIsWrittenLoadedAndRemovedWhereItBelongs() {
        val controller = read("TabController")
        val wake = controller.substringAfter("fun ensureAwake")
        assertTrue(wake.indexOf("states.load(tab)") in 0 until wake.indexOf("tab.wake()"))
        assertTrue(controller.substringAfter("fun closeTab(").substringBefore("private fun remember").contains("states.drop(tab)"))
        assertFalse("a profile switch keeps the files", controller.substringAfter("fun closeAll(").substringBefore("fun select(").contains("states."))
        assertTrue(read("BrowserView").substringAfter("fun onStop()").substringBefore("fun onOwnScreenResult").contains("tabs.states::save"))
        val session = read("ProfileSession")
        assertEquals(2, Regex("keepTabStates\\(\\); session\\.save\\(\\)").findAll(session).count())
        assertTrue(session.substringAfter("fun removeProfile").substringBefore("fun clearProfileData").contains("states.wipe(suffix)"))
        assertTrue(session.substringAfter("fun clearProfileData").substringBefore("fun showCard").contains("states.wipe(profiles.suffix(id))"))
        assertTrue(read("SiteForgetter").contains("tabs.states.forgetSites("))
        val component = read("BrowserComponent")
        assertTrue(component.substringAfter("BrowserStore.historyRemoved = {").substringBefore("val newTab").contains("historyRemoved(suffix, removal)"))
        assertTrue(controller.substringAfter("fun historyRemoved").substringBefore("fun sleepBackground").contains("states.followRemoval(suffix, removal, if (suffix == profiles.suffix())"))
        assertTrue(component.contains("CloseCleaner(prefs, profiles, engine::clearProfileData, tabStates::wipe)"))
        assertTrue(read("TabStateStore").contains("noBackupFilesDir"))
    }
}
