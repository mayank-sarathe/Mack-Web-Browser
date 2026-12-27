package io.github.mackweb.browser.engine

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrCodeTest {
    private fun decode(m: QrCode.Modules): String {
        val scale = 6; val side = m.size * scale
        val pixels = IntArray(side * side) { if (m.isDark(it % side / scale, it / side / scale)) 0xFF000000.toInt() else -1 }
        val hints = mapOf(DecodeHintType.PURE_BARCODE to true, DecodeHintType.CHARACTER_SET to "UTF-8")
        return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(side, side, pixels))), hints).text
    }

    @Test fun anAddressReadsBackAsItWas() {
        for (url in listOf("https://example.com/path?q=a%20b#frag", "https://example.com/caf\u00e9", "https://example.com/" + "a".repeat(600))) {
            assertEquals(url, decode(QrCode.encode(url)!!))
        }
    }

    @Test fun tooLongOrEmptyGivesNothing() {
        assertNull(QrCode.encode(""))
        assertNull(QrCode.encode("https://example.com/" + "a".repeat(5000)))
    }
}
