package io.github.mackweb.browser.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Source-level checks: who may act for a userscript, and that nothing with a power is saved unseen. */
class UserscriptWiringTest {
    private fun src(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()
    private val tab = File("../engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/WebViewTab.kt").readText()
    private val listener = src("BrowserTabListener.kt").substringAfter("private fun scriptMayAct").substringBefore("override fun onFindResult")
    private val installer = src("UserscriptInstaller.kt")

    @Test fun onlyTheFrontTabAndNeverALockedOrPrivateOneWhereItWouldLeaveTheTab() {
        assertTrue(listener.substringBefore("\n    override").let { it.contains("tab === current") && it.contains("!heldByLock(tab)") && it.contains("privateLock?.hides(tab)") })
        assertTrue(listener.substringAfter("fun onUserscriptLink").substringBefore("installer.fromLink").contains("tab.isPrivate || !scriptMayAct(tab)"))
        assertTrue(listener.substringAfter("fun onScriptOpenTab").substringBefore("fun onScriptCopy").contains("private = tab.isPrivate"))
        assertTrue(listener.substringAfter("fun onScriptCopy").substringBefore("setPrimaryClip").contains("tab.isPrivate || !scriptMayAct(tab)"))
    }

    @Test fun onlyATapOutsidePrivateTabsOffersAnInstall() {
        val line = tab.lines().single { it.contains("listener.onUserscriptLink") }
        assertTrue(line.contains("request.hasGesture()") && line.contains("!request.isRedirect") && line.contains("!isPrivate"))
    }

    @Test fun savingGoesThroughTheReviewUnlessThereIsNothingToApprove() {
        assertTrue(installer.contains("if (script.grants.isEmpty() && script.meta.requires.isEmpty()) return store.install(script)"))
        assertFalse(installer.substringAfter("fun fromLink").substringBefore("fun fromText").contains("store.install"))
        assertTrue(installer.substringAfter("private fun review").contains("consent = true"))
        assertTrue("every line is shown", installer.substringAfter("private fun review").contains("section.lines.forEach"))
    }

    @Test fun theBridgeIsOnlyThereWhenATabHasScripts() {
        assertTrue(tab.contains("if (sources.isNotEmpty()) webView.addJavascriptInterface(UserScriptBridge(tab), scriptBridge)"))
        assertTrue("declared before init", tab.indexOf("private var userScripts") < tab.indexOf("init { setup() }"))
    }

    @Test fun aWokenTabGetsItsScriptsAgain() {
        val wake = tab.substringAfter("override fun wake()").substringBefore("override fun destroy()")
        assertTrue("setup() skips scripts for a sleeping tab", wake.indexOf("isSleeping = false") < wake.indexOf("setup()"))
    }
}
