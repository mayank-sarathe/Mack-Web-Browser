package io.github.mackweb.browser.ui

import android.content.SharedPreferences
import io.github.mackweb.browser.engine.ClearOnClose
import io.github.mackweb.browser.engine.FaviconCache
import io.github.mackweb.browser.engine.IconRank
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** "Clear when Mack closes" on stand-in preferences, and where "Forget this site" and it are plugged in. */
class ForgetAndClearTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun read(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()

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
    private val cleared = ArrayList<String>()
    private val profiles by lazy { ProfileRepository(FileProfileStorage(File(tmp.root, "profiles.json")), tmp.root, null) {} }
    private fun cleaner() = CloseCleaner(prefs, profiles) { cleared += it }
    private fun session(suffix: String) { prefs.map[PrefKeys.SESSION + suffix] = "https://example.com"; prefs.map[PrefKeys.PINNED + suffix] = "1" }

    @Test fun nothingIsClearedUntilSwitchedOn() {
        session("")
        cleaner().onDestroy(true) { cleared += "active" }
        assertTrue(cleared.isEmpty()); assertEquals("https://example.com", prefs.getString(PrefKeys.SESSION, null))
    }

    @Test fun closingClearsOnlyWhatEachProfileChose() {
        val work = profiles.add("Work").id
        session(""); session("_$work")
        val c = cleaner()
        c.set(ClearOnClose.Choice(tabs = true)); c.set(ClearOnClose.Choice(history = true), work)
        c.onDestroy(true) { cleared += "active" }
        assertEquals(listOf("_$work"), cleared)
        assertNull(prefs.getString(PrefKeys.SESSION, null)); assertNull(prefs.getString(PrefKeys.PINNED, null))
        assertEquals("https://example.com", prefs.getString(PrefKeys.SESSION + "_$work", null))
    }

    @Test fun cookiesAreClearedOnlyForTheProfilesThatAskedForIt() {
        val work = profiles.add("Work").id
        val wiped = ArrayList<String>()
        val c = CloseCleaner(prefs, profiles, { wiped += it })
        c.set(ClearOnClose.Choice(cookies = true), work)
        c.onDestroy(true) { cleared += "active" }
        assertEquals(listOf(profiles.engineProfile(work)), wiped); assertTrue(cleared.isEmpty())
        c.forget(work); assertTrue(!c.choice(work).cookies)
    }

    @Test fun theProfileInUseIsClearedThroughItsOpenStore() {
        val c = cleaner(); c.set(ClearOnClose.Choice(history = true))
        c.onDestroy(true) { cleared += "active" }
        assertEquals(listOf("active"), cleared)
    }

    @Test fun aRebuiltOrReplacedActivityClearsNothing() {
        session("")
        val old = cleaner(); old.set(ClearOnClose.Choice(history = true, tabs = true))
        old.onDestroy(false) { cleared += "active" }
        cleaner() // a newer activity exists now
        old.onDestroy(true) { cleared += "active" }
        assertTrue(cleared.isEmpty()); assertEquals("https://example.com", prefs.getString(PrefKeys.SESSION, null))
    }

    @Test fun deletingAProfileLeavesTheCleanerOfTheOpenActivityWorking() {
        val work = profiles.add("Work").id
        val c = cleaner()
        c.set(ClearOnClose.Choice(history = true)); c.set(ClearOnClose.Choice(history = true, cookies = true), work)
        // What deleting a profile does.
        CloseCleaner.forgetChoices(prefs, profiles.suffix(work))
        assertFalse(c.choice(work).any)
        profiles.remove(work)
        c.onDestroy(true) { cleared += "active" }
        assertEquals(listOf("active"), cleared)
    }

    @Test fun clearingHistoryTellsWhoeverRemembersVisitedSites() {
        var told = 0
        val before = BrowserStore.historyCleared
        BrowserStore.historyCleared = { told++ }
        try {
            val store = BrowserStore(Prefs())
            store.addHistory("Page", "https://example.com/")
            store.clearHistory()
            assertEquals(1, told)
            assertEquals(0, store.clearLastHour()); assertEquals("nothing went", 1, told)
            store.addHistory("Page", "https://example.com/")
            assertEquals(1, store.clearLastHour()); assertEquals(2, told)
        } finally { BrowserStore.historyCleared = before }
    }

    @Test fun iconsOfWhatStaysInHistoryAreKeptUntilItIsCleared() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val icons = FaviconCache(File(tmp.root, "favicons"))
        listOf("recent.example", "older.example", "work.example").forEach { icons.put(it, png, IconRank.TAB) }
        val now = System.currentTimeMillis()
        val mine = Prefs().apply {
            map["history"] = """[{"t":"Recent","u":"https://recent.example/a","w":$now},{"t":"Older","u":"https://older.example/b","w":${now - 2 * 3_600_000L}}]"""
        }
        val store = BrowserStore(mine)
        val work = BrowserStore(Prefs()).apply { addHistory("Work", "https://work.example/") } // another profile
        val before = BrowserStore.historyCleared
        BrowserStore.historyCleared = { icons.keepOnly((store.iconUrls() + work.iconUrls()).map { java.net.URI(it).host }) }
        try {
            assertEquals(1, store.clearLastHour(now))
            assertNull(icons.peek("recent.example")); assertNotNull(icons.peek("older.example")); assertNotNull(icons.peek("work.example"))
            store.clearHistory()
            assertNull(icons.peek("older.example")); assertNotNull(icons.peek("work.example"))
        } finally { BrowserStore.historyCleared = before }
        assertTrue(read("BrowserComponent.kt").contains("BrowserStore(context, profiles.suffix(p.id)).iconUrls()"))
    }

    @Test fun theSettingsSwitchesLeaveTheCleanerOfTheOpenActivityWorking() {
        val c = cleaner()
        CloseCleaner.setChoice(prefs, "", ClearOnClose.Choice(history = true))
        assertTrue(CloseCleaner.choiceOf(prefs, "").history)
        c.onDestroy(true) { cleared += "active" }
        assertEquals(listOf("active"), cleared)
        assertFalse(read("OverlayHost.kt").contains("CloseCleaner(prefs"))
    }

    @Test fun theStartAfterARestartKeepsTheTabsOnce() {
        session("")
        cleaner().onDestroy(true) {} // arms the next start of this process
        session("")
        val c = cleaner(); c.set(ClearOnClose.Choice(tabs = true)); c.keepForRestart()
        c.onStart {}
        assertEquals("https://example.com", prefs.getString(PrefKeys.SESSION, null))
        assertFalse(prefs.contains(PrefKeys.CLOSE_KEEP_ONCE))
    }

    @Test fun theStartClearsBeforeTabsAreRestoredAndTheCloseAfterTheLastSave() {
        val s = read("ProfileSession.kt")
        assertTrue(s.indexOf("clearOnStart()\n        restoreTabs()") > 0)
        val v = read("BrowserView.kt")
        assertTrue(v.indexOf("sessionSaver.drop()") in 0 until v.indexOf("c.closeCleaner.onDestroy"))
    }

    @Test fun forgetIsOfferedInSiteSettingsAndClearingInSettings() {
        assertTrue(read("SitePanels.kt").contains("forgetSite(h)"))
        assertTrue(read("BrowserComponent.kt").contains("sitePanels.forgetSite = SiteForgetter("))
        val s = read("SettingsPage.kt")
        assertTrue(s.contains("host.clearHistoryOnClose")); assertTrue(s.contains("host.clearTabsOnClose")); assertTrue(s.contains("host.clearCookiesOnClose"))
    }
}
