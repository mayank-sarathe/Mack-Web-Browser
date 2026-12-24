package io.github.mackweb.browser.engine

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ShieldCacheTest {
    private val dir = File.createTempFile("shc", "").let { it.delete(); it.mkdirs(); it }
    @After fun cleanup() { dir.deleteRecursively() }
    private fun inputs(a: String = "||ads.example^", b: String = "||track.example^") = listOf(FilterInput.of("easylist", a.toByteArray()), FilterInput.of("easyprivacy", b.toByteArray()))
    private val payload = ByteArray(5000) { (it * 7).toByte() }

    @Test fun keyIsStableAndIgnoresInputOrder() {
        val k1 = ShieldCacheKey.compute("adblock 0.14.0", inputs())
        assertEquals(64, k1.length)
        assertEquals(k1, ShieldCacheKey.compute("adblock 0.14.0", inputs()))
        assertEquals(k1, ShieldCacheKey.compute("adblock 0.14.0", inputs().reversed()))
    }
    @Test fun anyChangedFilterByteChangesTheKey() {
        val base = ShieldCacheKey.compute("v", inputs())
        assertNotEquals(base, ShieldCacheKey.compute("v", inputs(a = "||ads.example^\n||new.example^")))
        assertNotEquals(base, ShieldCacheKey.compute("v", inputs(b = "||track.example^ ")))
        // an added list file (what Part 3's auto-updated lists will be) also changes it
        assertNotEquals(base, ShieldCacheKey.compute("v", inputs() + FilterInput.of("downloaded-list", "||x^".toByteArray())))
    }
    @Test fun engineVersionAndFormatChangeTheKey() {
        val base = ShieldCacheKey.compute("adblock 0.14.0", inputs())
        assertNotEquals(base, ShieldCacheKey.compute("adblock 0.15.0", inputs()))
        assertNotEquals(base, ShieldCacheKey.compute("adblock 0.14.0", inputs(), formatVersion = ShieldCache.FORMAT + 1))
    }
    @Test fun nameIsPartOfTheKeyNotJustContent() {
        val a = ShieldCacheKey.compute("v", listOf(FilterInput.of("one", "x".toByteArray()), FilterInput.of("two", "y".toByteArray())))
        val b = ShieldCacheKey.compute("v", listOf(FilterInput.of("one", "y".toByteArray()), FilterInput.of("two", "x".toByteArray())))
        assertNotEquals(a, b)
    }
    @Test fun snapshotRoundTrips() {
        val c = ShieldCache(dir); val k = ShieldCacheKey.compute("v", inputs())
        assertNull(c.load("standard", k))
        assertTrue(c.store("standard", k, 141529, payload))
        val s = c.load("standard", k)!!
        assertEquals(141529, s.ruleCount); assertArrayEquals(payload, s.payload)
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".tmp") })
    }
    @Test fun changedKeyIsAMissAndTheOldSnapshotIsPruned() {
        val c = ShieldCache(dir); val k1 = ShieldCacheKey.compute("v", inputs()); val k2 = ShieldCacheKey.compute("v", inputs(a = "||other^"))
        c.store("standard", k1, 1, payload)
        assertNull(c.load("standard", k2))
        c.store("standard", k2, 2, payload)
        assertNull(c.load("standard", k1)); assertEquals(2, c.load("standard", k2)!!.ruleCount)
        assertEquals(1, dir.listFiles()!!.size)
    }
    @Test fun slotsDoNotShareFilesOrPruneEachOther() {
        val c = ShieldCache(dir); val k = ShieldCacheKey.compute("v", inputs())
        c.store("standard", k, 1, payload); c.store("strict", k, 2, payload)
        assertEquals(1, c.load("standard", k)!!.ruleCount); assertEquals(2, c.load("strict", k)!!.ruleCount)
    }
    @Test fun corruptPayloadIsDeletedAndReportedAsAMiss() {
        val c = ShieldCache(dir); val k = ShieldCacheKey.compute("v", inputs()); c.store("standard", k, 1, payload)
        val f = dir.listFiles()!!.single(); val b = f.readBytes(); b[b.size - 10] = (b[b.size - 10] + 1).toByte(); f.writeBytes(b)
        assertNull(c.load("standard", k)); assertFalse(f.exists())
    }
    @Test fun truncatedAndGarbageFilesAreDeleted() {
        val c = ShieldCache(dir); val k = ShieldCacheKey.compute("v", inputs()); c.store("standard", k, 1, payload)
        val f = dir.listFiles()!!.single(); f.writeBytes(f.readBytes().copyOf(120))
        assertNull(c.load("standard", k)); assertFalse(f.exists())
        f.writeBytes(ByteArray(10)); assertNull(c.load("standard", k)); assertFalse(f.exists())
        f.writeBytes(ByteArray(400) { 9 }); assertNull(c.load("standard", k)); assertFalse(f.exists())
    }
    @Test fun headerKeyMustMatchEvenWhenTheFileNameCollides() {
        val c = ShieldCache(dir); val k1 = ShieldCacheKey.compute("v", inputs())
        c.store("standard", k1, 1, payload)
        // same first 16 digits, different tail: the name collides but the stored key does not match
        val k2 = k1.take(16) + "0".repeat(48)
        assertNull(c.load("standard", k2))
    }
    @Test fun sweepRemovesTempFilesAndUnknownSlots() {
        val c = ShieldCache(dir); val k = ShieldCacheKey.compute("v", inputs()); c.store("standard", k, 1, payload)
        File(dir, "standard-abc.snap.tmp").writeText("x"); File(dir, "old-slot-1.snap").writeText("x")
        c.sweep(setOf("standard"))
        assertEquals(listOf("standard"), dir.listFiles()!!.map { it.name.substringBefore('-') })
    }
}
