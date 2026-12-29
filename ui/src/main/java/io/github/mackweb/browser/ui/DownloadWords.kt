package io.github.mackweb.browser.ui

import android.content.Context
import io.github.mackweb.browser.engine.AskWhere
import io.github.mackweb.browser.engine.ByteFormat
import io.github.mackweb.browser.engine.DownloadFlyoutText
import io.github.mackweb.browser.engine.DownloadNotifier
import io.github.mackweb.browser.engine.DownloadStage
import io.github.mackweb.browser.engine.DownloadStages

/** The Start Pages' download rows in the app's language. */
internal fun downloadWording(context: Context) = object : DownloadsPayload.Wording {
    override fun note(english: String) = if (english.isEmpty()) "" else context.downloadMessage(english)
    override fun left(seconds: Long) = context.timeLeft(seconds)
    override fun size(bytes: Long) = context.sizeLabel(bytes)
}

// The engine words downloads in English, and English is what gets stored with a download. Here it is put into the user's language.

/** What is stored in a download's error, or said by the engine, in the user's language. Anything else is shown as it came. */
internal fun Context.downloadMessage(english: String): String {
    DOWNLOAD_MESSAGES[english]?.let { return getString(it) }
    PAGE_TOO_LARGE.matchEntire(english)?.let { return getString(R.string.dl_error_page_too_large, it.groupValues[1]) }
    val code = Regex("HTTP (\\d{3})").find(english)?.groupValues?.get(1) ?: return english
    return getString(when {
        english.startsWith("The link expired") -> R.string.dl_error_link_expired_code
        english.startsWith("File not found") -> R.string.dl_error_not_found_code
        english.startsWith("The server changed") -> R.string.dl_error_changed_code
        english.startsWith("The server is busy") -> R.string.dl_error_busy_code
        english.startsWith("Server error") -> R.string.dl_error_server_code
        else -> return english
    }, code)
}

private val PAGE_TOO_LARGE = Regex("Files over (\\d+) MB cannot be saved from a page")

private val DOWNLOAD_MESSAGES = mapOf(
    "Waiting for Wi-Fi" to R.string.dl_waiting_wifi, "Waiting for network" to R.string.dl_waiting_network,
    "Connection lost" to R.string.dl_error_connection_lost, "No internet connection" to R.string.dl_error_no_internet,
    "Connection timed out" to R.string.dl_error_timed_out, "Could not connect to the server" to R.string.dl_error_no_server,
    "Secure connection failed" to R.string.dl_error_secure, "Not enough storage space" to R.string.dl_error_no_space,
    "Download failed" to R.string.dl_error_failed, "Link expired" to R.string.dl_error_link_expired_short, "Interrupted: download it again from the page" to R.string.dl_error_interrupted,
    "Android would not save the file" to R.string.dl_error_android_save, "Could not save the file" to R.string.dl_error_save,
    "Could not write the file" to R.string.dl_error_write, "The page took too long to hand over the file" to R.string.dl_error_page_slow,
    "The page closed the file before it was saved" to R.string.dl_error_page_closed, "The page returned no data" to R.string.dl_error_no_data,
    "The page returned an empty slice" to R.string.dl_error_empty_slice,
    "Network error" to R.string.dl_error_network, "Connection closed early" to R.string.dl_error_closed_early,
    "Connection stalled" to R.string.dl_error_stalled, "Download incomplete" to R.string.dl_error_incomplete,
    "File size mismatch" to R.string.dl_error_size_mismatch, "Could not replace the partial file" to R.string.dl_error_replace_partial,
    "Too many redirects" to R.string.dl_error_redirects, "Server keeps refusing parallel connections" to R.string.dl_error_no_parallel,
)

/** [DownloadFlyoutText.friendlyError] in the user's language. */
internal fun Context.downloadError(raw: String?): String? = DownloadFlyoutText.friendlyError(raw)?.let { downloadMessage(it) }

internal fun Context.sizeLabel(bytes: Long): String = if (bytes <= 0) getString(R.string.size_unknown) else AskWhere.sizeLabel(bytes)

internal fun Context.timeLeft(seconds: Long): String = when {
    seconds < 60 -> getString(R.string.time_left_seconds, seconds.coerceAtLeast(1).toInt())
    seconds < 3600 -> getString(R.string.time_left_minutes, (seconds / 60).toInt())
    else -> getString(R.string.time_left_hours, (seconds / 3600).toInt(), ((seconds % 3600) / 60).toInt())
}

/** The status line under a flyout row: the same parts as [DownloadFlyoutText.line], in the user's language. */
internal fun Context.downloadLine(stage: DownloadStage, done: Long, total: Long, bytesPerSecond: Double, threads: Int, error: String?): String {
    val left = DownloadStages.percentLeft(done, total)
    val dot = " \u00B7 "
    fun soFar() = getString(R.string.dl_so_far, ByteFormat.size(done))
    fun percentLeft(n: Int) = getString(R.string.dl_percent_left, n)
    return when (stage) {
        DownloadStage.QUEUED -> getString(R.string.dl_waiting_to_start)
        DownloadStage.PROBING -> getString(R.string.dl_checking_file)
        DownloadStage.DOWNLOADING -> buildList {
            val pct = DownloadStages.percentDone(done, total)
            if (pct != null && left != null) { add(getString(R.string.dl_percent_done, pct)); add(percentLeft(left)) } else add(soFar())
            DownloadFlyoutText.speed(bytesPerSecond).takeIf { it.isNotEmpty() }?.let { add(it) }
            if (total > done && bytesPerSecond >= 1.0) add(timeLeft(((total - done) / bytesPerSecond).toLong().coerceAtLeast(1)))
            if (threads > 1) add("$threads\u00D7")
        }.joinToString(dot)
        DownloadStage.SAVING -> getString(R.string.dl_saving_folder) + dot + "100%"
        // A row stopped for the network says what it waits for; one the user paused says "Paused".
        DownloadStage.PAUSED -> (error?.takeIf { it.startsWith("Waiting for") }?.let { downloadMessage(it) } ?: getString(R.string.dl_paused)) +
            dot + (if (left != null) percentLeft(left) else soFar())
        DownloadStage.FAILED -> getString(R.string.dl_failed) + (downloadError(error)?.let { dot + it } ?: "")
        DownloadStage.CANCELED -> getString(R.string.dl_canceled)
        DownloadStage.COMPLETED -> sizeLabel(maxOf(done, total))
    }
}

/** [DownloadNotifier.eta] in the user's language. */
internal fun Context.eta(remaining: Long, bytesPerSecond: Double): String {
    if (remaining <= 0 || bytesPerSecond < 1) return ""
    return timeLeft((remaining / bytesPerSecond).toLong())
}

internal fun Context.notificationTitle(s: DownloadNotifier.Summary): String =
    if (s.active > 1) resources.getQuantityString(R.plurals.downloading_files, s.active, s.active) else getString(R.string.downloading)

/** [DownloadNotifier.line] in the user's language. */
internal fun Context.notificationLine(s: DownloadNotifier.Summary): String = buildList {
    DownloadNotifier.threadChip(s.threads).takeIf { it.isNotEmpty() }?.let { add(it) }
    ByteFormat.rate(s.bytesPerSecond).takeIf { it.isNotEmpty() }?.let { add(it) }
    if (s.total > 0) add("${(s.done * 100 / s.total).coerceIn(0, 100)}%")
    eta(s.total - s.done, s.bytesPerSecond).takeIf { it.isNotEmpty() }?.let { add(it) }
    if (s.queued > 0) add(resources.getQuantityString(R.plurals.downloads_waiting, s.queued, s.queued))
}.joinToString(" \u00B7 ").ifEmpty { getString(R.string.dl_starting) }
