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

    @Test fun androidsRecordsNeverPushOutMacksOwn() {
        var log = ""
        for (i in 1..CrashLog.MAX_ENTRIES) log = CrashLog.add(log, entry(RuntimeException(), at + i * 1000L))
        val exits = (1..20).map { CrashLog.Exit.LOW_MEMORY to at + 1_000_000 + it * 1000L }
        val all = CrashLog.report(log, exits)
        assertEquals(CrashLog.MAX_ENTRIES, all.count { it.contains("java.lang.RuntimeException") })
        assertEquals(CrashLog.MAX_EXITS, all.count { it.contains("memory") })
        assertEquals("the newest of them", CrashLog.exit(CrashLog.Exit.LOW_MEMORY, at + 1_020_000), all.first())
    }

    @Test fun aCachedAppTakenForMemoryIsNotNoted() {
        assertFalse(CrashLog.noted(CrashLog.Exit.LOW_MEMORY, 400))
        assertFalse(CrashLog.noted(CrashLog.Exit.LOW_MEMORY, 1000))
        assertTrue(CrashLog.noted(CrashLog.Exit.LOW_MEMORY, 100))
        assertTrue(CrashLog.noted(CrashLog.Exit.LOW_MEMORY, 300))
        assertTrue(CrashLog.noted(CrashLog.Exit.NATIVE_CRASH, 400))
    }

    @Test fun aMemoryCloseIsNeverCalledACrash() {
        val memory = CrashLog.exit(CrashLog.Exit.LOW_MEMORY, at)
        assertEquals("1 entry. Memory closes are not crashes.", CrashLog.summary(listOf(memory)))
        assertEquals("2 entries, newest first.", CrashLog.summary(listOf("a", "b")))
        assertEquals("No crashes recorded.", CrashLog.summary(emptyList()))
        assertTrue(memory.contains("(not a crash)"))
    }

    @Test fun theIssuePageCarriesTheReportAndStaysShortEnoughForGitHub() {
        val short = CrashLog.issueUrl("java.lang.IllegalStateException\n  at a.B.c(B.kt:1)")
        assertTrue(short.startsWith("https://github.com/mayank-sarathe/Mack-Web-Browser/issues/new?title=Crash+report&body="))
        assertTrue(short.contains("java.lang.IllegalStateException"))
        assertTrue("no raw line break or space in the address", short.none { it == '\n' || it == ' ' })

        val long = CrashLog.issueUrl((1..2000).joinToString("\n") { "  at io.github.mackweb.browser.Frame$it.run(Frame.kt:$it)" })
        assertTrue(long.length <= CrashLog.MAX_ISSUE_URL)
        assertTrue("the newest, first lines are the ones kept", long.contains("Frame1.run"))
    }

    @Test fun aPageCrashSaysWhenAndWhichVersionsAndNothingElse() {
        assertEquals("2023-11-14T22:13:20Z | Mack 2.0.22 | WebView 131.0.6778.135 | a page's process crashed (Mack kept running)", CrashLog.pageCrash(at, "2.0.22", "131.0.6778.135"))
        assertTrue(CrashLog.pageCrash(at, "2.0.22", "").contains("| WebView unknown |"))
        // Even a version name that is not one cannot carry an address.
        val odd = CrashLog.pageCrash(at, "2.0.22", "https://bank.example/a?b=c someone@example.com " + "9".repeat(500))
        for (part in listOf("://", "/a", "@", " someone")) assertFalse(part, odd.contains(part))
        assertTrue(odd.length < 200)
        assertEquals(1, CrashLog.entries(CrashLog.add("", odd)).size)
    }

    @Test fun onlyARealCrashOfANormalTabIsNoted() {
        assertTrue(CrashLog.notesPageCrash(didCrash = true, private = false))
        assertFalse("memory taken back is not a crash", CrashLog.notesPageCrash(didCrash = false, private = false))
        assertFalse("no trace of a private tab", CrashLog.notesPageCrash(didCrash = true, private = true))
        assertFalse(CrashLog.notesPageCrash(didCrash = false, private = true))
    }

    @Test fun tabsThatSharedTheProcessMakeOneEntry() {
        assertFalse("the first", CrashLog.samePageCrash(0, 50_000))
        assertTrue(CrashLog.samePageCrash(50_000, 50_000))
        assertTrue(CrashLog.samePageCrash(50_000, 50_000 + CrashLog.PAGE_CRASH_GAP_MS - 1))
        assertFalse(CrashLog.samePageCrash(50_000, 50_000 + CrashLog.PAGE_CRASH_GAP_MS))
        assertFalse("a clock that went back hides nothing", CrashLog.samePageCrash(50_000, 10))
    }

    @Test fun aPageCrashSortsAndCountsWithTheOtherEntries() {
        val log = CrashLog.add(CrashLog.add("", entry(RuntimeException(), at)), CrashLog.pageCrash(at + 60_000, "2.0.22", "131.0"))
        val shown = CrashLog.report(log, listOf(CrashLog.Exit.NATIVE_CRASH to at + 120_000))
        assertEquals(3, shown.size)
        assertTrue(shown[1].endsWith(CrashLog.PAGE_CRASH))
        assertEquals("3 entries, newest first.", CrashLog.summary(shown))
    }
}
