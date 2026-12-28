package io.github.mackweb.browser.engine

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

/**
 * The "a newer Mack is out" check. Mack is installed from GitHub releases, so nothing else tells its user that one exists. One anonymous
 * GET of the public latest release: no token, no id, nothing about the user or the device. Only the version tag is read from the answer;
 * the page that is opened is built here ([pageUrl]), and nothing is downloaded or installed. See PRIVACY.md.
 */
object UpdateCheck {
    const val API_URL = "https://api.github.com/repos/mayank-sarathe/Mack-Web-Browser/releases/latest"
    const val PAGE_PREFIX = "https://github.com/mayank-sarathe/Mack-Web-Browser/"
    const val USER_AGENT = "MackWebBrowser-UpdateCheck"
    const val INTERVAL_MS = 86_400_000L
    private const val TIMEOUT_MS = 5_000
    /** An answer longer than this is not read. */
    const val MAX_BYTES = 512 * 1024
    /** `v2.0.11` or `2.0.11`: digits and dots only, so a tag is also safe to put in an address. */
    private val VERSION = Regex("""v?[0-9]{1,4}(\.[0-9]{1,4}){1,3}""")

    private fun numbers(version: String): List<Int>? =
        if (VERSION.matches(version)) version.removePrefix("v").split('.').map { it.toInt() } else null

    /** The tag without its "v", as it is said to the user. */
    fun name(tag: String) = tag.removePrefix("v")

    /** True only when both are well formed and [candidate] is the higher one; a missing part counts as 0. */
    fun isNewer(candidate: String?, than: String): Boolean {
        val a = numbers(candidate ?: return false) ?: return false
        val b = numbers(than) ?: return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val d = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
            if (d != 0) return d > 0
        }
        return false
    }

    /** The release's tag, or null for a draft, a pre-release, a tag that is not a version and anything that is not such an answer. */
    fun latestTag(json: String): String? {
        val release = try { MiniJson.parse(json) as? Map<*, *> } catch (_: Exception) { null } ?: return null
        if (release["draft"] != false || release["prerelease"] != false) return null
        return (release["tag_name"] as? String)?.takeIf { VERSION.matches(it) }
    }

    /** Always under [PAGE_PREFIX]; the list's latest release when the tag is not a version. */
    fun pageUrl(tag: String) = PAGE_PREFIX + if (VERSION.matches(tag)) "releases/tag/$tag" else "releases/latest"

    /** At most one automatic request a day. [lastAttempt] is null before the first; a clock moved by a day or more either way is due. */
    fun checkDue(on: Boolean, nowMillis: Long, lastAttempt: Long?): Boolean =
        on && (lastAttempt == null || abs(nowMillis - lastAttempt) >= INTERVAL_MS)

    /** What is on screen when the notice wants to appear. */
    data class Screen(
        val inFront: Boolean,
        /** A private tab is in front, or there is no tab. */
        val privateTab: Boolean,
        val guest: Boolean,
        /** The setup guide is open, or was not finished or skipped yet. */
        val setupPending: Boolean,
        /** The tab list, the private lock or a full-screen video covers the page. */
        val covered: Boolean,
        /** A dialog, sheet, card, menu or screen share. */
        val otherOnTop: Boolean,
    ) {
        /** A notice that is up has to go. */
        val mustHide get() = !inFront || privateTab || guest || setupPending || covered
        val free get() = !mustHide && !otherOnTop
    }

    /** Once for each new version: newer than the installed one, and newer than the last one announced ([announced]). */
    fun shouldShow(on: Boolean, latest: String?, installed: String, announced: String?, screen: Screen): Boolean =
        on && screen.free && isNewer(latest, installed) && (announced == null || isNewer(latest, announced))

    /**
     * One attempt: the latest release's tag, or null on any failure (offline, rate limit, odd answer). No cookie, token or referrer is
     * set and no redirect is followed. Blocking: call off the main thread.
     */
    fun fetch(open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }): String? = try {
        val c = open(URL(API_URL))
        try {
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.connectTimeout = TIMEOUT_MS; c.readTimeout = TIMEOUT_MS
            c.setRequestProperty("User-Agent", USER_AGENT)
            c.setRequestProperty("Accept", "application/vnd.github+json")
            if (c.responseCode == 200) c.inputStream.use { read(it) }?.let { latestTag(it) } else null
        } finally { c.disconnect() }
    } catch (_: Exception) { null }

    private fun read(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toString("UTF-8")
            out.write(buffer, 0, n)
            if (out.size() > MAX_BYTES) return null
        }
    }
}
