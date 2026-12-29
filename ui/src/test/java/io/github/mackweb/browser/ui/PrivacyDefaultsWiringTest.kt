package io.github.mackweb.browser.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class PrivacyDefaultsWiringTest {
    private val root = File("..")
    private fun read(path: String) = File(root, path).readText()
    private fun sources() = listOf("app", "engine", "engine-webview", "screenshare", "shields", "ui", "userscripts")
        .flatMap { File(root, "$it/src/main").walk().filter { f -> f.extension == "kt" || f.extension == "java" }.toList() }
    private val tab get() = read("engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/WebViewTab.kt")

    /** A connection opened any other way would go round the user's proxy. */
    @Test fun everyConnectionIsOpenedThroughNetRoute() {
        val direct = sources().filter { it.name != "ProxySettings.kt" }.filter { f -> f.readText().let { "openConnection" in it || "openStream()" in it } }
        assertEquals(emptyList<String>(), direct.map { it.name })
    }

    /** `clearProxyOverride` anywhere else would silently remove the user's proxy. */
    @Test fun onlyTheApplierTouchesTheProxyOverride() {
        val users = sources().filter { "ProxyController" in it.readText() }.map { it.name }
        assertEquals(listOf("ProxyApplier.kt"), users)
        assertTrue(tab.contains("ProxyApplier.flush(then)"))
    }

    @Test fun pageRequestsAskTheProxyGate() {
        assertTrue(tab.contains("ProxyApplier.refusal(request, ctx)"))
        assertTrue(read("engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/WebViewEngine.kt").contains("ProxyApplier.refusal(request, context)"))
        assertTrue(read("app/src/main/java/io/github/mackweb/browser/MackApp.kt").contains("ProxyStore.start(this)"))
    }

    @Test fun theScriptletBridgeHasNoFixedName() {
        assertFalse(sources().any { "__mdxsh" in it.readText() })
        assertTrue(tab.contains("addJavascriptInterface(ScriptletBridge(), scriptletBridgeName)"))
        assertTrue(tab.contains("var b=window.BRIDGE;"))
    }

    @Test fun privateTabsAskTheKeyboardNotToLearn() {
        assertTrue(tab.contains("noLearning = request.isPrivate"))
        assertTrue(read("ui/src/main/java/io/github/mackweb/browser/ui/FindBar.kt").contains("IME_FLAG_NO_PERSONALIZED_LEARNING"))
    }

    @Test fun webViewMetricsAreOff() = assertTrue(read("app/src/main/AndroidManifest.xml").contains("android.webkit.WebView.MetricsOptOut\" android:value=\"true\""))
}
