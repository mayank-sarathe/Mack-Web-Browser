package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.CrashLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CrashRecorderTest {
    private val dir = Files.createTempDirectory("crash").toFile()
    private val file = CrashFile(File(dir, "crash"))

    @After fun clean() { dir.deleteRecursively() }

    @Test fun theCrashIsWrittenAndStillReachesTheSystemsHandler() {
        var handed: Throwable? = null
        val error = IllegalStateException("x")
        CrashRecorder({ _, e -> handed = e }) { _, e -> file.add(CrashLog.entry(e, 0, "1", 30, true)) }.uncaughtException(Thread.currentThread(), error)
        assertSame(error, handed)
        assertTrue(file.read().contains("java.lang.IllegalStateException"))
    }

    @Test fun aLogThatCannotBeWrittenSwallowsNothing() {
        var handed = 0
        CrashRecorder({ _, _ -> handed++ }) { _, _ -> throw OutOfMemoryError() }.uncaughtException(Thread.currentThread(), RuntimeException())
        assertEquals(1, handed)
    }

    @Test fun deleteRemovesTheEntriesAndRemembersWhen() {
        file.add("2026-01-01T00:00:00Z | a")
        file.add("2026-01-02T00:00:00Z | b")
        assertEquals(listOf("2026-01-02T00:00:00Z | b", "2026-01-01T00:00:00Z | a"), CrashLog.entries(file.read()))
        file.clear(42)
        assertEquals("", file.read())
        assertEquals(42L, file.clearedAt())
    }
}
