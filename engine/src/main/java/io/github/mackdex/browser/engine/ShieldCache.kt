package io.github.mackdex.browser.engine

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.zip.CRC32

/** One filter file that feeds an engine: a name (stable across runs) and a way to read its bytes. */
class FilterInput(val name: String, val open: () -> InputStream) {
    companion object { fun of(name: String, bytes: ByteArray) = FilterInput(name) { bytes.inputStream() } }
}

/**
 * Cache key for a compiled adblock engine: SHA-256 over the cache format version, the engine library version and every filter file
 * that went into the engine (name, length and content, in name order). Change any of them, including a list that was
 * updated on disk, and the key changes, so a stale snapshot is never loaded and the engine is rebuilt from the new text.
 */
object ShieldCacheKey {
    fun compute(engineVersion: String, inputs: List<FilterInput>, formatVersion: Int = ShieldCache.FORMAT): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("mdx-shield-cache\nformat=$formatVersion\nengine=$engineVersion\n".toByteArray())
        val buf = ByteArray(64 * 1024)
        for (f in inputs.sortedBy { it.name }) {
            var n = 0L
            val inner = MessageDigest.getInstance("SHA-256")
            f.open().use { s -> while (true) { val r = s.read(buf); if (r < 0) break; inner.update(buf, 0, r); n += r } }
            md.update("file=${f.name};len=$n;sha=".toByteArray()); md.update(inner.digest()); md.update('\n'.code.toByte())
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

/**
 * Compiled-engine snapshots on disk, one file per slot (for example `standard`, `strict`) named by the first 16 hex digits of the key.
 * A file is only trusted when its header repeats the full key, the length and a CRC-32 of the payload; anything else is deleted and
 * reported as a miss so the caller compiles fresh. Writes go to a temp file first and are renamed into place.
 */
class ShieldCache(private val dir: File) {
    class Snapshot(val ruleCount: Int, val payload: ByteArray)

    private fun fileFor(slot: String, key: String) = File(dir, "$slot-${key.take(16)}.snap")

    fun load(slot: String, key: String): Snapshot? {
        val f = fileFor(slot, key)
        if (!f.isFile) return null
        return try {
            val all = f.readBytes()
            val bb = ByteBuffer.wrap(all)
            if (all.size < HEADER) throw IOException("short")
            if (bb.int != MAGIC) throw IOException("magic")
            if (bb.int != FORMAT) throw IOException("format")
            val k = ByteArray(64).also { bb.get(it) }
            if (String(k) != key) throw IOException("key")
            val rules = bb.int; val len = bb.int; val crc = bb.int
            if (len < 0 || all.size - HEADER != len) throw IOException("length")
            val payload = all.copyOfRange(HEADER, all.size)
            if (CRC32().also { it.update(payload) }.value.toInt() != crc) throw IOException("crc")
            Snapshot(rules, payload)
        } catch (e: Exception) { f.delete(); null }
    }

    fun discard(slot: String, key: String) { fileFor(slot, key).delete() }

    /** Stores [payload] for [slot]/[key] and removes older snapshots of that slot. False when the disk write failed. */
    fun store(slot: String, key: String, ruleCount: Int, payload: ByteArray): Boolean {
        return try {
            dir.mkdirs()
            val out = fileFor(slot, key)
            val tmp = File(dir, "${out.name}.tmp")
            val bb = ByteBuffer.allocate(HEADER + payload.size)
            bb.putInt(MAGIC).putInt(FORMAT).put(key.toByteArray()).putInt(ruleCount).putInt(payload.size)
                .putInt(CRC32().also { it.update(payload) }.value.toInt()).put(payload)
            tmp.writeBytes(bb.array())
            if (!tmp.renameTo(out)) { tmp.delete(); return false }
            dir.listFiles { x -> x.name.startsWith("$slot-") && x != out }?.forEach { it.delete() }
            true
        } catch (e: Exception) { false }
    }

    /** Removes everything that is not a snapshot (leftover temp files, files of slots that no longer exist). */
    fun sweep(validSlots: Set<String>) {
        dir.listFiles()?.forEach { f -> if (f.name.endsWith(".tmp") || validSlots.none { f.name.startsWith("$it-") }) f.delete() }
    }

    companion object {
        /** Bump when the header or payload meaning changes: every older snapshot then misses and is rebuilt. */
        const val FORMAT = 1
        private const val MAGIC = 0x4D445343 // "MDSC"
        private const val HEADER = 4 + 4 + 64 + 4 + 4 + 4
    }
}
