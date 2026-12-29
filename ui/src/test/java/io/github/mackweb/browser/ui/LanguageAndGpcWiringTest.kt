package io.github.mackweb.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LanguageAndGpcWiringTest {
    private fun read(path: String) = File("../$path").readText()
    private fun ui(name: String) = read("ui/src/main/java/io/github/mackweb/browser/ui/$name")
    private val manifest = read("app/src/main/AndroidManifest.xml")

    @Test fun aListOfTagsSaysWhichChoiceItIs() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.of(""))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.of("en"))
        assertEquals(AppLanguage.HINDI, AppLanguage.of("hi-IN,en-US"))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.of("fr-FR,hi"))
    }

    @Test fun everyChoiceButTheSystemsIsOneAndroidOffersToo() {
        val offered = Regex("<locale android:name=\"([^\"]+)\"").findAll(read("app/src/main/res/xml/locales_config.xml")).map { it.groupValues[1] }.toSet()
        assertEquals(offered, AppLanguage.entries.filter { it != AppLanguage.SYSTEM }.map { it.tag }.toSet())
    }

    @Test fun olderAndroidKeepsTheChoiceAndRedrawsForIt() {
        assertTrue(Regex("AppLocalesMetadataHolderService\"[^>]*>\\s*<meta-data android:name=\"autoStoreLocales\" android:value=\"true\"").containsMatchIn(manifest))
        assertTrue(read("app/src/main/java/io/github/mackweb/browser/MainActivity.kt").contains("browser.onLanguageApplied()"))
        assertTrue(ui("BrowserView.kt").substringAfter("fun onLanguageApplied").substringBefore("private var look").contains("onConfigurationChanged(resources.configuration)"))
    }

    @Test fun notificationsSpeakTheChosenLanguage() {
        for (name in listOf("DownloadService.kt", "MediaPlaybackService.kt")) assertTrue(name, ui(name).contains("super.attachBaseContext(base.inAppLanguage())"))
        for (name in listOf("ProjectionService.kt", "CaptureService.kt"))
            assertTrue(name, read("screenshare/src/main/java/io/github/mackweb/browser/screenshare/$name").contains("getContextForLanguage(base)"))
        assertTrue(!ui("TodoReminderCenter.kt").contains("c.getString(R.string."))
    }

    @Test fun theGpcSwitchWritesWhatTheStartReads() {
        assertTrue(ui("BrowserComponent.kt").contains("engine.gpcOnAllRequests = prefs.getBoolean(PrefKeys.GPC_ALL_REQUESTS, false)"))
        val host = ui("OverlayHost.kt").substringAfter("override var gpcEverywhere").substringBefore("override var voiceSearch")
        assertTrue(host.contains("putBoolean(PrefKeys.GPC_ALL_REQUESTS, v)"))
        assertTrue(host.contains("if (v) engine.gpcOnAllRequests = true"))
        assertTrue(ui("SettingsPage.kt").contains("host.gpcEverywhere = it"))
    }
}
