package io.github.mackweb.browser.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class OrbotWiringTest {
    private fun read(path: String) = File("..", path).readText()
    private val card get() = read("ui/src/main/java/io/github/mackweb/browser/ui/ProxySetup.kt")

    /** Without this, Android 11+ says Orbot is not installed when it is. */
    @Test fun orbotCanBeSeen() = assertTrue(read("ui/src/main/AndroidManifest.xml").contains("<package android:name=\"org.torproject.android\" />"))

    /** Saved before Orbot is opened: nothing goes out directly while Orbot is still off. */
    @Test fun theProxyIsInForceBeforeOrbotIsOpened() {
        val use = card.substringAfter("private fun useOrbot").substringBefore("private fun apply")
        assertTrue(use.indexOf("use(context, engine, Orbot.PROXY)") in 0 until use.indexOf("startActivity"))
        assertTrue(use.indexOf("orbot == null") in 0 until use.indexOf("use(context, engine, Orbot.PROXY)"))
        assertTrue(use.contains("openPage(Orbot.PAGE)"))
    }

    @Test fun aNameIsNotPrefetchedPastAProxy() = assertTrue(
        read("engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/WebViewTab.kt")
            .substringAfter("override fun preconnect").substringBefore("evaluateJavascript").contains("NetRoute.proxied("))

    @Test fun theWordsAreInBothLanguages() {
        for (dir in listOf("values", "values-hi")) {
            val words = read("ui/src/main/res/$dir/strings_page.xml")
            listOf("use", "note", "start", "missing_title", "missing", "page").forEach { assertTrue("$dir $it", words.contains("name=\"proxy_orbot_$it\"")) }
            assertTrue(words.substringAfter("name=\"proxy_orbot_note\">").substringBefore("</string>").contains("WebRTC"))
        }
    }
}
