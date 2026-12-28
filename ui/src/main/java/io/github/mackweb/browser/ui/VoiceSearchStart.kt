package io.github.mackweb.browser.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import io.github.mackweb.browser.engine.HttpsOnly
import io.github.mackweb.browser.engine.PrivateLock
import io.github.mackweb.browser.engine.SearchEngine
import io.github.mackweb.browser.engine.VoiceSearch

/**
 * The address bar's mic: the device's own speech screen listens and hands back text. Mack records nothing and needs no
 * microphone permission for this. Never from a private tab.
 */
class VoiceSearchStart(private val host: BrowserHost, private val model: TabsModel, private val search: SearchBook, private val signals: UiSignals) {
    private companion object { const val SILENCE_MS = 1000L }

    fun start(chip: SearchEngine?) {
        val tab = model.current ?: return
        if (tab.isPrivate) return
        val id = tab.id
        val ask = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            // Stop listening about a second after the voice stops. The speech app may keep its own timing.
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, SILENCE_MS)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, SILENCE_MS)
        try {
            host.startForResult(ask) { code, data ->
                if (code != Activity.RESULT_OK) return@startForResult
                val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                val now = model.current?.takeIf { it.id == id } ?: return@startForResult // the words were meant for the tab that asked
                // What was said is searched or opened at once, as Chrome does: the bar then shows where it went.
                val said = VoiceSearch.addressText(spoken) ?: return@startForResult
                val url = VoiceSearch.target(said, chip, search.default, search.all()) ?: return@startForResult
                if (chip == null && HttpsOnly.isBareHost(said, url)) now.loadTypedHost(url) else now.loadUrl(url)
            }
            // The speech screen gets no allowance from "Lock private tabs": if it takes Mack off the screen, they lock as usual.
            PrivateLock.away.left()
        } catch (_: ActivityNotFoundException) {
            signals.toast("This device has no voice input app")
        }
    }
}
