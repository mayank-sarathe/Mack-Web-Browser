package io.github.mackweb.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpuFaultTest {
    private val bad = "E/chromium(21997): [ERROR:ui/gl/scoped_egl_image.cc:23] Failed to create EGLImage: EGL_BAD_PARAMETER"

    @Test fun firesOnceAfterRepeatedImageFailures() {
        val d = GpuFaultDetector()
        assertFalse(d.onLine(bad, 0))
        assertFalse(d.onLine(bad, 1))
        assertTrue(d.onLine(bad, 2))
        assertFalse(d.onLine(bad, 3))
    }

    @Test fun ignoresOtherLinesAndStrayFailuresFarApart() {
        val d = GpuFaultDetector()
        repeat(10) { assertFalse(d.onLine("E/chromium(1): RasterDecoderImpl: Context lost during MakeCurrent.", it.toLong())) }
        repeat(10) { assertFalse(d.onLine(bad, it * 20_000L)) }
    }
}
