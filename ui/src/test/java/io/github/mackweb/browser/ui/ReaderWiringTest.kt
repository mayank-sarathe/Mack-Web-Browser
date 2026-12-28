package io.github.mackweb.browser.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The reader view and read aloud are wired to every way a page can be left. */
class ReaderWiringTest {
    private fun src(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()

    @Test fun theBundledReadabilityKeepsItsLicence() {
        val js = File("src/main/assets/reader/Readability.js").readText()
        assertTrue(js.startsWith("/*\n * Copyright (c) 2010 Arc90 Inc"))
        assertTrue(js.contains("Apache License, Version 2.0"))
        assertTrue(File("src/main/assets/reader/LICENSE").readText().contains("Version 2.0, January 2004"))
    }

    @Test fun speechStopsOnLockingAPrivateTabAndOnLeavingThePage() {
        val view = src("BrowserView.kt")
        // Leaving Mack no longer stops it: it goes on behind other apps, under PlaybackController (see BackgroundPlayWiringTest).
        assertTrue(view.substringAfter("c.privateLock.closeOverlays = {").substringBefore("c.orientation.start()").contains("c.playback.onPrivateLock()"))
        assertTrue(view.substringAfter("override fun selected(tab: EngineTab)").take(200).contains("c.reader.sync()"))
        assertTrue(view.substringAfter("override fun closing(tab: EngineTab)").take(250).contains("c.reader.forget(tab)"))
        val listener = src("BrowserTabListener.kt")
        assertTrue(listener.contains("reader?.onPageStarted(tab)"))
        assertTrue(listener.contains("reader?.onUrlChanged(tab, url)"))
    }

    @Test fun onlyAnOfflineVoiceIsEverSet() {
        val speech = src("ReadAloud.kt")
        assertTrue(speech.contains("it.isNetworkConnectionRequired"))
        assertTrue(speech.contains("engine.setVoice(voice) != TextToSpeech.SUCCESS"))
        assertTrue(!speech.contains("setLanguage"))
        assertTrue(File("src/main/AndroidManifest.xml").readText().contains("android.intent.action.TTS_SERVICE"))
    }
}
