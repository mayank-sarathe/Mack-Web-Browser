package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.LaunchAction
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Home screen search widget and the launcher shortcuts: who may send them, and what they may do. */
class LaunchWiringTest {
    private fun ui(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()
    private fun app(path: String) = File("../app/src/main/$path").readText()
    private val manifest get() = app("AndroidManifest.xml")
    private fun element(named: String) = manifest.substringAfter("android:name=\"$named\"").substringBefore(">")

    @Test fun nothingThatTakesALaunchActionIsExported() {
        for (name in listOf(".LaunchEntry", ".LaunchActivity", ".SearchWidget")) assertTrue(name, element(name).contains("android:exported=\"false\""))
        assertFalse(element(".LaunchActivity").contains("intent-filter"))
        assertTrue("its task, not the browser's, is what a shortcut clears", element(".LaunchActivity").contains("android:taskAffinity=\"\""))
    }

    @Test fun mainActivityReadsOnlyTheActionAndOnlyThroughTheAlias() {
        val main = app("java/io/github/mackweb/browser/MainActivity.kt")
        val reader = main.substringAfter("private fun launchAction(intent: Intent)").substringBefore("/** A tap on a To-Do")
        assertTrue(reader.contains("intent.component?.className == LaunchActivity.ENTRY"))
        assertTrue(reader.contains("LaunchAction.parse(intent.action)"))
        assertFalse(reader.contains("Extra"))
        assertFalse(reader.contains("intent.data"))
        assertTrue("never a replay", main.contains("if (fresh) launchAction(intent) else null"))
        val forwarder = app("java/io/github/mackweb/browser/LaunchActivity.kt")
        assertTrue(forwarder.contains("LaunchAction.parse(intent.action)"))
        assertFalse(forwarder.contains("Extra"))
        assertFalse(forwarder.contains("intent.data"))
    }

    @Test fun aLaunchIsMackDexsOnlyWhenAndroidSaysSo() {
        val main = app("java/io/github/mackweb/browser/MainActivity.kt")
        val check = main.substringAfter("private fun fromMackDex(delivered: Intent)").substringBefore("\n    }")
        assertTrue("the sender's own referrer extras go before the referrer is read",
            check.indexOf("removeExtra(Intent.EXTRA_REFERRER)") in 0 until check.indexOf("referrer?.toString()"))
        assertTrue(check.contains("removeExtra(Intent.EXTRA_REFERRER_NAME)"))
        assertTrue(check.contains("MackDexLaunch.matches(MackDexPresence.isMackDexTrusted(this)"))
        assertEquals("the referrer is read nowhere else", 1, Regex("referrer\\?\\.").findAll(main).count())
        assertFalse("the layout name alone proves nothing", main.contains("hasExtra(EXTRA_LAYOUT)"))
    }

    @Test fun everyShortcutNamesAKnownActionAndTheForwarder() {
        val xml = app("res/xml/shortcuts.xml")
        val actions = Regex("android:action=\"([^\"]+)\"").findAll(xml).map { LaunchAction.parse(it.groupValues[1]) }.toList()
        assertEquals(listOf(LaunchAction.NEW_TAB, LaunchAction.NEW_PRIVATE, LaunchAction.SEARCH, LaunchAction.SCAN), actions)
        assertEquals(actions.size, Regex("android:targetClass=\"io.github.mackweb.browser.LaunchActivity\"").findAll(xml).count())
        assertTrue(File("../app/build.gradle").readText().contains("applicationId 'io.github.mackweb.browser'"))
        assertEquals(actions.size, Regex("android:targetPackage=\"io.github.mackweb.browser\"").findAll(xml).count())
        assertFalse(xml.contains("android:data="))
    }

    @Test fun theWidgetShowsNothingFromTheBrowserAndItsTapsCannotBeChanged() {
        val widget = app("java/io/github/mackweb/browser/SearchWidget.kt")
        assertTrue(widget.contains("PendingIntent.FLAG_IMMUTABLE"))
        assertFalse(widget.contains("setTextViewText"))
        assertFalse(widget.contains("BrowserStore"))
        assertFalse(widget.contains("SharedPreferences"))
    }

    @Test fun aPrivateTabAsksForThePasscodeAndNothingElseActsOverTheLock() {
        val handler = ui("BrowserView.kt").substringAfter("private fun runLaunchAction(action: LaunchAction)").substringBefore("private fun runWhenFocused")
        assertTrue(handler.substringBefore("closeForLaunch()").contains("if (overlays.guide.isOpen) return"))
        assertTrue(handler.contains("tabs.openTab(null, private = true)"))
        assertTrue(handler.contains("if (!c.privateLock.coverShown && !overlays.guide.isOpen) when (action)"))
        assertTrue(ui("BrowserView.kt").substringAfter("fun onStop()").substringBefore("fun onOwnScreenResult").contains("whenFocused = null"))
    }

    @Test fun forceZoomReachesEveryTab() {
        assertEquals(4, Regex("forceZoom = defaults.forceZoom").findAll(ui("TabController.kt")).count())
        assertEquals(4, Regex("TabRequest\\(").findAll(ui("TabController.kt")).count())
    }

    @Test fun aVideoThatGrowsBackIsMadeToAgreeWithItsButton() {
        val restore = MediaScript.RESTORE
        assertTrue(restore.contains("if(e.isTrusted)tapped=1") && restore.contains("if(tapped)HTMLMediaElement.prototype.pause.call(v)"))
        assertTrue(restore.contains("delete v.pause;agree()") && restore.contains("if(!v.paused&&says){HTMLMediaElement.prototype.pause.call(v);var r=v.play()"))
        assertTrue(MediaScript.TOGGLE.contains("p.pauseVideo()") && MediaScript.TOGGLE.contains("p.playVideo()"))
    }
}
