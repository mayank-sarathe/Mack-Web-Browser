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
    private fun tab(id: Int, url: String, state: State, title: String = "", muted: Boolean = false): EngineTab =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(EngineTab::class.java)) { self, m, args ->
            when (m.name) {
                "getId" -> id; "getUrl" -> url; "getTitle" -> title; "isMuted" -> muted; "isSleeping" -> state.sleeping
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
        store.restore { url, pdf, _ -> asked += pdf; val s = State(pdf); states += s; tab(states.size, url, s).also { model.add(it) } }
        assertEquals(listOf(false, true), asked)
        store.save()
        assertEquals("01", prefs.map[PrefKeys.PDF_TABS]) // closed again before it was looked at: still not loaded next time
        states[1].sleeping = false
        store.save()
        assertEquals("00", prefs.map[PrefKeys.PDF_TABS])
    }

    @Test fun tabsSavedAgainBeforeTheyWereOpenedKeepTitleAddressPinMuteAndGroup() {
        val prefs = Prefs()
        val profiles = ProfileRepository(FileProfileStorage(File(tmp.root, "profiles.json")), tmp.root, null) {}
        fun session(model: TabsModel) = SessionStore(prefs, model, profiles)
        val first = DefaultTabsModel()
        val a = tab(1, "https://a.example/", State(false), "Pinned \"A\"", muted = true)
        val b = tab(2, "https://b.example/", State(false), "Two\nlines")
        val c = tab(3, "https://c.example/", State(false))
        listOf(a, b, c).forEach { first.add(it) }
        first.pin(a)
        val group = first.groups.create(b.id, "Work").id
        session(first).save()

        // A start: each tab comes back asleep with what was saved of it, and is saved again without ever being opened.
        fun restart(): Pair<DefaultTabsModel, List<String>> {
            val model = DefaultTabsModel(); val store = session(model); val titles = ArrayList<String>()
            var id = 0
            store.restore { url, _, title ->
                titles += title; val n = ++id
                val state = State(true)
                var mute = false
                val t = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(EngineTab::class.java)) { self, m, args ->
                    when (m.name) {
                        "getId" -> n; "getUrl" -> url; "getTitle" -> title; "isSleeping" -> state.sleeping
                        "setMuted" -> { mute = args[0] as Boolean; null }; "isMuted" -> mute
                        "hashCode" -> n; "equals" -> (args[0] === self); "toString" -> "tab$n"
                        else -> when (m.returnType) { java.lang.Boolean.TYPE -> false; Integer.TYPE -> 0; java.lang.Long.TYPE -> 0L; else -> null }
                    }
                } as EngineTab
                t.also { model.add(it) }
            }
            store.save()
            return model to titles
        }
        restart()
        val (model, titles) = restart()
        assertEquals(listOf("Pinned \"A\"", "Two lines", ""), titles)
        assertEquals(listOf("https://a.example/", "https://b.example/", "https://c.example/"), model.tabs.map { it.url })
        assertEquals(listOf(true, false, false), model.tabs.map { model.isPinned(it) })
        assertEquals(listOf(true, false, false), model.tabs.map { it.isMuted })
        assertEquals(group, model.groups.groupOf(model.tabs[1].id))
    }

    @Test fun aSavedPdfTabIsStillMarkedAsOne() {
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
