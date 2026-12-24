package io.github.mackweb.browser.engine

/** The words of the download notification and the Downloads page chips, kept pure so they are unit-tested. */
object DownloadNotifier {
    /** [files] is how many transfers are running; [threads] the connections in use across them. */
    class Summary(val active: Int, val queued: Int, val done: Long, val total: Long, val bytesPerSecond: Double, val threads: Int, val files: Int)

    fun eta(remaining: Long, bytesPerSecond: Double): String {
        if (remaining <= 0 || bytesPerSecond < 1) return ""
        val s = (remaining / bytesPerSecond).toLong()
        return when { s < 60 -> "${s.coerceAtLeast(1)}s left"; s < 3600 -> "${s / 60}m ${s % 60}s left"; else -> "${s / 3600}h ${(s % 3600) / 60}m left" }
    }

    fun threadChip(threads: Int) = if (threads > 0) "$threads\u00D7" else ""

    fun title(s: Summary) = if (s.active > 1) "Downloading ${s.active} files" else "Downloading"

    fun line(s: Summary): String {
        val parts = ArrayList<String>()
        threadChip(s.threads).takeIf { it.isNotEmpty() }?.let { parts += it }
        ByteFormat.rate(s.bytesPerSecond).takeIf { it.isNotEmpty() }?.let { parts += it }
        if (s.total > 0) parts += "${(s.done * 100 / s.total).coerceIn(0, 100)}%"
        eta(s.total - s.done, s.bytesPerSecond).takeIf { it.isNotEmpty() }?.let { parts += it }
        if (s.queued > 0) parts += "${s.queued} waiting"
        return parts.joinToString(" \u00B7 ").ifEmpty { "Starting\u2026" }
    }
}
