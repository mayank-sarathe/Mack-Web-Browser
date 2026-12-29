package io.github.mackweb.browser.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Voice search and the QR scanner in the address bar. */
class AddressBarEntryWiringTest {
    private fun read(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()

    @Test fun theButtonsFollowTheSharedRules() {
        val show = read("Omnibox.kt").substringAfter("private fun showEntryButtons()").substringBefore("\n    }")
        assertTrue(show.contains("VoiceSearch.micOffered(host.voiceSearchOn, empty, host.currentTab?.isPrivate != false)"))
        assertTrue(show.contains("VoiceSearch.scanOffered(omniFocused, empty, host.canScan)"))
    }

    @Test fun voiceSearchSaysWhoHearsItAndOpensWhatWasSaid() {
        for (f in listOf("BrowserComponent.kt", "OverlayHost.kt")) assertTrue(f, read(f).contains("getBoolean(PrefKeys.VOICE_SEARCH, io.github.mackweb.browser.engine.VoiceSearch.DEFAULT_ON)"))
        assertTrue(read("SettingsPage.kt").contains("R.string.voice_search_note"))
        assertTrue(StringResources.en("voice_search_note").contains("usually Google's, which may send audio to its servers. Mack receives only the text."))
        // Filling the bar lost the words on the start page: coming back to the front closes the keyboard and the edit there.
        val said = read("VoiceSearchStart.kt")
        assertTrue(said.contains("VoiceSearch.addressText(spoken)"))
        assertTrue(said.contains("now.loadTypedHost(url) else now.loadUrl(url)"))
    }

    @Test fun theStartPagesMicIsTheSameVoiceSearch() {
        assertTrue(read("BrowserTabListener.kt").contains("message == \"voice\" -> if (tab === current) omnibox.voiceSearch()"))
        val page = File("src/main/assets/material-you/scripts/my-mackdex.js").readText()
        assertTrue(page.substringAfter("closest(\"#micIcon\")").substringBefore("}, true);").contains("send(\"voice\")"))
    }

    @Test fun voiceSearchNeverStartsFromAPrivateTabAndDoesNotHoldOffTheLock() {
        val v = read("VoiceSearchStart.kt")
        assertTrue(v.contains("if (tab.isPrivate) return"))
        assertTrue(v.substringAfter("host.startForResult(").substringBefore("catch").contains("PrivateLock.away.left()"))
        // Nothing is asked for or listened to before the private tab is turned away, and refusing still leaves the device's screen.
        assertTrue(v.indexOf("if (tab.isPrivate) return") < v.indexOf("RECORD_AUDIO)) listen"))
        assertTrue(v.contains("if (granted) listen(id, chip) else askDevice(id, chip)"))
        assertTrue(v.contains("else listener.cancel()"))
    }

    /** Google's service closed the microphone after one second when it was given a silence length. */
    @Test fun theSpeechServiceIsNotToldHowLongSilenceMayLast() {
        assertFalse(read("VoiceListener.kt").contains("SILENCE_LENGTH_MILLIS"))
    }

    @Test fun theMicrophoneIsLetGoWheneverTheCardGoesOrMackLeaves() {
        assertTrue(read("VoiceSearchStart.kt").contains("gone = { listener?.cancel()"))
        assertTrue(read("VoiceListener.kt").substringAfter("fun cancel()").contains("mic.destroy()"))
        val v = read("BrowserView.kt")
        assertTrue(v.substringAfter("fun onStop()").substringBefore("fun onOwnScreenResult").contains("c.voiceSearch.dismiss()"))
        assertTrue(v.substringAfter("c.privateLock.closeOverlays = {").substringBefore("c.orientation.start()").contains("c.voiceSearch.dismiss()"))
        assertTrue(v.substringAfter("fun destroy()").contains("c.voiceSearch.dismiss()"))
    }

    @Test fun theCameraGoesOffWheneverMackIsNotInFront() {
        val v = read("BrowserView.kt")
        assertTrue(v.substringAfter("fun onPause(inPip").substringBefore("fun onStop()").contains("c.qrScanner.closeCamera()"))
        assertTrue(v.substringAfter("fun onStop()").substringBefore("fun onOwnScreenResult").contains("c.qrScanner.dismiss()"))
        assertTrue(v.substringAfter("c.privateLock.closeOverlays = {").substringBefore("c.orientation.start()").contains("c.qrScanner.dismiss()"))
        val s = read("QrScanner.kt")
        assertTrue(s.contains("onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean { camera.close()"))
        assertTrue(s.contains("dialog.setOnDismissListener { camera.close()"))
    }

    @Test fun aScannedCodeIsShownAndNeverOpensByItself() {
        val s = read("QrScanner.kt")
        assertTrue(s.contains("closeCamera(); show(text, tabId, private)"))
        assertFalse(s.substringBefore("private fun openLink").substringAfter("private fun open(tabId").contains("loadUrl"))
        assertTrue(s.contains("else if (!private) tabs.openTab(url)"))
        assertTrue(s.contains("FLAG_SECURE"))
    }
}
