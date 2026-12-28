package io.github.mackweb.browser.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import io.github.mackweb.browser.engine.PrivateLock
import io.github.mackweb.browser.engine.SearchEngine
import io.github.mackweb.browser.engine.VoiceSearch

/**
 * The address bar's mic: the device's own speech screen listens and hands back text. Mack records nothing and needs no
 * microphone permission for this. Never from a private tab.
 */
class VoiceSearchStart(private val host: BrowserHost, private val model: TabsModel, private val search: SearchBook, private val signals: UiSignals) {
    /** [fill] puts the words in the address bar to be checked first; without it they are searched or opened at once. */
    fun start(chip: SearchEngine?, fill: ((String) -> Unit)? = null) {
        val tab = model.current ?: return
        if (tab.isPrivate) return
        val id = tab.id
        val ask = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        try {
            host.startForResult(ask) { code, data ->
                if (code != Activity.RESULT_OK) return@startForResult
                val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                val now = model.current?.takeIf { it.id == id } ?: return@startForResult // the words were meant for the tab that asked
                if (fill != null) VoiceSearch.addressText(spoken)?.let(fill)
                else VoiceSearch.target(spoken, chip, search.default, search.all())?.let { now.loadUrl(it) }
            }
            // The speech screen gets no allowance from "Lock private tabs": if it takes Mack off the screen, they lock as usual.
            PrivateLock.away.left()
        } catch (_: ActivityNotFoundException) {
            signals.toast("This device has no voice input app")
        }
    }
}
