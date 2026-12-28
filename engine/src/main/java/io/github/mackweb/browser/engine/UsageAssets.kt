package io.github.mackweb.browser.engine

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.random.Random

/**
 * The usage counts as the app sends them: GitHub counts how often each file of a release was downloaded, so one count is one anonymous GET
 * of a tiny file named after it, on the prerelease tagged [TAG]. There is no body, no id and no server of the developer's. The names are
 * the ones in `tools/usage-counters.txt` (checked by a test) plus one `version-` file per release.
 */
object UsageAssets {
    const val REPO = "mayank-sarathe/mack-usage-counters"
    const val TAG = "usage-counters"
    const val BASE_URL = "https://github.com/$REPO/releases/download/$TAG/"
    /** GitHub answers [BASE_URL] with a redirect to a host under githubusercontent.com. */
    private const val MAX_HOPS = 4
    private const val DAY_MS = 86_400_000L
    /** A count still unsent this long after it was due is dropped. */
    const val STALE_MS = 3 * DAY_MS
    const val MIN_GAP_MS = 60_000L
    const val MAX_GAP_MS = 5 * 60_000L

    fun url(counter: String) = "$BASE_URL$counter.txt"

    fun versionCounter(version: String) = "version-" + if (UsageCounts.VERSION.matches(version)) version else "other"

    /**
     * The counters of today's ping, or none when a ping is not due: `daily`, the version, the Android bucket and the form factor, plus
     * `weekly`, `monthly` and `first` when this is the first ping of the week, of the month or ever.
     */
    fun ping(version: String, sdk: Int, smallestWidthDp: Int, today: Long, lastDay: Long?): List<String> {
        if (!UsageCounts.pingDue(today, lastDay)) return emptyList()
        return listOfNotNull(
            "daily", versionCounter(version), "android-" + UsageCounts.androidBucket(sdk).replace("+", "-up"), // GitHub renames a "+" in a file name
            "device-" + UsageCounts.deviceClass(smallestWidthDp),
            "weekly".takeIf { lastDay == null || UsageCounts.week(lastDay) != UsageCounts.week(today) },
            "monthly".takeIf { lastDay == null || UsageCounts.month(lastDay) != UsageCounts.month(today) },
            "first".takeIf { lastDay == null },
        )
    }

    /** One counter per question. */
    fun answers(s: UsageState): List<String> = listOf(
        "layout-" + s.layout.answer, "shields-" + s.shields.answer, "private_lock-" + onOff(s.privateLock),
        "drive_sync-" + onOff(s.driveSync), "sponsorblock-" + onOff(s.sponsorBlock),
    )

    private fun onOff(b: Boolean) = if (b) "on" else "off"

    /** Everything one day sends: the ping, and with the week's first ping the feature answers. */
    fun today(version: String, sdk: Int, smallestWidthDp: Int, state: UsageState, today: Long, lastDay: Long?): List<String> {
        val ping = ping(version, sdk, smallestWidthDp, today, lastDay)
        return if ("weekly" in ping) ping + answers(state) else ping
    }

    /** Only HTTPS, and only GitHub. */
    fun allowedHop(url: String): Boolean = try {
        val u = URL(url)
        u.protocol == "https" && u.userInfo == null && (u.host == "github.com" || u.host.endsWith(".githubusercontent.com"))
    } catch (_: IOException) { false }

    /**
     * One attempt at one anonymous GET, following GitHub's redirect. No cookie, token or referrer is set; the user agent is fixed.
     * True when the file came back. Blocking: call off the main thread.
     */
    fun get(url: String, open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }): Boolean = try {
        var next = url
        var result: Boolean? = null
        var hops = 0
        while (result == null && hops++ < MAX_HOPS && allowedHop(next)) {
            val c = open(URL(next))
            try {
                c.instanceFollowRedirects = false
                c.useCaches = false
                c.connectTimeout = UsageCounts.TIMEOUT_MS; c.readTimeout = UsageCounts.TIMEOUT_MS
                c.setRequestProperty("User-Agent", UsageCounts.USER_AGENT)
                c.setRequestProperty("Accept", "*/*")
                val code = c.responseCode
                if (code in 301..308 && code != 304) {
                    val location = c.getHeaderField("Location")
                    if (location == null) result = false else next = URL(URL(next), location).toString()
                } else {
                    if (code == 200) c.inputStream.use { it.read(ByteArray(64)) }
                    result = code == 200
                }
            } finally { c.disconnect() }
        }
        result == true
    } catch (_: Exception) { false }

    /** Up to six hours, drawn separately for every counter. */
    fun due(counters: List<String>, nowMillis: Long, random: Random): List<PendingCount> =
        counters.map { PendingCount(it, nowMillis + UsageCounts.delayMillis(random)) }
}

/** A counter waiting for its own random time. */
data class PendingCount(val counter: String, val dueMillis: Long)

/** What the app keeps about usage counts, on the device only. */
interface UsageStore {
    /** The Settings switch. On until the user turns it off. */
    var on: Boolean
    /** The user answered the notice (or used the switch). Nothing is planned or sent before that. */
    var noticed: Boolean
    /** The UTC day of the last planned ping; null before the first one. */
    var lastDay: Long?
    /** Lines of "due counter". */
    var queue: String
    /** The last ten attempts, lines of "day counter ok|failed", newest last. */
    var log: String
}

/** What is planned, sent and shown. Callers on different threads share one lock through [store]. */
class UsageCounter(private val store: UsageStore) {
    private val active get() = store.on && store.noticed

    fun pending(): List<PendingCount> = store.queue.lines().mapNotNull { line ->
        val (due, counter) = line.split(' ', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
        PendingCount(counter, due.toLongOrNull() ?: return@mapNotNull null)
    }

    private fun save(list: List<PendingCount>) { store.queue = list.joinToString("\n") { "${it.dueMillis} ${it.counter}" } }

    /** The last ten attempts, newest first. */
    fun recent(): List<String> = store.log.lines().filter { it.isNotEmpty() }.reversed()

    fun setOn(on: Boolean) = synchronized(store) {
        store.on = on; store.noticed = true
        if (!on) store.queue = ""
    }

    /**
     * Puts today's counters in the queue, once a day; nothing while off or before the notice was answered. The caller must not call this
     * for a guest session or while a private tab is in front.
     */
    fun plan(version: String, sdk: Int, smallestWidthDp: Int, state: UsageState, nowMillis: Long, random: Random) = synchronized(store) {
        if (!active) return@synchronized
        val day = UsageCounts.epochDay(nowMillis)
        val counters = UsageAssets.today(version, sdk, smallestWidthDp, state, day, store.lastDay)
        if (counters.isEmpty()) return@synchronized
        store.lastDay = day
        save(pending().filter { nowMillis - it.dueMillis < UsageAssets.STALE_MS } + UsageAssets.due(counters, nowMillis, random))
    }

    /** How long until the next send, or null when there is nothing to send. [justSent] keeps two requests apart even when both are overdue. */
    fun nextDelay(nowMillis: Long, justSent: Boolean, random: Random): Long? = synchronized(store) {
        if (!active) return@synchronized null
        val first = pending().minOfOrNull { it.dueMillis } ?: return@synchronized null
        val wait = (first - nowMillis).coerceIn(0, UsageCounts.MAX_DELAY_MS)
        if (justSent) maxOf(wait, random.nextLong(UsageAssets.MIN_GAP_MS, UsageAssets.MAX_GAP_MS)) else wait
    }

    /**
     * Sends at most one due counter through [send]. It leaves the queue before the attempt, so a failure or a killed process never
     * repeats it. True when a request was made.
     */
    fun sendOne(nowMillis: Long, send: (url: String) -> Boolean): Boolean {
        val next = synchronized(store) {
            if (!active) return false
            val list = pending().filter { nowMillis - it.dueMillis < UsageAssets.STALE_MS }
            val next = list.filter { it.dueMillis <= nowMillis }.minByOrNull { it.dueMillis }
            save(if (next == null) list else list - next)
            next
        } ?: return false
        val ok = send(UsageAssets.url(next.counter))
        synchronized(store) {
            val line = "${java.time.LocalDate.ofEpochDay(UsageCounts.epochDay(nowMillis))} ${next.counter} ${if (ok) "ok" else "failed"}"
            store.log = (store.log.lines().filter { it.isNotEmpty() } + line).takeLast(10).joinToString("\n")
        }
        return true
    }
}
