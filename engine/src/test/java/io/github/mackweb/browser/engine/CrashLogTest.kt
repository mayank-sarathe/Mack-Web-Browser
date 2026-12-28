package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashLogTest {
    private val at = 1_700_000_000_000L
    private fun entry(e: Throwable, time: Long = at) = CrashLog.entry(e, time, "2.0.11", 34, mainThread = true)

    @Test fun whereItFailedAndNothingElse() {
        val secret = "https://bank.example/account?token=abc123 for someone@example.com"
        val error = IllegalStateException(secret, java.io.IOException("page text: $secret"))
        error.addSuppressed(RuntimeException(secret))
        val text = entry(error)
        for (part in listOf("bank.example", "token", "abc123", "someone@", "page text", "https:")) assertFalse(part, text.contains(part))
        assertTrue(text.startsWith("2023-11-14T22:13:20Z | Mack 2.0.11 | Android API 34 | main thread\njava.lang.IllegalStateException\n  at "))
        assertTrue(text.contains("Caused by: java.io.IOException"))
        assertTrue(text.contains("CrashLogTest"))
    }

    @Test fun aMadeUpStackFrameCannotCarryAnAddress() {
        val error = RuntimeException()
        error.stackTrace = arrayOf(StackTraceElement("https://evil.example/a", "mail@x.example", "file:///sdcard/secret.txt", 3))
        val text = entry(error)
        for (part in listOf("://", "@", "/sdcard", "file:")) assertFalse(part, text.contains(part))
    }

    @Test fun errorsThatCauseEachOtherEnd() {
        val a = RuntimeException()
        val b = IllegalArgumentException(a)
        a.initCause(b)
        assertEquals(1, Regex("Caused by").findAll(entry(a)).count())
    }

    @Test fun newestFirstAndCappedByCountAndSize() {
        var log = ""
        for (i in 1..15) log = CrashLog.add(log, entry(RuntimeException(), at + i * 1000L))
        val kept = CrashLog.entries(log)
        assertEquals(CrashLog.MAX_ENTRIES, kept.size)
        assertTrue(kept.first().startsWith("2023-11-14T22:13:35Z"))
        assertTrue(kept.last().startsWith("2023-11-14T22:13:26Z"))

        val deep = RuntimeException()
        deep.stackTrace = Array(500) { StackTraceElement("a.".repeat(200) + "B", "m".repeat(200), "F".repeat(200), it) }
        var big = ""
        repeat(20) { big = CrashLog.add(big, entry(deep)) }
        assertTrue(big.length <= CrashLog.MAX_CHARS)
        assertTrue(CrashLog.entries(big).isNotEmpty())
    }

    @Test fun androidsEndingsAreMergedByTime() {
        val log = CrashLog.add("", entry(RuntimeException(), at))
        val all = CrashLog.report(log, listOf(CrashLog.Exit.LOW_MEMORY to at - 1000, CrashLog.Exit.NOT_RESPONDING to at + 1000))
        assertTrue(all[0].contains("stopped responding"))
        assertTrue(all[1].contains("java.lang.RuntimeException"))
        assertTrue(all[2].contains("memory"))
    }
}
