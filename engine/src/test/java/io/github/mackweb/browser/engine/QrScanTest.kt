package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrScanTest {
    /** A camera frame holding [text] as a QR code, with [pad] unused bytes at the end of each row. */
    private fun frame(text: String, scale: Int, pad: Int, turned: Boolean = false): Triple<ByteArray, Int, Int> {
        val m = QrCode.encode(text)!!
        val side = m.size * scale
        val stride = side + pad
        val bytes = ByteArray(stride * side) { i ->
            val x = i % stride / scale; val y = i / stride / scale
            val dark = x < m.size && (if (turned) m.isDark(y, m.size - 1 - x) else m.isDark(x, y))
            if (dark) 0 else -1
        }
        return Triple(bytes, stride, side)
    }

    @Test fun aCodeIsReadFromAFrameHoweverItIsHeld() {
        for (turned in listOf(false, true)) {
            val (bytes, stride, side) = frame("https://example.com/a?b=1", 6, 32, turned)
            assertEquals("https://example.com/a?b=1", QrScan.decode(bytes, stride, side, side))
        }
    }

    @Test fun aLightCodeOnADarkBackgroundIsReadToo() {
        val (bytes, stride, side) = frame("upi://pay?pa=shop@bank", 6, 32)
        val inverted = ByteArray(bytes.size) { (255 - (bytes[it].toInt() and 255)).toByte() }
        assertEquals("upi://pay?pa=shop@bank", QrScan.decode(inverted, stride, side, side))
    }

    @Test fun onlyAUpiCodeWithOnePlainPayeeGoesToAPaymentApp() {
        val code = QrScan.read("upi://pay?pa=shop.1%40bank&pn=Shop&cu=INR")
        assertEquals("shop.1@bank", code.payee)
        assertEquals("upi://pay?pa=shop.1%40bank&pn=Shop&cu=INR", code.upi)
        assertNull(code.url)
        for (t in listOf("upi://mandate?pa=a@b", "upi://pay?pn=Shop", "upi://pay?pa=a@b&PA=evil@b", "upi://pay?pa=a b@c", "https://example.com/?pa=a@b", "intent://pay?pa=a@b"))
            assertNull(t, QrScan.read(t).upi)
    }

    @Test fun aFrameWithNoCodeOrTheWrongSizeGivesNothing() {
        assertNull(QrScan.decode(ByteArray(640 * 480) { -1 }, 640, 640, 480))
        assertNull(QrScan.decode(ByteArray(10), 640, 640, 480))
        assertNull(QrScan.decode(ByteArray(0), 0, 0, 0))
    }

    private fun host(text: String) = QrScan.read(text).host

    @Test fun onlyAWebAddressCanBeOpened() {
        assertEquals("https://example.com/p?q=1#f", QrScan.read("  HTTPS://Example.com/p?q=1#f  ").url)
        assertEquals("http://192.168.1.1:8080/", QrScan.read("http://192.168.1.1:8080/").url)
        assertEquals("https://[2001:db8::1]/x", QrScan.read("https://[2001:db8::1]/x").url)
        assertEquals("https://www.example.com", QrScan.read("www.example.com").url)
        for (t in listOf("mack://settings", "javascript:alert(1)", "file:///sdcard/a", "intent://x#Intent;end", "upi://pay?pa=a@b", "tel:123",
            "WIFI:S:home;T:WPA;P:secret;;", "just some words", "https://", "https:////evil.com", "https://a b.com", "https://%65vil.com", "https://example.com:x/")) {
            assertNull(t, QrScan.read(t).url)
            assertEquals(t, QrScan.read(t).text)
        }
    }

    @Test fun theHostShownIsTheOneThatIsOpened() {
        assertEquals("evil.test", host("https://google.com@evil.test/login"))
        assertEquals("https://evil.test/login", QrScan.read("https://google.com@evil.test/login").url)
        assertEquals("evil.test", host("https://evil.test\\@google.com/"))
        assertEquals("evil.test", host("https://evil.test?u=@google.com"))
        // A Cyrillic letter that looks like a Latin one is shown as punycode.
        val lookAlike = QrScan.read("https://ex\u0430mple.com/")
        assertTrue(lookAlike.host!!.startsWith("xn--"))
        assertEquals("https://${lookAlike.host}/", lookAlike.url)
    }

    @Test fun invisibleAndReorderingCharactersAreNotShownOrOpened() {
        val r = QrScan.read("https://example.com/\u202Egpj.exe")
        assertNull(r.url)
        assertEquals("https://example.com/\uFFFDgpj.exe", r.shown)
        assertEquals(601, QrScan.read("a".repeat(2000)).shown.length)
    }

    @Test fun thePreviewKeepsItsShapeAndFillsTheScreen() {
        // A phone upright: a 1280x720 sensor mounted at 90 degrees is a 720x1280 picture.
        val upright = QrScan.previewFit(1080, 2400, 1280, 720, 90, 0)
        assertEquals(720f / 1080, upright.scaleX, 1e-4f); assertEquals(1280f / 2400, upright.scaleY, 1e-4f)
        assertEquals(0, upright.degrees); assertEquals(2400f / 1280, upright.cover, 1e-4f)
        // On its side the picture is turned back and covers the wide screen.
        val side = QrScan.previewFit(2400, 1080, 1280, 720, 90, 90)
        assertEquals(-90, side.degrees); assertEquals(2400f / 1280, side.cover, 1e-4f)
    }
}
