package io.github.mackweb.browser.ui

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import io.github.mackweb.browser.engine.GpuFaultDetector

/**
 * Follows this process's own Chromium error log (an app may always read its own lines; no permission) and reports a broken graphics
 * state once. One watcher per process: the damage belongs to the process, so it outlives any one activity.
 */
object GpuWatch {
    private val main = Handler(Looper.getMainLooper())
    private var started = false
    private var broken = false
    private var listener: (() -> Unit)? = null

    /** [onBroken] runs on the main thread, also when the fault happened before this listener arrived. */
    fun listen(onBroken: (() -> Unit)?) {
        listener = onBroken
        if (onBroken == null) return
        if (broken) main.post { listener?.invoke() }
        if (started) return
        started = true
        Thread({
            try {
                val log = ProcessBuilder("logcat", "-v", "brief", "-T", "1", "--pid=${android.os.Process.myPid()}", "chromium:E", "*:S").start()
                val detector = GpuFaultDetector()
                log.inputStream.bufferedReader().forEachLine { line ->
                    if (detector.onLine(line, SystemClock.uptimeMillis())) main.post {
                        Log.w("MdxGpu", "the WebView can no longer draw; offering a restart")
                        broken = true
                        listener?.invoke()
                    }
                }
            } catch (e: Exception) { Log.w("MdxGpu", "cannot watch the log: $e") }
        }, "gpu-watch").apply { isDaemon = true }.start()
    }
}
