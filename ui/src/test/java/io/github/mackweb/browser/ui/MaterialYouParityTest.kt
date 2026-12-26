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
        for (m in listOf("mode:", "style:", "bar:", "abar:", "my:", "bg:clean", "bg:grad:", "bg:image", "privacy:", "meetings:"))
            assertTrue("NewTabController handles $m", controller.contains("\"${m.removeSuffix(":")}") )
        for (m in listOf("\"mode:\"", "\"bg:clean\"", "\"bg:image\"", "\"bg:grad:0\"", "style: \"style:\"", "abar: \"abar:\"", "bar: \"bar:\"", "show(\"privacy\", on)", "show(\"meetings\", on)", "send(key + \":\" + (on ? \"show\" : \"hide\"))"))
            assertTrue("sidebar sends $m", js.contains(m))
        assertTrue(File(assets, "scripts/my-shim.js").readText().contains("\"my:\""))
        for (id in listOf("mdxCustomize", "mdxLayoutSection", "mdxSection")) assertTrue(js.contains(id))
    }

    // ---- v2.0.1 sidebar redesign
    @Test fun sidebarHasNoBannerNoColorThemeRowAndScopedBackground() {
        assertFalse("big banner heading removed", html.contains("<h1>Material You New Tab</h1>"))
        assertFalse(html.contains("class=\"topDiv\"><h1>")); assertFalse(html.contains("topDiv\">\n                <h1>"))
        assertFalse("no palette picker row in the sidebar", js.contains("\"Color theme\"") || js.contains("mdx-pal"))
        assertTrue(js.contains("Classic start page only"))
        for (k in listOf("\"style\"", "\"abar\"", "\"bar\"")) assertTrue("uniform sibling rows: $k", js.contains("srow($k"))
        for (t in listOf("Numbers", "Meeting shortcuts", "Clock and date")) assertTrue(js.contains("switchRow(") && js.contains("\"$t\""))
        val css = File(assets, "my-mackdex.css").readText()
        assertTrue("wallpaper, accent swatches and the page's own Light/Dark control are not offered", css.contains("#mdxPanel #menuBar .appearanceSection, #mdxPanel #menuBar #clockHidden, #mdxPanel #menuBar #greetingField { display: none !important; }"))
        val shim = File(assets, "scripts/my-shim.js").readText()
        assertTrue("the Classic | Material You switch is Customize > Start Page", shim.contains("window.mackdexStartPage") && !shim.contains("mdx-head"))
    }

    // ---- shortcuts are gone from the page: no button, dialog, customize section, edit page or script
    @Test fun noShortcutUiIsLeftOnMaterialYou() {
        val html = File(assets, "index.html").readText()
        assertTrue(!File(assets, "scripts/shortcuts.js").exists() && File(assets, "scripts/icon-utils.js").exists() && !html.contains("shortcuts.js") && html.contains("scripts/icon-utils.js"))
        for (dead in listOf("newShortcutButton", "adaptiveIconToggle", "adaptiveIconField", "shortcutEditPage", "shortcutEditButton", "shortcutsSectionTitle", "mostVisitedCheckbox"))
            assertFalse("index.html still has $dead", html.contains(dead))
        assertFalse(js.contains("addShortcutDialog") || js.contains("#newShortcutButton") || js.contains("syncAdaptive"))
        assertFalse(File(assets, "scripts/languages.js").readText().contains("newShortcutButton"))
        assertTrue("AI tools keep their icon helpers", File(assets, "scripts/icon-utils.js").readText().contains("const iconUtils"))
        assertTrue(File(assets, "scripts/my-shim.js").readText().contains("\"shortcutAmount\", \"0\""))   // an old profile list stays harmless
    }

    @Test fun bookmarksSidebarHasHeaderCountSearchFooterAndEmptyState() {
        for (id in listOf("mdxBmCount", "mdxBmAdd", "mdxBmClose", "mdxBmEmpty", "mdxBmManage", "bookmarkSearch")) assertTrue(id, html.contains("id=\"$id\""))
        assertTrue(html.contains("data-action=\"openTab\"") && html.contains("data-action=\"copyUrl\"") && html.contains("data-action=\"delete\""))
        assertTrue("manage link reaches the native Bookmarks page", js.contains("page:bookmarks") && File("src/main/java/io/github/mackweb/browser/ui/MaterialYouBridge.kt").readText().contains("page:bookmarks"))
        assertTrue(File(assets, "scripts/bookmarks.js").readText().contains("case \"copyUrl\""))
    }

    // ---- icons keep their colours
    @Test fun iconsAreNeverGreyedOut() {
        val css = File(assets, "my-mackdex.css").readText()
        assertFalse("meeting tiles are not turned grey by Adaptive icons", css.contains("grayscale(1); mix-blend-mode"))
        for (u in listOf("www.youtube.com", "mail.google", "maps.google", "drive.google", "meet.google", "/spreadsheets/")) assertTrue(u, css.contains(".icon-item[href*=\"$u\"] .menuicon"))
        assertTrue(css.contains("mdxGoogleGrad") && html.contains("id=\"mdxGoogleGrad\""))
    }

    @Test fun sidebarIsOfflineAndPageHasNoRemoteCalls() {
        assertFalse(js.contains("http://") || Regex("fetch\\(\\s*[\"']https?:").containsMatchIn(js))
    }

    @Test fun neitherStartPageLoadsAnythingRemote() {
        val remote = Regex("""(?:src|href)\s*=\s*["']https?://[^"']*["'][^>]*(?:rel=["']?stylesheet|type=["']?text/css)|<(?:script|img|iframe|link)[^>]+(?:src|href)=["']https?://|url\(\s*["']?https?://|@import\s+(?:url\()?["']?https?://""", RegexOption.IGNORE_CASE)
        val files = listOf(File("src/main/res/raw/home.html"), File(assets, "index.html"), File(assets, "style.css"), File(assets, "my-mackdex.css"))
        files.forEach { f -> assertFalse("${f.name} must not load a remote resource", remote.containsMatchIn(f.readText())) }
        File(assets, "scripts").listFiles { x -> x.extension == "js" }!!.forEach { f ->
            assertFalse("${f.name} must not fetch a remote address", Regex("""fetch\(\s*["'`]https?:|XMLHttpRequest|new\s+WebSocket\(\s*["']wss?:|navigator\.sendBeacon""").containsMatchIn(f.readText()))
        }
    }
}
