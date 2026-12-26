package io.github.mackweb.browser.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File


/** The start page's background is its own layer: switching it must never touch the page content. */
class StartPageBackgroundTest {
    private val html = File("src/main/res/raw/home.html").readText()
    @Test fun backgroundIsASeparateLayer() {
        assertTrue(html.contains("id=\"bgl\""))
        assertFalse("body classes must not be reset", html.contains("body.className"))
        assertFalse("background must not live on body", Regex("body\\.(g\\d|img)").containsMatchIn(html))
    }
    @Test fun contentStaysReadableOverAPicture() {
        assertTrue(html.contains(":root.ov"))
        assertTrue(html.contains("#bgl{position:fixed;inset:0;z-index:-1"))
        // plates, not a veil: text sits on its own plate and nothing dims the whole picture any more
        assertFalse(html.contains("#bgl.img::after")); assertTrue(html.contains(":root.ov .plate{background:var(--plate)"))
    }
    @Test fun everyMeetingTileCarriesAnIconPlaceholder() = assertEquals(7, Regex("\\{\\{mark:[a-z]+\\}\\}").findAll(html).count())
    @Test fun noShortcutUiIsLeftOnClassic() = assertTrue(listOf("Add shortcut", "id=\"addsc\"", "id=\"dlg\"", "openDlg(", "drawSc(").none { html.contains(it) })
}
