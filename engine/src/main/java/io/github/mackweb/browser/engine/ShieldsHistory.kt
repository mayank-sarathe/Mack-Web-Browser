package io.github.mackweb.browser.engine

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Where [ShieldsHistory] keeps its text (SharedPreferences in the app, a string in tests). */
interface HistoryStorage {
    fun read(): String
    fun write(text: String)
}

/**
 * The one local store behind every Shields number: the Start Pages (Classic and Material You), the Shields popup, Settings and `mack://shields`.
 * It keeps only a hostname, a count and a day: never a full URL, a path, a query string, a page title or an account. Day buckets older than
 * [retentionDays] are dropped and each day holds at most [maxDomainsPerDay] hostnames (the rest are counted under [OTHER]).
 *
 * The engine only tells us that a request was blocked, not why, so the only honest breakdown is per blocked hostname; ads, trackers, scripts
 * and cosmetic hiding are not counted separately.
 */
class ShieldsHistory(
    private val storage: HistoryStorage,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
    val retentionDays: Int = 30,
    val maxDomainsPerDay: Int = 150,
) {
    private class Day(var total: Long = 0, val hosts: LinkedHashMap<String, Long> = LinkedHashMap())

    private val days = LinkedHashMap<String, Day>()
    private var allTime = 0L
    private var seeded = false
    private var since: String? = null      // first day a hostname was recorded
    private var dirty = false
    private var lastFlush = 0L

    init { load() }

    private fun dayKey(ms: Long = clock()): String = LocalDate.ofInstant(Instant.ofEpochMilli(ms), zone).toString()

    /** The hostname of a blocked request, or null. Strips scheme, credentials, port, path, query and fragment; lower-cases. */
    fun cleanHost(raw: String?): String? {
        var h = raw?.trim()?.lowercase() ?: return null
        h = h.substringAfter("://", h).substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@').substringBefore(':').trim('.')
        if (h.isEmpty() || h.length > 253 || h.any { !(it.isLetterOrDigit() || it == '.' || it == '-') }) return null
        return h
    }

    /** One blocked request to [host] (any form of address; only the hostname is kept). */
    @Synchronized fun record(host: String?) {
        val key = dayKey()
        val d = days.getOrPut(key) { Day() }
        d.total++; allTime++
        val h = cleanHost(host)
        if (h != null) {
            if (since == null) since = key
            if (d.hosts.containsKey(h) || d.hosts.size < maxDomainsPerDay) d.hosts[h] = (d.hosts[h] ?: 0L) + 1 else d.hosts[OTHER] = (d.hosts[OTHER] ?: 0L) + 1
        }
        evict(); dirty = true
        val now = clock(); if (now - lastFlush > 5000) flush()
    }

    /**
     * Carries the totals from before this store existed (today's count and the cumulative count) over once, as aggregates only:
     * those requests have no hostname, so they show in the numbers but not in the per-domain list.
     */
    @Synchronized fun seedOnce(todayBefore: Long, allTimeBefore: Long) {
        if (seeded) return
        seeded = true
        if (todayBefore > 0) days.getOrPut(dayKey()) { Day() }.let { it.total += todayBefore }
        allTime += maxOf(allTimeBefore, todayBefore)
        dirty = true; flush()
    }

    @Synchronized fun today(): Long = days[dayKey()]?.total ?: 0L
    @Synchronized fun last7Days(): Long = sum(7)
    @Synchronized fun allTime(): Long = allTime
    @Synchronized fun hasPerDomainData(): Boolean = days.values.any { d -> d.hosts.isNotEmpty() }
    /** The first day with a recorded hostname (yyyy-MM-dd), or null while none has been recorded. */
    @Synchronized fun domainsSince(): String? = since

    /**
     * The total of each of the last [n] days, oldest first, ending today: `yyyy-MM-dd` to count. A day with no record after the first
     * recorded day is a real zero; days before the first record this store holds are left out, never shown as zero.
     */
    @Synchronized fun dailyTotals(n: Int = 7): List<Pair<String, Long>> {
        val today = LocalDate.parse(dayKey()); val from = today.minusDays((n - 1).toLong())
        val first = days.keys.map { LocalDate.parse(it) }.filter { it <= today }.minOrNull() ?: return emptyList()
        return generateSequence(maxOf(first, from)) { it.plusDays(1) }.takeWhile { it <= today }.map { it.toString() to (days[it.toString()]?.total ?: 0L) }.toList()
    }

    /** The same days as [dailyTotals], counts only (oldest first, today last): what the Material You ribbon draws. */
    @Synchronized fun dailyCounts(n: Int): List<Long> = dailyTotals(n).map { it.second }

    private fun sum(n: Int): Long {
        val from = LocalDate.parse(dayKey()).minusDays((n - 1).toLong())
        return days.entries.filter { LocalDate.parse(it.key) >= from }.sumOf { it.value.total }
    }

    /** Hostnames with their counts over the last [n] days (1 = today), most blocked first. [OTHER] is last, whatever its count. */
    @Synchronized fun topHosts(n: Int, limit: Int = 10): List<Pair<String, Long>> {
        val from = LocalDate.parse(dayKey()).minusDays((n - 1).toLong())
        val merged = HashMap<String, Long>()
        days.forEach { (k, d) -> if (LocalDate.parse(k) >= from) d.hosts.forEach { (h, c) -> merged[h] = (merged[h] ?: 0L) + c } }
        val other = merged.remove(OTHER)
        val top = merged.entries.sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key }).take(limit).map { it.key to it.value }
        return if (other != null && other > 0) top + (OTHER to other) else top
    }

    /** Blocked requests that have a hostname in the last [n] days (the base for the proportion bars). */
    @Synchronized fun hostTotal(n: Int): Long = topHosts(n, Int.MAX_VALUE).sumOf { it.second }

    /** Deletes every count, hostname and day. Also what "Clear browsing data" calls. */
    @Synchronized fun clear() { days.clear(); allTime = 0; since = null; seeded = true; dirty = true; flush() }

    private fun evict() {
        val cutoff = LocalDate.parse(dayKey()).minusDays(retentionDays.toLong())
        val it = days.entries.iterator()
        while (it.hasNext()) if (LocalDate.parse(it.next().key) < cutoff) it.remove()
    }

    @Synchronized fun flush() {
        lastFlush = clock()
        if (!dirty) return
        dirty = false
        val sb = StringBuilder()
        sb.append("A|").append(allTime).append('|').append(if (seeded) 1 else 0).append('|').append(since ?: "").append('\n')
        days.forEach { (k, d) ->
            sb.append("D|").append(k).append('|').append(d.total).append('\n')
            d.hosts.forEach { (h, c) -> sb.append("H|").append(k).append('|').append(h).append('|').append(c).append('\n') }
        }
        storage.write(sb.toString())
    }

    private fun load() {
        for (line in storage.read().lineSequence()) {
            val p = line.split('|')
            try {
                when (p.firstOrNull()) {
                    "A" -> { allTime = p[1].toLong(); seeded = p[2] == "1"; since = p.getOrNull(3)?.takeIf { it.isNotEmpty() } }
                    "D" -> { LocalDate.parse(p[1]); days.getOrPut(p[1]) { Day() }.total = p[2].toLong() }
                    "H" -> { LocalDate.parse(p[1]); days.getOrPut(p[1]) { Day() }.hosts[p[2]] = p[3].toLong() }
                }
            } catch (_: Exception) { /* a damaged line is skipped */ }
        }
        evict()
    }

    companion object { const val OTHER = "other sites" }
}

/** Every Shields number the UI shows, from [ShieldsHistory], with one formula for the savings. Only what the engine really counts is here. */
data class PrivacyStatsSnapshot(
    val blockedToday: Long, val blocked7Days: Long, val blockedAllTime: Long,
    val estimatedBytesSavedToday: Long, val estimatedBytesSavedAllTime: Long,
    val estimatedMsSavedToday: Long, val estimatedMsSavedAllTime: Long,
    val showNumbers: Boolean, val gpcEnabled: Boolean,
    /** Blocked per day for the last seven days, oldest first ([ShieldsHistory.dailyTotals]); empty or one entry while there is too little to chart. */
    val daily: List<Pair<String, Long>> = emptyList(),
) {
    companion object {
        fun of(history: ShieldsHistory, showNumbers: Boolean, gpcEnabled: Boolean = true): PrivacyStatsSnapshot {
            val t = history.today(); val a = history.allTime()
            return PrivacyStatsSnapshot(t, history.last7Days(), a,
                PrivacyEstimates.bytesSaved(t), PrivacyEstimates.bytesSaved(a), PrivacyEstimates.millisSaved(t), PrivacyEstimates.millisSaved(a), showNumbers, gpcEnabled, history.dailyTotals(7))
        }
    }
    val dataToday get() = PrivacyEstimates.formatBytes(estimatedBytesSavedToday)
    val dataAllTime get() = PrivacyEstimates.formatBytes(estimatedBytesSavedAllTime)
    val timeToday get() = PrivacyEstimates.formatMillis(estimatedMsSavedToday)
    val timeAllTime get() = PrivacyEstimates.formatMillis(estimatedMsSavedAllTime)
}
