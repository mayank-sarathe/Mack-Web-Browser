package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.MaterialYouTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class MaterialYouParityTest {
    private val assets = File("src/main/assets/material-you")
    private val html get() = File(assets, "index.html").readText()
    private val js get() = File(assets, "scripts/my-mackdex.js").readText()
    private val controller get() = File("src/main/java/io/github/mackweb/browser/ui/NewTabController.kt").readText()

    // ---- theme resolver: the browser's choice (and, for System, what it currently shows) becomes the page's Light/Dark
    @Test fun themeResolver() {
        assertEquals("dark", MaterialYouTheme.mode("SYSTEM", systemDark = true))
        assertEquals("light", MaterialYouTheme.mode("SYSTEM", systemDark = false))
        assertEquals("light", MaterialYouTheme.mode("LIGHT", systemDark = true))
        assertEquals("dark", MaterialYouTheme.mode("DARK", systemDark = false))
    }

    @Test fun themeFlowsIntoTheStateTheSidebarAndPageShare() {
        fun mode(choice: String, dark: Boolean) = MyState.theme(JSONObject().put("mode", choice).put("palette", JSONObject().put("id", "default").put("dark", dark))).getString("mode")
        assertEquals("dark", mode("SYSTEM", true)); assertEquals("light", mode("SYSTEM", false))
        assertEquals("light", mode("LIGHT", true)); assertEquals("dark", mode("DARK", false))
        assertTrue("the page follows the browser's mode whenever its own segment disagrees", js.contains("segEl.dataset.active !== t.mode"))
    }

    // ---- GitHub / Feedback promo tiles are gone, with nothing left behind that looks them up
    @Test fun upstreamPromoTilesAreRemoved() {
        assertFalse(html.contains("class=\"tilesCont\"")); assertFalse(html.contains("id=\"github\"")); assertFalse(html.contains("id=\"feedback\""))
        assertFalse(html.contains("href=\"https://github.com/prem-k-r/MaterialYouNewTab\"\n") && html.contains("class=\"tiles\""))
        assertFalse(html.contains("feedback.html"))
        // translation lookups are guarded (`if (element)`), so the stale ids cannot throw
        assertTrue(File(assets, "scripts/languages.js").readText().contains("if (element)"))
        assertTrue("first section is still the toggles container", html.contains("<div class=\"toggleTextsCont\">"))
    }

    // ---- Classic Customize parity
    private fun classicState(): JSONObject = JSONObject().put("mode", "DARK").put("style", "MACOS").put("bar", "HIDE").put("abar", "BOTTOM").put("touch", true).put("my", true)
        .put("palette", JSONObject().put("id", "ocean")).put("palettes", JSONArray().put(JSONObject().put("id", "ocean").put("name", "Ocean").put("a", "#112233").put("b", "#445566")))
        .put("bg", JSONObject().put("kind", "GRADIENT").put("gradient", 2))

    @Test fun myStateCarriesEveryMirroredClassicSetting() {
        val c = MyState.classic(classicState())
        assertEquals("DARK", c.getString("mode")); assertEquals("MACOS", c.getString("style")); assertEquals("HIDE", c.getString("bar"))
        assertEquals("BOTTOM", c.getString("abar")); assertEquals("ocean", c.getString("paletteId")); assertEquals("GRADIENT", c.getString("bgKind"))
        assertTrue(c.getBoolean("my")); assertEquals(1, c.getJSONArray("palettes").length())
    }

    @Test fun mirrorControlsWriteThroughTheSameBridgeMessagesAsClassic() {
        for (m in listOf("mode:", "style:", "bar:", "abar:", "my:", "palette:", "bg:clean", "bg:grad:", "bg:image", "privacy:", "meetings:"))
            assertTrue("NewTabController handles $m", controller.contains("\"${m.removeSuffix(":")}") )
        for (m in listOf("\"mode:\"", "\"palette:\"", "\"bg:clean\"", "\"bg:image\"", "\"bg:grad:0\"", "my: \"my:\"", "style: \"style:\"", "abar: \"abar:\"", "bar: \"bar:\"", "\"privacy:\"", "\"meetings:\""))
            assertTrue("sidebar sends $m", js.contains(m))
        for (id in listOf("mdxThemeSection", "mdxLayoutSection", "mdxContentSection")) assertTrue(js.contains(id))
    }

    @Test fun sidebarIsOfflineAndPageHasNoRemoteCalls() {
        assertFalse(js.contains("http://") || Regex("fetch\\(\\s*[\"']https?:").containsMatchIn(js))
    }
}
