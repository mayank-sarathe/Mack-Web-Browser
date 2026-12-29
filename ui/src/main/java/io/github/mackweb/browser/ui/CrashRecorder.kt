package io.github.mackweb.browser.ui

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import io.github.mackweb.browser.engine.CrashLog
import java.io.File

/** The crash log's files, in the app's private storage (never backed up: the app allows no backup). */
internal class CrashFile(private val dir: File) {
    private val log = File(dir, "log.txt")
    private val cleared = File(dir, "cleared")

    fun read(): String = try { if (log.isFile) log.readText() else "" } catch (_: Exception) { "" }
    /** When the log was last deleted: Android's own record of older endings is not shown again. */
    fun clearedAt(): Long = try { if (cleared.isFile) cleared.readText().toLong() else 0L } catch (_: Exception) { 0L }

    @Synchronized fun add(entry: String) {
        dir.mkdirs()
        val next = File(dir, "log.tmp")
        next.writeText(CrashLog.add(read(), entry))
        if (!next.renameTo(log)) { log.delete(); next.renameTo(log) }
    }

    @Synchronized fun clear(now: Long) {
        dir.mkdirs()
        log.delete()
        cleared.writeText(now.toString())
    }

    companion object { fun of(context: Context) = CrashFile(File(context.filesDir, "crash")) }
}

/**
 * Notes an uncaught error and then hands it to the handler that was there before, which ends the process as Android always does:
 * the crash is recorded, never swallowed. Failing to write it changes nothing about that.
 */
internal class CrashRecorder(private val previous: Thread.UncaughtExceptionHandler?, private val note: (Thread, Throwable) -> Unit) : Thread.UncaughtExceptionHandler {
    override fun uncaughtException(thread: Thread, error: Throwable) {
        try { note(thread, error) } catch (_: Throwable) {} finally { previous?.uncaughtException(thread, error) }
    }
}

/** The crash log as the app sees it. Nothing here sends anything: sharing is the user's own tap (see [CrashLogSection]). */
object CrashReports {
    @Volatile private var appVersion = ""
    /** Main thread only. */
    private var lastPageCrash = 0L

    /** Once per process, from the Application. */
    fun install(context: Context, version: String) {
        appVersion = version
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is CrashRecorder) return
        val file = CrashFile.of(context.applicationContext)
        Thread.setDefaultUncaughtExceptionHandler(CrashRecorder(previous) { thread, error ->
            file.add(CrashLog.entry(error, System.currentTimeMillis(), version, Build.VERSION.SDK_INT, thread === Looper.getMainLooper().thread))
        })
    }

    /**
     * A page's process crashed while Mack kept running. Written off the main thread; told by several tabs at once it is one entry.
     * Nothing of the tab or its page comes this far ([io.github.mackweb.browser.engine.TabListener.onPageCrashed]).
     */
    fun pageCrash(context: Context, webViewVersion: String) {
        val now = SystemClock.elapsedRealtime()
        if (CrashLog.samePageCrash(lastPageCrash, now)) return
        lastPageCrash = now
        val file = CrashFile.of(context.applicationContext)
        val entry = CrashLog.pageCrash(System.currentTimeMillis(), appVersion, webViewVersion)
        Thread({ try { file.add(entry) } catch (_: Exception) {} }, "mdx-crash-log").start()
    }

    /** Newest first: Mack's own entries, and the endings Android noted that no handler could see (hang, native crash, low memory). */
    fun entries(context: Context): List<String> {
        val file = CrashFile.of(context)
        return CrashLog.report(file.read(), exits(context, file.clearedAt()))
    }

    fun delete(context: Context) = CrashFile.of(context).clear(System.currentTimeMillis())

    /** Only the reason and the time: Android's description and trace can name files and addresses. */
    private fun exits(context: Context, after: Long): List<Pair<CrashLog.Exit, Long>> = try {
        context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 32).mapNotNull { info ->
            val kind = when (info.reason) {
                ApplicationExitInfo.REASON_ANR -> CrashLog.Exit.NOT_RESPONDING
                ApplicationExitInfo.REASON_CRASH_NATIVE -> CrashLog.Exit.NATIVE_CRASH
                ApplicationExitInfo.REASON_LOW_MEMORY -> CrashLog.Exit.LOW_MEMORY
                else -> null
            }
            kind?.takeIf { info.timestamp > after && CrashLog.noted(it, info.importance) }?.let { it to info.timestamp }
        }
    } catch (_: Exception) { emptyList() }
}
