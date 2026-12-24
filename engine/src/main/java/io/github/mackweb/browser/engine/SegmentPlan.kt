package io.github.mackweb.browser.engine

import java.io.File

/** One byte range [start, end) of the file. [reserved] is how far a worker has claimed, [written] how far bytes are really on disk. */
class Segment(val id: Int, val start: Long, @Volatile var end: Long) {
    @Volatile var reserved = start
    @Volatile var written = start
    @Volatile var owned = false
    val remaining get() = end - reserved
    val isDone get() = written >= end
}

/** A read-only view for the UI's mini progress bar. */
class SegmentView(val start: Long, val end: Long, val written: Long)

/**
 * Who downloads which bytes. A pure, thread-safe bookkeeping class (no I/O, no Android): the file is cut into equal ranges, one per worker, and
 * a worker that runs out of work *steals* by bisecting the largest range someone else is still working on, as long as more than [minChunk]
 * bytes remain there. Workers claim bytes with [reserve] before writing them, so a range that was split can never be written past its new end.
 * [written] (not [reserved]) is what is saved and what resume continues from, so a kill between a claim and a write loses nothing.
 */
class SegmentPlan private constructor(val total: Long, val minChunk: Long) {
    private val lock = Any()
    private val list = ArrayList<Segment>()
    private var nextId = 0

    companion object {
        const val DEFAULT_MIN_CHUNK = 2L * 1024 * 1024

        /** Fresh plan: [threads] equal ranges, fewer when the file is too small for each to be at least [minChunk]. */
        fun create(total: Long, threads: Int, minChunk: Long = DEFAULT_MIN_CHUNK): SegmentPlan {
            require(total > 0) { "unknown size" }
            val p = SegmentPlan(total, minChunk)
            val n = minOf(threads.toLong().coerceAtLeast(1), maxOf(1L, total / minChunk))
            val size = total / n
            for (i in 0 until n) p.list.add(Segment(p.nextId++, i * size, if (i == n - 1) total else (i + 1) * size))
            return p
        }

        fun restore(total: Long, minChunk: Long, state: List<SegmentView>): SegmentPlan {
            val p = SegmentPlan(total, minChunk)
            state.forEach { s -> p.list.add(Segment(p.nextId++, s.start, s.end).also { it.written = s.written; it.reserved = s.written }) }
            return p
        }
    }

    /** The next range for an idle worker: an unowned unfinished one, else half of the biggest owned one. Null when nothing is left to take. */
    fun acquire(): Segment? = synchronized(lock) {
        list.firstOrNull { !it.owned && it.reserved < it.end }?.let { it.owned = true; return it }
        val victim = list.filter { it.owned && it.remaining > minChunk }.maxByOrNull { it.remaining } ?: return null
        val mid = victim.reserved + victim.remaining / 2
        val fresh = Segment(nextId++, mid, victim.end).also { it.owned = true }
        victim.end = mid
        list.add(fresh)
        fresh
    }

    /** Claims up to [n] bytes of [seg] before they are written. Returns how many may be written (0 when the range was cut short or is full). */
    fun reserve(seg: Segment, n: Int): Int = synchronized(lock) {
        val grant = minOf(n.toLong(), (seg.end - seg.reserved).coerceAtLeast(0)).toInt()
        seg.reserved += grant
        grant
    }

    fun wrote(seg: Segment, n: Int) = synchronized(lock) { seg.written += n }

    /** A worker stops (error, pause) without finishing: another can pick the range up from [Segment.written]. */
    fun release(seg: Segment) = synchronized(lock) { seg.owned = false; seg.reserved = seg.written }

    fun finish(seg: Segment) = synchronized(lock) { seg.owned = false }

    val downloaded: Long get() = synchronized(lock) { list.sumOf { (it.written - it.start).coerceAtLeast(0) } }
    val isComplete: Boolean get() = synchronized(lock) { list.all { it.isDone } }
    val segmentCount: Int get() = synchronized(lock) { list.size }
    fun view(): List<SegmentView> = synchronized(lock) { list.sortedBy { it.start }.map { SegmentView(it.start, it.end, it.written) } }

    /** True when the ranges tile [0, total) exactly, with no gap or overlap, and every byte is written. */
    fun verifyComplete(): Boolean = synchronized(lock) {
        var at = 0L
        for (s in list.sortedBy { it.start }) { if (s.start != at || !s.isDone) return false; at = s.end }
        at == total
    }

    /** Tiles [0, total) with no gap or overlap (not necessarily complete). */
    fun isConsistent(): Boolean = synchronized(lock) {
        var at = 0L
        for (s in list.sortedBy { it.start }) { if (s.start != at || s.written < s.start || s.written > s.end) return false; at = s.end }
        at == total
    }
}

/** What is saved next to the partial file so a pause, a kill or a dropped network resumes from the exact bytes. Plain lines, atomically replaced. */
class PlanState(val url: String, val total: Long, val validator: String?, val segments: List<SegmentView>) {
    fun encode(): String = buildString {
        append("mdx-seg-1\n").append(url).append('\n').append(total).append('\n').append(validator.orEmpty()).append('\n')
        segments.forEach { append(it.start).append(',').append(it.end).append(',').append(it.written).append('\n') }
    }

    companion object {
        fun decode(text: String): PlanState? {
            val l = text.split('\n')
            if (l.size < 5 || l[0] != "mdx-seg-1") return null
            val total = l[2].toLongOrNull() ?: return null
            val segs = l.drop(4).filter { it.isNotBlank() }.map { row ->
                val p = row.split(','); if (p.size != 3) return null
                SegmentView(p[0].toLongOrNull() ?: return null, p[1].toLongOrNull() ?: return null, p[2].toLongOrNull() ?: return null)
            }
            if (segs.isEmpty()) return null
            return PlanState(l[1], total, l[3].ifEmpty { null }, segs)
        }

        fun save(file: File, state: PlanState) {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(state.encode())
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }

        fun load(file: File): PlanState? = try { if (file.exists()) decode(file.readText()) else null } catch (_: Exception) { null }
    }
}

/** Server-side facts needed to choose between segmented and single-stream. */
class ProbeInfo(val rangeOk: Boolean, val total: Long, val validator: String?)

object RangeProbe {
    private val contentRange = Regex("bytes\\s+(\\d+)-(\\d+)/(\\d+)", RegexOption.IGNORE_CASE)

    /** Reads a HEAD answer. Null means "ask again with GET Range: bytes=0-0" (405/403, or the headers that matter are missing). */
    fun fromHead(code: Int, acceptRanges: String?, contentLength: Long, etag: String?, lastModified: String?): ProbeInfo? {
        if (code !in 200..299) return null
        if (contentLength <= 0 || acceptRanges == null) return null
        val ok = acceptRanges.contains("bytes", true) && !acceptRanges.contains("none", true)
        return ProbeInfo(ok, contentLength, etag ?: lastModified)
    }

    /** Reads the answer to GET with Range: bytes=0-0. 206 plus a Content-Range total means ranges work; 200 means the server ignores them. */
    fun fromRangeZero(code: Int, contentRangeHeader: String?, contentLength: Long, etag: String?, lastModified: String?): ProbeInfo {
        if (code == 206) {
            val total = contentRangeHeader?.let { contentRange.find(it) }?.groupValues?.get(3)?.toLongOrNull()
            if (total != null && total > 0) return ProbeInfo(true, total, etag ?: lastModified)
        }
        return ProbeInfo(false, if (code == 200) contentLength else -1L, etag ?: lastModified)
    }
}

/** 429 / 503 slow-downs: halve the connections toward one, remembered per host for this session. */
object ThreadPolicy {
    val choices = listOf(1, 4, 8, 16)
    const val AUTO = 8
    fun backoff(threads: Int): Int = when { threads >= 16 -> 8; threads >= 8 -> 4; threads >= 4 -> 2; else -> 1 }
    fun isThrottle(code: Int) = code == 429 || code == 503
    /** Whether the saved link has expired and needs a fresh one ("Refresh link"). */
    fun isExpired(code: Int) = code == 403 || code == 410 || code == 401

    /** A fresh link is accepted only for the same file: same size, and the same validator when both sides have one. */
    fun sameFile(oldTotal: Long, oldValidator: String?, newTotal: Long, newValidator: String?) =
        oldTotal == newTotal && (oldValidator == null || newValidator == null || oldValidator == newValidator)
}

/**
 * Remembers which hosts told us to slow down (429/503) and the connection count they tolerated. The limit expires after [ttlMs]: a server that
 * throttled once (or a link that was briefly shared with another download) must not hold every later download of that host to one connection until
 * the app is restarted, which is what an endless limit did.
 */
class HostBackoff(private val clock: () -> Long = System::currentTimeMillis, private val ttlMs: Long = TTL_MS) {
    private class Entry(val limit: Int, val at: Long)
    private val map = java.util.concurrent.ConcurrentHashMap<String, Entry>()
    private fun live(host: String): Entry? = map[host]?.takeIf { clock() - it.at < ttlMs }
    fun limit(host: String, wanted: Int): Int = minOf(wanted, live(host)?.limit ?: Int.MAX_VALUE)
    fun slowDown(host: String, current: Int): Int {
        val n = ThreadPolicy.backoff(current)
        map.compute(host) { _, old -> Entry(minOf(n, old?.takeIf { clock() - it.at < ttlMs }?.limit ?: Int.MAX_VALUE), clock()) }
        return n
    }
    fun clear() = map.clear()
    companion object { const val TTL_MS = 5L * 60 * 1000 }
}
