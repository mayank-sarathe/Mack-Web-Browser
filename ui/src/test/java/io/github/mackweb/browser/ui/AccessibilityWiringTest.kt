package io.github.mackweb.browser.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Screen readers, touch targets, contrast, right-to-left and the settings changes that no longer rebuild the browser. */
class AccessibilityWiringTest {
    private fun ui(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()
    private val sources = File("src/main/java/io/github/mackweb/browser/ui").listFiles { f -> f.extension == "kt" }!!
    private val manifest = File("../app/src/main/AndroidManifest.xml").readText()

    @Test fun aNewFontSizeDisplaySizeOrLanguageDoesNotRebuildTheBrowser() {
        val changes = manifest.substringAfter("android:name=\".MainActivity\"").substringAfter("android:configChanges=\"").substringBefore("\"").split("|")
        for (name in listOf("density", "fontScale", "fontWeightAdjustment", "locale", "layoutDirection", "uiMode")) assertTrue(name, name in changes)
        assertTrue(manifest.contains("android:supportsRtl=\"true\""))
    }

    @Test fun whatIsOnScreenIsDrawnAgainAndTypedTextIsPutBack() {
        val view = ui("BrowserView.kt")
        val changed = view.substringAfter("override fun onConfigurationChanged").substringBefore("private fun redrawRoots")
        assertTrue("sizes are read before anything is made again", changed.indexOf("redrawFor(newConfig)") < changed.indexOf("theme.onSystemUiModeChanged()"))
        assertTrue(changed.contains("typed.restore()"))
        val redraw = view.substringAfter("private fun redrawFor").substringBefore("return typed")
        assertTrue(redraw.contains("TypedInput(::redrawRoots)"))
        assertTrue("the bar with the focus stays in place", redraw.contains("restyleAll(arrange = false)"))
        assertTrue("a page's text size includes the font size", redraw.contains("setZoomPercent(c.defaults.zoom)"))
        assertTrue("web pages are not remade", !redraw.contains("loadUrl") && !redraw.contains(".reload("))
        // only the browser's own Start Pages are written again, and only for a new language: their words are put in when they are written
        assertTrue(redraw.lines().single { "reload" in it }.trim().startsWith("if (change.language) {"))
        assertTrue(view.substringAfter("private fun reloadStartTabs()").substringBefore("\n").contains("it.url == UrlPolicy.BLANK && !it.isSleeping"))
    }

    @Test fun whatAFullSizeLayerCoversIsHiddenFromScreenReaders() {
        val view = ui("BrowserView.kt")
        assertTrue(view.substringAfter("addOnGlobalLayoutListener").substringBefore("\n").contains("syncScreenReaderCover()"))
        val sync = view.substringAfter("private fun syncScreenReaderCover()").substringBefore("\n    }")
        assertTrue("the page under the tab grid, the sidebar and the tools", sync.contains("coveredBody.sync(body)"))
        assertTrue("the chrome under the side tab panel", sync.contains("coveredFrame.sync(c.tabBar.frame)"))
        assertTrue(ui("A11y.kt").contains("IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS"))
    }

    @Test fun paddingWithDifferentSidesFollowsTheReadingDirection() {
        val wrong = ArrayList<String>()
        for (file in sources) {
            val text = file.readText()
            for (call in Regex("(?<![A-Za-z])(setPadding|setMargins)\\(").findAll(text)) {
                if (text.substring(0, call.range.first).endsWith("fun ")) continue
                val args = arguments(text, call.range.last + 1)
                // Window insets, and padding read back as left and right, are absolute sides already.
                if (args.size == 4 && args[0].trim() != args[2].trim() && !Regex("inset|i\\.left|\\bleft\\b|paddingLeft|base\\[").containsMatchIn(args.joinToString())) wrong += "${file.name}: ${args.joinToString()}"
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun viewsPlacedFromTheLeftSayLeft() {
        // START becomes RIGHT in a right-to-left layout, where a leftMargin or a left-based offset is then ignored.
        assertTrue(!ui("SplitPanes.kt").contains("Gravity.START"))
        assertTrue(ui("OverlayHost.kt").contains("Gravity.TOP or Gravity.LEFT"))
        assertTrue(ui("ContextMenuController.kt").contains("Gravity.TOP or Gravity.LEFT, x, y"))
        for (name in listOf("ic_back", "ic_forward", "ic_sidebar")) assertTrue(name, File("src/main/res/drawable/$name.xml").readText().contains("android:autoMirrored=\"true\""))
        assertTrue(ui("Icons.kt").contains("setOf(\"back\", \"forward\", \"chevron\""))
    }

    @Test fun aPageKeptUnderTheOneInFrontIsNotReadOut() {
        val layout = ui("SplitPanes.kt").substringAfter("fun layout()")
        assertTrue(layout.contains("v.importantForAccessibility = if (underneath) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS"))
    }

    @Test fun progressDrawnByHandFillsFromTheStartEdge() {
        for (name in listOf("DownloadsFlyout.kt", "SegmentBar.kt")) assertTrue(name, ui(name).contains("if (layoutDirection == LAYOUT_DIRECTION_RTL) c.scale(-1f, 1f, w / 2, 0f)"))
        assertTrue(ui("TabPanelView.kt").contains("FrameLayout.LayoutParams(1, 1, Gravity.TOP or Gravity.LEFT)"))
    }

    @Test fun sharedControlsAreFullTouchTargetsWithARole() {
        assertTrue(ui("Buttons.kt").contains("LayoutParams(context.dpPx(48), context.dpPx(48))"))
        val kit = ui("Kit.kt")
        val small = kit.substringAfter("fun smallButton").substringBefore("fun segmented")
        assertTrue(small.contains("minHeight = dp(48)"))
        assertTrue(small.contains("announceAs()"))
        assertTrue(kit.substringAfter("fun toggleRow").substringBefore("\n    }").contains("announceAs(Switch::class.java"))
    }

    @Test fun textColoursAreHeldToWcagContrast() {
        val style = ui("ChromeStyle.kt")
        for (name in listOf("mute", "faint", "accent")) assertTrue(name, style.contains("val $name: Int = Contrast.readable($name"))
        assertTrue(ui("Kit.kt").contains("Contrast.readable(Color.parseColor(hex)"))
    }

    /** The top-level arguments of a call whose opening bracket ends just before [from]. */
    private fun arguments(text: String, from: Int): List<String> {
        val out = ArrayList<String>()
        var depth = 0; var start = from; var i = from
        while (i < text.length) {
            when (text[i]) {
                '(', '[', '{' -> depth++
                ')', ']', '}' -> if (depth == 0) { out += text.substring(start, i); return out } else depth--
                ',' -> if (depth == 0) { out += text.substring(start, i); start = i + 1 }
            }
            i++
        }
        return out
    }
}
