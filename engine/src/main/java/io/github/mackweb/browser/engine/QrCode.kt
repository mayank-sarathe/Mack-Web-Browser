package io.github.mackweb.browser.engine

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.WriterException
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** A text as a QR code, one cell per module with the quiet zone around it. Built on the device (ZXing core); nothing is sent anywhere. */
object QrCode {
    class Modules(val size: Int, private val dark: BooleanArray) { fun isDark(x: Int, y: Int) = dark[y * size + x] }

    private const val QUIET = 4

    /** Null when [text] is empty or too long for a QR code. */
    fun encode(text: String): Modules? {
        if (text.isEmpty()) return null
        val hints = HashMap<EncodeHintType, Any>()
        hints[EncodeHintType.MARGIN] = QUIET
        hints[EncodeHintType.ERROR_CORRECTION] = ErrorCorrectionLevel.M
        // Only when needed: naming the charset adds a header that some scanners do not expect.
        if (text.any { it.code > 127 }) hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
        val m = try { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints) } catch (_: WriterException) { return null } catch (_: IllegalArgumentException) { return null }
        return Modules(m.width, BooleanArray(m.width * m.width) { m.get(it % m.width, it / m.width) })
    }
}
