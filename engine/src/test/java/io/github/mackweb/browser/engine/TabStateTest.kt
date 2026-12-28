package io.github.mackweb.browser.engine

import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.Executor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Saved Back history: the file form, the folder's rules, and who is never written. */
class TabStateTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun snap(url: String = "https://a.example/", history: List<String> = listOf(url), bytes: Int = 8) =
        TabSnapshot(url, history, mapOf("WEBVIEW_CHROMIUM_STATE" to ByteArray(bytes) { it.toByte() }))

    private fun files(dir: String = "s", maxFile: Int = 1 shl 20, maxTotal: Long = 1L shl 24) = TabStateFiles(File(tmp.root, dir), maxFile, maxTotal)
    private fun names(dir: String = "s") = File(tmp.root, dir).list().orEmpty().sorted()

    @Test fun aStateSurvivesTheRoundTrip() {
        val s = TabSnapshot("https://a.example/ü?q=1", listOf("https://b.example/", "https://a.example/ü?q=1"), mapOf("x" to byteArrayOf(1, 2, 3), "y" to ByteArray(0)))
        val back = TabStateCodec.decode(TabStateCodec.encode(s)!!)!!
        assertEquals(s.url, back.url); assertEquals(s.historyUrls, back.historyUrls)
        assertEquals(listOf("x", "y"), back.parts.keys.toList())
        assertArrayEquals(byteArrayOf(1, 2, 3), back.parts["x"])
    }

    @Test fun damagedShortAndForeignBytesAreNothing() {
        val good = TabStateCodec.encode(snap())!!
        for (n in 0 until good.size) assertNull("cut at $n", TabStateCodec.decode(good.copyOf(n)))
        assertNull(TabStateCodec.decode(good.copyOf().also { it[good.size / 2] = (it[good.size / 2] + 1).toByte() }))
        assertNull(TabStateCodec.decode(good + byteArrayOf(0)))
        assertNull(TabStateCodec.decode("not a state file at all".toByteArray()))
    }

    @Test fun whatCannotBeRecordedWholeIsNotSaved() {
        assertNull(TabStateCodec.encode(TabSnapshot("u", emptyList(), emptyMap())))
        assertNull(TabStateCodec.encode(snap(history = List(TabStateCodec.MAX_URLS + 1) { "https://$it.example/" })))
    }

    @Test fun aStateTooBigRemovesTheOlderOne() {
        val f = files(maxFile = 300)
        f.write("k", snap(bytes = 10)); assertNotNull(f.read("k"))
        f.write("k", snap(bytes = 1000))
        assertNull(f.read("k")); assertTrue(names().isEmpty())
    }

    @Test fun theOldestGoFirstWhenTheFolderIsFull() {
        val size = TabStateCodec.encode(snap(bytes = 100))!!.size.toLong()
        val f = files(maxTotal = size * 2)
        f.write("old", snap(bytes = 100)); File(tmp.root, "s/old.state").setLastModified(1000)
        f.write("mid", snap(bytes = 100)); File(tmp.root, "s/mid.state").setLastModified(2000)
        f.write("new", snap(bytes = 100))
        assertEquals(listOf("mid.state", "new.state"), names())
    }

    @Test fun retainKeepsOnlyTheSavedTabs() {
        val f = files()
        f.write("a", snap()); f.write("b", snap()); File(tmp.root, "s/a.tmp").writeText("half")
        f.retain(setOf("a"))
        assertEquals(listOf("a.state"), names())
    }

    @Test fun aQueuedWriteNeverBringsBackWhatWasRemovedSince() {
        val f = files()
        val beforeWipe = f.stamp(); f.wipe()
        f.write("a", snap(), beforeWipe); assertNull(f.read("a"))
        f.write("a", snap()); assertNotNull("a later write is kept", f.read("a"))
        val beforeClose = f.stamp(); f.delete("a")
        f.write("a", snap(), beforeClose); f.write("b", snap(), beforeClose)
        assertNull(f.read("a")); assertNotNull("closing one tab does not drop another's write", f.read("b"))
    }

    @Test fun removingASiteTakesEveryStateThatLeadsThere() {
        val f = files()
        f.write("shows", snap("https://gone.example/"))
        f.write("back", snap("https://a.example/", listOf("https://gone.example/x", "https://a.example/")))
        f.write("other", snap("https://a.example/"))
        File(tmp.root, "s/junk.state").writeText("unreadable")
        val before = f.stamp()
        f.removeWhere { it.contains("gone.example") }
        assertEquals(listOf("other.state"), names())
        f.write("late", snap("https://gone.example/"), before)
        assertNull(f.read("late"))
    }

    @Test fun aKeyFromPreferencesCannotNameAFileElsewhere() {
        val f = files()
        f.write("../out", snap()); f.write("", snap())
        assertNull(f.read("../out")); f.delete("../out")
        assertTrue(names().isEmpty()); assertTrue(!File(tmp.root, "out.state").exists())
    }

    // ---- the keeper ----

    private class Fake(val private: Boolean = false, var sleeping: Boolean = false, var snapshot: TabSnapshot? = null) {
        var restored: TabSnapshot? = null
        val tab: EngineTab = Proxy.newProxyInstance(EngineTab::class.java.classLoader, arrayOf(EngineTab::class.java)) { self, m, args ->
            when (m.name) {
                "isPrivate" -> private; "isSleeping" -> sleeping; "snapshot" -> snapshot
                "restoreSnapshot" -> { restored = args[0] as TabSnapshot; null }
                "hashCode" -> System.identityHashCode(self); "equals" -> args[0] === self; "toString" -> "tab"
                else -> when (m.returnType) { java.lang.Boolean.TYPE -> false; Integer.TYPE -> 0; java.lang.Long.TYPE -> 0L; else -> null }
            }
        } as EngineTab
    }

    private var suffix = ""
    private var guest = false
    private var now = 0L
    private val folders = HashMap<String, TabStateFiles>()
    private val queue = ArrayList<Runnable>()
    private var queued = false
    private val io = Executor { if (queued) queue += it else it.run() }
    private fun keeper() = TabStateKeeper({ s -> folders.getOrPut(s) { files("k$s") } }, { suffix }, { guest }, io, { now })

    @Test fun privateAndGuestTabsAreNeverWritten() {
        val k = keeper()
        k.save(Fake(private = true, snapshot = snap()).tab)
        guest = true; suffix = "_guest"
        k.save(Fake(snapshot = snap()).tab)
        assertTrue(tmp.root.walk().none { it.isFile })
    }

    @Test fun theKeySurvivesSaveAndRestore() {
        val tab = Fake(snapshot = snap())
        val first = keeper()
        val key = first.keyFor(tab.tab)
        first.save(tab.tab)
        val next = Fake(sleeping = true)
        val second = keeper()
        second.adopt(next.tab, key)
        assertEquals(key, second.keyFor(next.tab))
        second.load(next.tab)
        assertEquals("https://a.example/", next.restored!!.url)
    }

    @Test fun nothingIsHandedToATabThatIsAwake() {
        val tab = Fake(snapshot = snap())
        val k = keeper(); k.save(tab.tab); k.load(tab.tab)
        assertNull(tab.restored)
    }

    @Test fun aClosedTabAndAWipedProfileLeaveNothing() {
        val k = keeper()
        val a = Fake(snapshot = snap()); val b = Fake(snapshot = snap())
        queued = true
        k.save(a.tab); k.drop(a.tab)
        k.save(b.tab); k.wipe("")
        queue.forEach { it.run() }
        assertTrue(tmp.root.walk().none { it.isFile })
    }

    @Test fun aTabWithNothingNewKeepsWhatItHad() {
        val k = keeper(); val tab = Fake(snapshot = snap())
        k.save(tab.tab)
        tab.snapshot = null; k.save(tab.tab)
        assertEquals(listOf("${k.keyFor(tab.tab)}.state"), names("k"))
    }

    @Test fun retainActsOnTheProfileInUseOnly() {
        val k = keeper()
        val a = Fake(snapshot = snap()); k.save(a.tab)
        suffix = "_work"
        val b = Fake(snapshot = snap()); k.save(b.tab)
        k.retain(emptySet())
        assertEquals(1, names("k").size); assertTrue(names("k_work").isEmpty())
    }

    @Test fun deletingFromHistoryTakesTheBackHistoryWithIt() {
        class Steps(val urls: List<String>) {
            var forgotten = false
            val tab: EngineTab = Proxy.newProxyInstance(EngineTab::class.java.classLoader, arrayOf(EngineTab::class.java)) { _, m, _ ->
                when (m.name) { "backForwardUrls" -> urls; "forgetBackHistory" -> { forgotten = true; null }; else -> null }
            } as EngineTab
        }
        val k = keeper()
        fun save(url: String) = k.save(Fake(snapshot = snap(url)).tab)
        fun left() = names("k").size
        fun run(removal: HistoryRemoval): List<Boolean> {
            val open = listOf(Steps(listOf("https://gone.example/x", "https://a.example/")), Steps(listOf("https://a.example/")))
            k.followRemoval("", removal, open.map { it.tab })
            return open.map { it.forgotten }
        }
        save("https://gone.example/x"); save("https://a.example/")
        assertEquals(listOf(true, false), run(HistoryRemoval.Visit("https://gone.example/x", 1)))
        assertEquals(1, left())
        save("https://gone.example/y")
        assertEquals(listOf(true, false), run(HistoryRemoval.Addresses { it.startsWith("https://gone.example/") }))
        assertEquals(1, left())
        assertEquals(listOf(true, true), run(HistoryRemoval.Since(1, 2))); assertEquals(0, left())
        save("https://a.example/")
        assertEquals(listOf(true, true), run(HistoryRemoval.All)); assertEquals(0, left())
    }

    @Test fun pageFinishedSavesAtMostOnceInTwoSeconds() {
        val k = keeper(); val tab = Fake(snapshot = snap())
        fun saved() = folders[""]?.read(k.keyFor(tab.tab))?.url
        k.saveSoon(tab.tab); assertEquals("https://a.example/", saved())
        tab.snapshot = snap("https://b.example/")
        now = 1999; k.saveSoon(tab.tab); assertEquals("https://a.example/", saved())
        now = 2000; k.saveSoon(tab.tab); assertEquals("https://b.example/", saved())
    }
}
