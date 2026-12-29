package io.github.mackweb.browser.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** A card picture is copied from the screen, so none may be taken while something lies over the page. */
class ThumbCoverWiringTest {
    private fun read(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()

    @Test fun captureSkipsACoveredPage() {
        assertTrue(read("Thumbnails.kt").contains("!v.isShown || pageCovered()"))
        assertTrue(read("BrowserView.kt").contains("c.thumbs.pageCovered = overlays.pageCovered"))
    }
}
