package io.github.mackweb.browser.ui

import android.content.SharedPreferences
import io.github.mackweb.browser.engine.EngineTab
import java.io.File
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A saved PDF tab comes back without loading; what a closing activity must let go of. */
class LifecycleReviewTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun read(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name.kt").readText()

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

    private class State(var sleeping: Boolean)
    private fun tab(id: Int, url: String, state: State): EngineTab =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(EngineTab::class.java)) { self, m, args ->
            when (m.name) {
                "getId" -> id; "getUrl" -> url; "isSleeping" -> state.sleeping
                "hashCode" -> id; "equals" -> (args[0] === self); "toString" -> "tab$id"
                else -> when (m.returnType) { java.lang.Boolean.TYPE -> false; Integer.TYPE -> 0; java.lang.Long.TYPE -> 0L; else -> null }
            }
        } as EngineTab

    @Test fun aPdfTabStaysMarkedUntilItIsWoken() {
        val prefs = Prefs()
        val model = DefaultTabsModel()
        val profiles = ProfileRepository(FileProfileStorage(File(tmp.root, "profiles.json")), tmp.root, null) {}
        val store = SessionStore(prefs, model, profiles)
        prefs.map[PrefKeys.SESSION] = "https://e.com/page\nhttps://e.com/a.pdf"
        prefs.map[PrefKeys.PDF_TABS] = "01"
        val states = ArrayList<State>()
        val asked = ArrayList<Boolean>()
        store.restore { url, pdf -> asked += pdf; val s = State(pdf); states += s; tab(states.size, url, s).also { model.add(it) } }
        assertEquals(listOf(false, true), asked)
        store.save()
        assertEquals("01", prefs.map[PrefKeys.PDF_TABS]) // closed again before it was looked at: still not loaded next time
        states[1].sleeping = false
        store.save()
        assertEquals("00", prefs.map[PrefKeys.PDF_TABS])
    }

    @Test fun aRestoredPdfTabIsOpenedAsleep() {
        assertTrue("if (pdf) tabsCtl.openAsleep(u)" in read("ProfileSession"))
        assertTrue("PrefKeys.PDF_TABS" in read("CloseCleaner"))
        assertTrue("t is PdfTab" in read("SessionStore"))
    }

    @Test fun aDialogIsNotShownOverADestroyedActivity() {
        val dialogs = read("StyledDialog")
        assertEquals(2, Regex("showIfAlive\\(context, dialog\\)\n").findAll(dialogs).count())
        assertEquals(1, Regex("dialog\\.show\\(\\)").findAll(dialogs).count())
    }

    @Test fun closingTheActivityClosesTheTranslators() {
        assertTrue("c.translate.close()" in read("BrowserView").substringAfter("fun destroy()").substringBefore("fun onTrimMemory"))
    }
}
