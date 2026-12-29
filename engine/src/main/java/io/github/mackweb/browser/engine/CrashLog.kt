package io.github.mackweb.browser.engine

import java.net.URLEncoder
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * The text of the crash log that stays on the device. It holds where the code failed and nothing about what the user was doing:
 * exception **class names and stack frames only, never a message** (messages can carry addresses, page text, file names, account
 * names or tokens), and never a thread's name (libraries put host names in them). Every word taken from an error is reduced to the
 * characters of a Java name, so no address can be written even by a made-up stack frame.
 */
object CrashLog {
    /** Mack's own entries. */
    const val MAX_ENTRIES = 10
    /** Android's records shown beside them: they never push one of Mack's own out. */
    const val MAX_EXITS = 3
    /** `RunningAppProcessInfo.IMPORTANCE_CACHED`: from here up nobody was using the app. */
    private const val IMPORTANCE_CACHED = 400
    /** The whole log. Entries are plain ASCII, so characters are bytes. */
    const val MAX_CHARS = 64 * 1024
    private const val MAX_FRAMES = 40
    private const val MAX_CAUSES = 4
    private const val MAX_WORD = 200
    private const val MAX_VERSION = 40
    private const val SEPARATOR = "\n\n"
    /** What a page-process entry says after the versions. The app itself kept running. */
    const val PAGE_CRASH = "a page's process crashed (Mack kept running)"
    /** One dying process is reported by every tab that shared it: reports this close together are one crash. */
    const val PAGE_CRASH_GAP_MS = 5_000L
    private const val ISSUE_PAGE = "https://github.com/mayank-sarathe/Mack-Web-Browser/issues/new"
    const val MAX_ISSUE_URL = 7000

    /** Why Android ended the app without an error Mack could catch. */
    enum class Exit(val text: String) {
        NOT_RESPONDING("Android ended Mack: it stopped responding"),
        NATIVE_CRASH("Android ended Mack: native code crashed"),
        LOW_MEMORY("Android closed Mack to free memory (not a crash)"),
    }

    fun entry(error: Throwable, at: Long, version: String, sdk: Int, mainThread: Boolean): String {
        val out = StringBuilder("${time(at)} | Mack ${word(version)} | Android API $sdk | ${if (mainThread) "main" else "background"} thread")
        val seen = ArrayList<Throwable>()
        var next: Throwable? = error
        while (next != null && seen.size <= MAX_CAUSES && seen.none { it === next }) {
            val t: Throwable = next
            out.append('\n').append(if (seen.isEmpty()) "" else "Caused by: ").append(word(t.javaClass.name))
            val frames = t.stackTrace
            frames.take(MAX_FRAMES).forEach { out.append("\n  at ").append(frame(it)) }
            if (frames.size > MAX_FRAMES) out.append("\n  ... ").append(frames.size - MAX_FRAMES).append(" more")
            seen += t
            next = t.cause
        }
        return out.toString().take(MAX_CHARS)
    }

    /**
     * A page's process crashed and the app went on. When, and which Mack and WebView, and nothing else: there is no parameter an
     * address, a title or a profile could come in by. [webView] is the version name of Android System WebView, "" when unknown.
     */
    fun pageCrash(at: Long, version: String, webView: String) =
        "${time(at)} | Mack ${word(version)} | WebView ${if (webView.isEmpty()) "unknown" else word(webView).take(MAX_VERSION)} | $PAGE_CRASH"

    /** Whether a lost page process goes into the log: a real crash only, and never one of a private tab, of which no trace is kept. */
    fun notesPageCrash(didCrash: Boolean, private: Boolean) = didCrash && !private

    /** [now] and [last] (0: none yet) are times on one running clock. */
    fun samePageCrash(last: Long, now: Long) = last != 0L && now - last in 0 until PAGE_CRASH_GAP_MS

    fun exit(kind: Exit, at: Long) = "${time(at)} | ${kind.text}"

    /** Whether an ending is worth noting. Android reclaiming an app that was only cached is ordinary housekeeping. */
    fun noted(kind: Exit, importance: Int) = kind != Exit.LOW_MEMORY || importance < IMPORTANCE_CACHED

    /** The line above the buttons of the card. A memory close is counted as an entry and never called a crash. */
    fun summary(entries: List<String>): String {
        val count = when (entries.size) { 0 -> return "No crashes recorded."; 1 -> "1 entry."; else -> "${entries.size} entries, newest first." }
        return if (entries.none { it.endsWith(Exit.LOW_MEMORY.text) }) count else "$count Memory closes are not crashes."
    }

    /** The entries of a stored log, newest first. */
    fun entries(log: String): List<String> = log.split(SEPARATOR).map { it.trim('\n') }.filter { it.isNotEmpty() }

    /** [log] with [entry] added, the oldest dropped to stay within [MAX_ENTRIES] and [MAX_CHARS]. */
    fun add(log: String, entry: String): String {
        val kept = ArrayList<String>()
        var size = 0
        for (e in (listOf(entry.take(MAX_CHARS)) + entries(log)).take(MAX_ENTRIES)) {
            val grown = size + e.length + if (kept.isEmpty()) 0 else SEPARATOR.length
            if (grown > MAX_CHARS) break
            kept += e; size = grown
        }
        return kept.joinToString(SEPARATOR)
    }

    /** Mack's own entries and Android's newest [MAX_EXITS] endings together, newest first (every entry starts with its time). */
    fun report(log: String, exits: List<Pair<Exit, Long>>): List<String> =
        (entries(log).take(MAX_ENTRIES) + exits.sortedByDescending { it.second }.take(MAX_EXITS).map { exit(it.first, it.second) })
            .sortedByDescending { it.substringBefore(' ') }

    /**
     * GitHub's new-issue page with [report] filled in. The address itself carries the text, so whole lines are dropped from the
     * end until GitHub accepts its length. Nothing is posted until the user presses Submit there.
     */
    fun issueUrl(report: String): String {
        var body = report
        while (true) {
            val url = ISSUE_PAGE + "?title=" + encoded("Crash report") + "&body=" +
                encoded("What were you doing when it happened?\n\n\n```\n$body\n```\n")
            if (url.length <= MAX_ISSUE_URL || body.isEmpty()) return url
            val shorter = body.take(body.length * 9 / 10)
            body = shorter.substringBeforeLast('\n', shorter)
        }
    }

    private fun encoded(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun time(at: Long) = Instant.ofEpochMilli(at).truncatedTo(ChronoUnit.SECONDS).toString()

    private fun frame(f: StackTraceElement): String {
        val where = f.fileName?.let { word(it) + if (f.lineNumber >= 0) ":${f.lineNumber}" else "" } ?: if (f.isNativeMethod) "native" else "unknown"
        return "${word(f.className)}.${word(f.methodName)}($where)"
    }

    private fun word(s: String) = s.take(MAX_WORD).map { c -> if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "_$.<>-") c else '?' }.joinToString("")
}
