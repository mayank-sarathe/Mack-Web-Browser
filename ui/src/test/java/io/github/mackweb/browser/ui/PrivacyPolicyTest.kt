package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.SearchEngines
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URL

/** What PRIVACY.md says about services that see what the user does, held against the code. */
class PrivacyPolicyTest {
    private fun read(path: String) = File("../$path").readText()
    private fun section(title: String): String {
        val policy = read("PRIVACY.md")
        assertTrue(title, policy.contains("\n## $title\n"))
        return policy.substringAfter("\n## $title\n").substringBefore("\n## ")
    }

    @Test fun searchSuggestionsNameEveryHostAndAreOff() {
        val said = section("Search suggestions (off by default)")
        assertTrue(read("ui/src/main/java/io/github/mackweb/browser/ui/SearchBook.kt").contains("getBoolean(\"suggest\", false)"))
        for (engine in SearchEngines.BUILT_IN) {
            val url = engine.suggestUrl
            if (url == null) assertTrue(engine.name, said.contains(engine.name))
            else assertTrue(engine.name, said.contains("`" + URL(url.replace("%s", "x")).host + "`"))
        }
        assertTrue(said.contains("private tabs or Guest"))
    }

    @Test fun safeBrowsingIsGooglesAndOn() {
        val said = section("Safe Browsing (Google, on)")
        assertTrue(said.contains("Google"))
        assertTrue(read("app/src/main/AndroidManifest.xml").contains("WebView.EnableSafeBrowsing\" android:value=\"true\""))
        assertTrue(read("engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/Hardening.kt").contains("safeBrowsingEnabled = true"))
    }
}
