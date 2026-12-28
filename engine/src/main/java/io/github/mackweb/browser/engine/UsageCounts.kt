package io.github.mackweb.browser.engine

import java.time.LocalDate
import kotlin.random.Random

/** The desktop layout, by the same names as the ui module's `LayoutStyle`. */
enum class UsageLayout(val answer: String) { AUTO("auto"), MACOS("bar_dock"), WIN11("centered"), WIN10("classic"), CHROMEOS("shelf") }

/** The default Shields mode, by the same names as the shields module's `ShieldsMode`. */
enum class UsageShields(val answer: String) { STANDARD("standard"), STRICT("strict"), MAXIMUM("maximum"), OFF("off") }

/** The few settings that are counted. Nothing here comes from a page, a tab or an account. */
data class UsageState(
    val layout: UsageLayout,
    val shields: UsageShields,
    val privateLock: Boolean,
    val driveSync: Boolean,
    val sponsorBlock: Boolean,
)

/**
 * The anonymous usage counts: the exact bodies of the daily ping and of each feature answer. There is no id of any kind, no device
 * model, no locale and no time of day. Each body is one request; an answer is never sent together with the ping or with another answer,
 * so they cannot be joined. The receiving side of these bodies is `server/`, kept for later: the app does not send them. What it sends today
 * is in [UsageAssets]. `server/sample-payloads.jsonl` is checked against both.
 * Days are UTC epoch days. Pure logic, no I/O: nothing in here sends anything.
 */
object UsageCounts {
    const val USER_AGENT = "MackWebBrowser-UsageCount"
    const val TIMEOUT_MS = 5_000
    const val MAX_DELAY_MS = 6 * 60 * 60 * 1000L
    /** A last ping at most this far in the future is a clock that was set back, so nothing is sent; further off is ignored. */
    private const val CLOCK_SLACK_DAYS = 31
    internal val VERSION = Regex("""[0-9]{1,3}(\.[0-9]{1,3}){1,3}""")

    fun epochDay(nowMillis: Long): Long = Math.floorDiv(nowMillis, 86_400_000L)

    fun androidBucket(sdk: Int): String = when {
        sdk <= 32 -> "11-12"
        sdk <= 34 -> "13-14"
        else -> "15+"
    }

    fun deviceClass(smallestWidthDp: Int): String = if (smallestWidthDp >= 600) "tablet" else "phone"

    /** At most one ping a day. [lastDay] is null when this install has never pinged. */
    fun pingDue(today: Long, lastDay: Long?): Boolean = lastDay == null || lastDay < today || lastDay - today > CLOCK_SLACK_DAYS

    /**
     * The daily ping, or null when one is not due. `weekly` and `monthly` say this is the first ping of the calendar week (from Monday)
     * or month, `first` that it is the first ever. The caller remembers [today] as the last day once it has tried to send: one attempt only.
     */
    fun ping(version: String, debug: Boolean, sdk: Int, smallestWidthDp: Int, today: Long, lastDay: Long?): String? {
        if (!pingDue(today, lastDay)) return null
        val v = if (VERSION.matches(version)) version else "other"
        val weekly = lastDay == null || week(lastDay) != week(today)
        val monthly = lastDay == null || month(lastDay) != month(today)
        return """{"q":"ping","version":"$v","channel":"${if (debug) "debug" else "release"}","android":"${androidBucket(sdk)}",""" +
            """"device":"${deviceClass(smallestWidthDp)}","daily":true,"weekly":$weekly,"monthly":$monthly,"first":${lastDay == null}}"""
    }

    /** One body per question, in no order that matters: each is sent on its own at its own [delayMillis]. */
    fun answers(s: UsageState): List<String> = listOf(
        answer("layout", s.layout.answer),
        answer("shields", s.shields.answer),
        answer("private_lock", onOff(s.privateLock)),
        answer("drive_sync", onOff(s.driveSync)),
        answer("sponsorblock", onOff(s.sponsorBlock)),
    )

    /** How long to hold one request back: up to six hours, drawn separately for every request. */
    fun delayMillis(random: Random): Long = random.nextLong(MAX_DELAY_MS + 1)

    private fun answer(q: String, a: String) = """{"q":"$q","a":"$a"}"""
    private fun onOff(b: Boolean) = if (b) "on" else "off"
    internal fun week(day: Long) = Math.floorDiv(day + 3, 7L) // epoch day 0 was a Thursday
    internal fun month(day: Long) = LocalDate.ofEpochDay(day).let { it.year * 12 + it.monthValue }
}
