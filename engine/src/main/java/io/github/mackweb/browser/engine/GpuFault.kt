package io.github.mackweb.browser.engine

/**
 * Notices that the WebView can no longer draw. Seen on a Redmi Pad Pro (Adreno, WebView 159): the graphics driver refused one command
 * (`IOCTL_KGSL_GPU_COMMAND failed: errno 35`), Chromium never reported a lost context, and from then on every page stayed frozen or blank
 * until the process was restarted. No WebView callback reports this, so the only sign is Chromium's own error line in this app's log.
 *
 * [onLine] returns true once, when [threshold] such lines arrived within [windowMs]. A single stray line is ignored.
 */
class GpuFaultDetector(private val threshold: Int = 3, private val windowMs: Long = 10_000) {
    private val hits = ArrayDeque<Long>()
    private var fired = false

    fun onLine(line: String, nowMs: Long): Boolean {
        if (fired || SIGNATURE !in line) return false
        hits.addLast(nowMs)
        while (nowMs - hits.first() > windowMs) hits.removeFirst()
        if (hits.size < threshold) return false
        fired = true
        return true
    }

    companion object { const val SIGNATURE = "Failed to create EGLImage" }
}
