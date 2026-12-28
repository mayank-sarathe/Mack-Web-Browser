package io.github.mackweb.browser.engine

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/**
 * The QR scanner's rules: reading a camera frame (ZXing core, on the device), and what a scanned text may do. A code is made by
 * a stranger, so it is only ever shown; a web address can be opened from there, anything else only copied.
 */
object QrScan {
    private const val MAX_LINK = 8000
    private const val MAX_SHOWN = 600

    /** The text of the QR code in this greyscale frame ([luma] holds [rowStride] bytes per row), or null when there is none. */
    fun decode(luma: ByteArray, rowStride: Int, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || rowStride < width || luma.size < rowStride * height) return null
        val source = PlanarYUVLuminanceSource(luma, rowStride, height, 0, 0, width, height, false)
        return try {
            QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.TRY_HARDER to true)).text.takeIf { it.isNotEmpty() }
        } catch (_: ReaderException) { null } catch (_: IllegalArgumentException) { null } catch (_: IndexOutOfBoundsException) { null } // ZXing on a half-seen code
    }

    /**
     * [shown] is the scanned text made safe to display. [url] and [host] are set only for a web address: [host] is where [url]
     * goes, in its ASCII form, so a look-alike name in another alphabet shows as `xn--`.
     */
    class Result(val text: String, val shown: String, val url: String? = null, val host: String? = null)

    fun read(text: String): Result {
        val cleaned = text.map { if (hidden(it)) '\uFFFD' else it }.joinToString("")
        val shown = if (cleaned.length > MAX_SHOWN) cleaned.take(MAX_SHOWN) + "\u2026" else cleaned
        val link = link(text.trim()) ?: return Result(text, shown)
        return Result(text, shown, link.first, link.second)
    }

    /** Characters that are invisible or reorder the text around them. */
    private fun hidden(c: Char) = (c.isISOControl() && c != '\n') || Character.getType(c) == Character.FORMAT.toInt()

    /**
     * The address and host for [raw], or null when it is not a plain http(s) address. The host is read the way the page engine
     * reads it (a `\` ends it, a name before `@` is not it) and the address is rebuilt around it; a name before `@` is dropped.
     */
    private fun link(raw: String): Pair<String, String>? {
        val t = if (raw.startsWith("www.", true)) "https://$raw" else raw
        if (t.length > MAX_LINK || t.any { it.isWhitespace() || hidden(it) }) return null
        val scheme = when { t.startsWith("https://", true) -> "https"; t.startsWith("http://", true) -> "http"; else -> return null }
        val rest = t.substring(scheme.length + 3)
        val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' || it == '\\' }.let { if (it < 0) rest.length else it }
        val hostPort = rest.substring(0, end).substringAfterLast('@')
        val name = if (hostPort.startsWith("[")) hostPort.substring(0, hostPort.indexOf(']') + 1) else hostPort.substringBefore(':')
        val port = hostPort.substring(name.length)
        if (name.isEmpty() || !Regex("(:\\d{1,5})?").matches(port)) return null
        val host = if (name.startsWith("[")) name.lowercase().takeIf { Regex("\\[[0-9a-f:.]+]").matches(it) }
            else runCatching { java.net.IDN.toASCII(name).lowercase() }.getOrNull()?.takeIf { Regex("[a-z0-9._-]+").matches(it) }
        if (host == null) return null
        val url = "$scheme://$host$port${rest.substring(end)}"
        return if (UrlPolicy.isNavigable(url)) url to host else null
    }

    /** How to draw the camera preview: scale by [scaleX], [scaleY], turn by [degrees], then scale by [cover], all about the centre. */
    class Fit(val scaleX: Float, val scaleY: Float, val degrees: Int, val cover: Float)

    /**
     * A view stretches the camera picture to its own shape. This undoes that, turns it for the way the screen is held
     * ([displayDegrees], 0 to 270) and fills the view without distortion. [sensorDegrees] is the camera's mounting angle.
     */
    fun previewFit(viewW: Int, viewH: Int, bufferW: Int, bufferH: Int, sensorDegrees: Int, displayDegrees: Int): Fit {
        val turned = sensorDegrees % 180 != 0
        val w = (if (turned) bufferH else bufferW).toFloat()
        val h = (if (turned) bufferW else bufferH).toFloat()
        val sideways = displayDegrees % 180 != 0
        val cover = maxOf(viewW / (if (sideways) h else w), viewH / (if (sideways) w else h))
        return Fit(w / viewW, h / viewH, -displayDegrees, cover)
    }
}
