package io.github.mackweb.browser.engine

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.CRC32

/**
 * What a normal tab needs to come back with its Back history: the address it shows, the addresses in its Back/Forward list (so
 * "Forget this site" can find them), and the engine's own saved state as named byte arrays. Never made for a private tab.
 */
class TabSnapshot(val url: String, val historyUrls: List<String>, val parts: Map<String, ByteArray>)

/** The file form of a [TabSnapshot]. The byte arrays are written as they are, never as a marshalled Android `Parcel`. */
object TabStateCodec {
    private const val MAGIC = 0x4D545331 // "MTS1"
    private const val VERSION = 1
    /** A WebView keeps about 50 steps. More than this is refused: an address left out could not be found by "Forget this site". */
    const val MAX_URLS = 200
    const val MAX_PARTS = 16

    fun encode(s: TabSnapshot): ByteArray? {
        if (s.parts.isEmpty() || s.parts.size > MAX_PARTS || s.historyUrls.size > MAX_URLS) return null
        val out = ByteArrayOutputStream()
        val d = DataOutputStream(out)
        fun put(b: ByteArray) { d.writeInt(b.size); d.write(b) }
        d.writeInt(MAGIC); d.writeInt(VERSION)
        put(s.url.toByteArray(Charsets.UTF_8))
        d.writeInt(s.historyUrls.size)
        s.historyUrls.forEach { put(it.toByteArray(Charsets.UTF_8)) }
        d.writeInt(s.parts.size)
        s.parts.forEach { (name, bytes) -> put(name.toByteArray(Charsets.UTF_8)); put(bytes) }
        d.writeInt(checksum(out.toByteArray(), out.size()))
        return out.toByteArray()
    }

    /** Null for anything that is not a whole, undamaged file of this version. */
    fun decode(b: ByteArray): TabSnapshot? {
        if (b.size < 12) return null
        val end = b.size - 4
        if (DataInputStream(b.inputStream(end, 4)).readInt() != checksum(b, end)) return null
        val d = DataInputStream(b.inputStream(0, end))
        return try {
            if (d.readInt() != MAGIC || d.readInt() != VERSION) return null
            // Every length is checked against what is left before anything is allocated.
            fun bytes(): ByteArray {
                val n = d.readInt()
                if (n < 0 || n > d.available()) throw IOException("bad length")
                return ByteArray(n).also { d.readFully(it) }
            }
            fun count(max: Int) = d.readInt().also { if (it < 0 || it > max) throw IOException("bad count") }
            val url = String(bytes(), Charsets.UTF_8)
            val urls = List(count(MAX_URLS)) { String(bytes(), Charsets.UTF_8) }
            val parts = LinkedHashMap<String, ByteArray>()
            repeat(count(MAX_PARTS)) { val name = String(bytes(), Charsets.UTF_8); parts[name] = bytes() }
            if (d.available() != 0 || parts.isEmpty()) null else TabSnapshot(url, urls, parts)
        } catch (_: IOException) { null }
    }

    private fun checksum(b: ByteArray, length: Int) = CRC32().also { it.update(b, 0, length) }.value.toInt()
}

/**
 * One profile's saved tab states, a file for each tab. Every method may be called from any thread.
 *
 * A write is usually queued: take [stamp] when the state is read from the tab and hand it to [write]. A [delete], [wipe] or
 * [removeWhere] made after that stamp wins, so a queued older write never brings back what was just removed.
 */
class TabStateFiles(private val dir: File, private val maxFile: Int = 1 shl 20, private val maxTotal: Long = 20L shl 20) {
    private var seq = 0L
    private var wipedAt = 0L
    private val deletedAt = HashMap<String, Long>()

    @Synchronized fun stamp(): Long = seq

    @Synchronized fun write(key: String, snapshot: TabSnapshot, stamp: Long = seq) {
        if (!valid(key) || wipedAt > stamp || (deletedAt[key] ?: 0L) > stamp) return
        val file = file(key)
        val bytes = TabStateCodec.encode(snapshot)
        // Too big or nothing to keep: what was saved before is out of date.
        if (bytes == null || bytes.size > maxFile) { file.delete(); return }
        val temp = File(dir, "$key$TEMP")
        try {
            if (file.length() == bytes.size.toLong() && file.readBytes().contentEquals(bytes)) { file.setLastModified(System.currentTimeMillis()); return }
            dir.mkdirs()
            temp.writeBytes(bytes)
            if (!temp.renameTo(file)) throw IOException("rename failed")
            prune(keep = file)
        } catch (_: IOException) { temp.delete(); file.delete() } // disk full: no half file and no stale one
    }

    @Synchronized fun read(key: String): TabSnapshot? {
        if (!valid(key)) return null
        val file = file(key)
        if (!file.isFile || file.length() > maxFile) return null
        return try { TabStateCodec.decode(file.readBytes()) } catch (_: IOException) { null }
    }

    @Synchronized fun delete(key: String) {
        if (!valid(key)) return
        deletedAt[key] = ++seq
        file(key).delete(); File(dir, "$key$TEMP").delete()
    }

    /** Deletes every file whose tab is not in [keys]. */
    @Synchronized fun retain(keys: Set<String>) {
        all().filter { !it.name.endsWith(END) || it.name.removeSuffix(END) !in keys }.forEach { it.delete() }
    }

    /** Deletes the states that show, or can go Back or Forward to, an address [covers] answers true for. Unreadable files go too. */
    @Synchronized fun removeWhere(covers: (String) -> Boolean) {
        wipedAt = ++seq // a queued write may hold such an address; the next save writes the others again
        all().forEach { f ->
            val s = if (f.name.endsWith(END)) read(f.name.removeSuffix(END)) else null
            if (s == null || covers(s.url) || s.historyUrls.any(covers)) f.delete()
        }
    }

    @Synchronized fun wipe() {
        wipedAt = ++seq
        deletedAt.clear()
        all().forEach { it.delete() }
        dir.delete()
    }

    private fun prune(keep: File) {
        val files = all()
        var total = files.sumOf { it.length() }
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= maxTotal) break
            if (f == keep) continue
            total -= f.length(); f.delete()
        }
    }

    private fun all(): List<File> = dir.listFiles()?.filter { it.isFile }.orEmpty()
    private fun file(key: String) = File(dir, "$key$END")
    /** Keys come back from preferences: nothing that could name a file elsewhere. */
    private fun valid(key: String) = key.length in 1..64 && key.all { it.isLetterOrDigit() || it == '-' }

    private companion object {
        const val END = ".state"
        const val TEMP = ".tmp"
    }
}
