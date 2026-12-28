package io.github.mackweb.browser.engine

/** Where one download is in its life, as the flyout and the toolbar icon show it. */
enum class DownloadStage { QUEUED, PROBING, DOWNLOADING, SAVING, PAUSED, COMPLETED, FAILED, CANCELED }

/** What the toolbar Download button draws. */
enum class DownloadIconState { IDLE, PROBING, DOWNLOADING, SAVING, PAUSED, COMPLETED, FAILED }

object DownloadStages {
    /**
     * [saving] is true while the finished part file is being copied into Downloads or the chosen folder. A running download that has not
     * moved a byte yet is still connecting ("probing"): no bytes done and no speed.
     */
    fun of(state: DownloadState, done: Long, total: Long, bytesPerSecond: Double, saving: Boolean): DownloadStage = when (state) {
        DownloadState.QUEUED -> if (saving) DownloadStage.SAVING else DownloadStage.QUEUED
        DownloadState.RUNNING -> when {
            saving -> DownloadStage.SAVING
            done <= 0L && bytesPerSecond <= 0.0 -> DownloadStage.PROBING
            else -> DownloadStage.DOWNLOADING
        }
        DownloadState.PAUSED -> DownloadStage.PAUSED
        DownloadState.COMPLETED -> DownloadStage.COMPLETED
        DownloadState.FAILED -> DownloadStage.FAILED
        DownloadState.CANCELED -> DownloadStage.CANCELED
    }

    /** 0..100, or null when the size is unknown (no Content-Length). */
    fun percentDone(done: Long, total: Long): Int? = if (total <= 0L) null else (done.coerceAtLeast(0L) * 100 / total).toInt().coerceIn(0, 100)

    fun percentLeft(done: Long, total: Long): Int? = percentDone(done, total)?.let { 100 - it }

    /** Stages that count as "something is moving". */
    fun isMoving(s: DownloadStage) = s == DownloadStage.QUEUED || s == DownloadStage.PROBING || s == DownloadStage.DOWNLOADING || s == DownloadStage.SAVING

    /**
     * One number for the ring: the bytes done over the bytes expected across every download that is downloading, 0..1.
     * Negative when something is downloading but a size is unknown (the ring spins), null when nothing is downloading.
     */
    fun aggregateFraction(items: List<Triple<DownloadStage, Long, Long>>): Float? {
        val active = items.filter { it.first == DownloadStage.DOWNLOADING }
        if (active.isEmpty()) return null
        if (active.any { it.third <= 0L }) return -1f
        val total = active.sumOf { it.third }.coerceAtLeast(1L)
        return (active.sumOf { it.second.coerceIn(0L, it.third) }.toDouble() / total).toFloat().coerceIn(0f, 1f)
    }

    /**
     * What the toolbar icon shows. Live work wins (downloading, then saving, then connecting), then paused; a completed or failed
     * download is remembered until the user has seen the flyout ([unseenCompleted], [unseenFailed]).
     */
    fun iconState(stages: List<DownloadStage>, unseenCompleted: Boolean, unseenFailed: Boolean): DownloadIconState = when {
        DownloadStage.DOWNLOADING in stages -> DownloadIconState.DOWNLOADING
        DownloadStage.SAVING in stages -> DownloadIconState.SAVING
        DownloadStage.PROBING in stages || DownloadStage.QUEUED in stages -> DownloadIconState.PROBING
        DownloadStage.PAUSED in stages -> DownloadIconState.PAUSED
        unseenFailed -> DownloadIconState.FAILED
        unseenCompleted -> DownloadIconState.COMPLETED
        else -> DownloadIconState.IDLE
    }

    /** How many downloads are running at once, for the little count badge (shown from two). */
    fun concurrent(stages: List<DownloadStage>) = stages.count { it == DownloadStage.DOWNLOADING || it == DownloadStage.PROBING || it == DownloadStage.SAVING }
}

/** The one status line under a flyout row. */
object DownloadFlyoutText {
    /** Decimal MB/s with one decimal under 100 ("3.8 MB/s"). */
    fun speed(bytesPerSecond: Double): String {
        if (bytesPerSecond < 1.0) return ""
        val s = ByteFormat.size(bytesPerSecond.toLong())
        val n = s.substringBefore(' ').toDoubleOrNull() ?: return "$s/s"
        val unit = s.substringAfter(' ')
        return (if (n >= 100) "%.0f" else "%.1f").format(java.util.Locale.US, n) + " $unit/s"
    }

    fun timeLeft(seconds: Long): String = when {
        seconds < 1 -> "1 s left"
        seconds < 60 -> "$seconds s left"
        seconds < 3600 -> "${seconds / 60} min left"
        else -> "${seconds / 3600} h ${(seconds % 3600) / 60} min left"
    }

    fun line(stage: DownloadStage, done: Long, total: Long, bytesPerSecond: Double, threads: Int, error: String?): String {
        val pct = DownloadStages.percentDone(done, total); val left = DownloadStages.percentLeft(done, total)
        val dot = " \u00B7 "
        return when (stage) {
            DownloadStage.QUEUED -> "Waiting to start\u2026"
            DownloadStage.PROBING -> "Checking file info\u2026"
            DownloadStage.DOWNLOADING -> {
                val parts = ArrayList<String>()
                if (pct != null) { parts += "$pct% done"; parts += "$left% left" } else parts += ByteFormat.size(done) + " so far"
                speed(bytesPerSecond).takeIf { it.isNotEmpty() }?.let { parts += it }
                if (total > done && bytesPerSecond >= 1.0) parts += timeLeft(((total - done) / bytesPerSecond).toLong().coerceAtLeast(1))
                if (threads > 1) parts += "$threads\u00D7"
                parts.joinToString(dot)
            }
            DownloadStage.SAVING -> "Saving to folder\u2026" + dot + "100%"
            // A row stopped for the network says what it waits for; one the user paused says "Paused".
            DownloadStage.PAUSED -> (error?.takeIf { it.startsWith("Waiting for") } ?: "Paused") + dot + if (left != null) "$left% left" else "${ByteFormat.size(done)} so far"
            DownloadStage.FAILED -> "Failed" + (friendlyError(error)?.let { dot + it } ?: "")
            DownloadStage.CANCELED -> "Canceled"
            DownloadStage.COMPLETED -> AskWhere.sizeLabel(maxOf(done, total))
        }
    }

    /** A raw network or storage exception turned into a short reason a person can act on; null when there is nothing to say. */
    fun friendlyError(raw: String?): String? {
        val e = raw?.lineSequence()?.firstOrNull()?.trim().orEmpty()
        if (e.isEmpty()) return null
        val l = e.lowercase()
        Regex("http (\\d{3})").find(l)?.let { m ->
            val code = m.groupValues[1]
            return when (code) { "401", "403", "410" -> "The link expired or is not allowed (HTTP $code)"; "404" -> "File not found (HTTP 404)"; "416" -> "The server changed the file (HTTP 416)"; "429", "503" -> "The server is busy (HTTP $code)"; else -> "Server error (HTTP $code)" }
        }
        return when {
            "unexpected end of stream" in l || "connection reset" in l || "broken pipe" in l || "software caused connection abort" in l -> "Connection lost"
            "unable to resolve host" in l || "no address associated" in l || "network is unreachable" in l -> "No internet connection"
            "timed out" in l || "timeout" in l -> "Connection timed out"
            "refused" in l || "failed to connect" in l -> "Could not connect to the server"
            "ssl" in l || "certificate" in l || "handshake" in l -> "Secure connection failed"
            "enospc" in l || "no space" in l || "not enough space" in l -> "Not enough storage space"
            "waiting for wi-fi" in l -> "Waiting for Wi-Fi"
            else -> e.replace(Regex("@[0-9a-f]{5,}"), "").replace(Regex("\\b[a-z]+(\\.[a-z0-9_]+){2,}\\.?"), "").replace(Regex("\\s+"), " ").trim().trimEnd(':', ' ').take(60).ifEmpty { null }
        }
    }

    /** Short name for the file kind, drives the row icon. */
    fun kindOf(name: String, mime: String?): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        val m = mime.orEmpty().lowercase()
        return when {
            ext in setOf("zip", "rar", "7z", "tar", "gz", "xz", "bz2", "iso") -> "archive"
            ext == "apk" || ext == "apks" || ext == "xapk" -> "apk"
            m.startsWith("video/") || ext in setOf("mp4", "mkv", "webm", "mov", "avi", "m4v") -> "video"
            m.startsWith("audio/") || ext in setOf("mp3", "m4a", "flac", "wav", "ogg", "opus") -> "audio"
            m.startsWith("image/") || ext in setOf("png", "jpg", "jpeg", "gif", "webp", "svg", "bmp") -> "image"
            ext in setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv", "epub") -> "doc"
            else -> "file"
        }
    }
}

/**
 * When the flyout that opens by itself closes by itself: a few seconds after a download starts, unless the user touched, scrolled or
 * used it (pinned). A flyout the user opened with the Download button never closes on its own.
 */
class FlyoutDismissPolicy(val autoMillis: Long = 4500L) {
    var pinned = false; private set
    var userOpened = false; private set

    fun opened(byUser: Boolean) { userOpened = byUser; pinned = byUser }
    fun interacted() { pinned = true }
    fun shouldAutoClose(openedForMillis: Long) = !pinned && !userOpened && openedForMillis >= autoMillis
}
