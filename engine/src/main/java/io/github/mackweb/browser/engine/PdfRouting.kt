package io.github.mackweb.browser.engine

/** Which downloads open in Mack's PDF viewer instead, and the sizes the viewer draws at. */
object PdfRouting {
    /** A larger file goes to the download prompt: the viewer holds it in cache or in memory. */
    const val MAX_BYTES = 100L * 1024 * 1024
    const val MAX_PAGES = 5000
    /** Most pixels of one page picture (32 MB as ARGB). */
    const val MAX_PIXELS = 8_000_000
    private const val MAX_SIDE = 8192

    /**
     * True when this download is a PDF the server did not ask to be saved. `attachment` stays a download. Only http(s):
     * blob: and data: addresses live inside their page and cannot be fetched again.
     */
    fun opensInMack(enabled: Boolean, url: String, contentDisposition: String?, mimeType: String?, contentLength: Long): Boolean {
        if (!enabled || !(url.startsWith("https://", true) || url.startsWith("http://", true))) return false
        if (contentDisposition?.trimStart()?.startsWith("attachment", true) == true) return false
        if (contentLength > MAX_BYTES) return false
        return when (mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()) {
            "application/pdf", "application/x-pdf" -> true
            // Servers that do not name the type: the file name decides, and the bytes are checked after the fetch.
            "", "application/octet-stream", "binary/octet-stream" -> DownloadNames.resolve(url, contentDisposition, null).endsWith(".pdf", true)
            else -> false
        }
    }

    /** A PDF says so within its first 1024 bytes; a sign-in page or an error page does not. */
    fun isPdf(head: ByteArray, length: Int = head.size): Boolean {
        val mark = "%PDF-"
        return (0..minOf(length, head.size, 1024) - mark.length).any { at -> mark.indices.all { head[at + it] == mark[it].code.toByte() } }
    }

    /** The picture size for a page of [pageWidth] x [pageHeight] points shown [wanted] pixels wide, within the limits. */
    fun renderSize(pageWidth: Int, pageHeight: Int, wanted: Int): Pair<Int, Int> {
        val ratio = pageHeight.coerceAtLeast(1).toDouble() / pageWidth.coerceAtLeast(1)
        var w = wanted.coerceIn(1, MAX_SIDE).toDouble()
        if (w * w * ratio > MAX_PIXELS) w = kotlin.math.sqrt(MAX_PIXELS / ratio)
        if (w * ratio > MAX_SIDE) w = MAX_SIDE / ratio
        return w.toInt().coerceAtLeast(1) to (w * ratio).toInt().coerceAtLeast(1)
    }
}

/** Pages one under the other, all as wide as [width], with [gap] pixels between them. [sizes] are the pages in points. */
class PdfLayout(sizes: List<Pair<Int, Int>>, val width: Float, val gap: Float) {
    val tops = FloatArray(sizes.size)
    val heights = FloatArray(sizes.size) { width * sizes[it].second.coerceAtLeast(1) / sizes[it].first.coerceAtLeast(1) }
    val height: Float

    init {
        var y = 0f
        for (i in heights.indices) { tops[i] = y; y += heights[i] + gap }
        height = (y - gap).coerceAtLeast(0f)
    }

    /** The page at [y], or the one after the gap there. */
    fun pageAt(y: Float): Int {
        var low = 0
        var high = tops.lastIndex
        while (low < high) {
            val mid = (low + high) / 2
            if (tops[mid] + heights[mid] <= y) low = mid + 1 else high = mid
        }
        return low.coerceAtLeast(0)
    }

    /** The pages that show between [top] and [bottom]. */
    fun visible(top: Float, bottom: Float): IntRange {
        if (tops.isEmpty()) return IntRange.EMPTY
        val first = pageAt(top)
        var last = first
        while (last < tops.lastIndex && tops[last + 1] < bottom) last++
        return first..last
    }
}
