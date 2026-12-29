package io.github.mackweb.browser.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import io.github.mackweb.browser.engine.HttpsOnly
import io.github.mackweb.browser.engine.PrivateLock
import io.github.mackweb.browser.engine.SearchEngine
import io.github.mackweb.browser.engine.VoiceSearch
import io.github.mackweb.browser.engine.VoiceSession

/**
 * The mic of the address bar and the start page. With the microphone allowed, Mack's own card listens through the device's
 * speech service, shows the words as they come and searches a second after they stop. Without it, the device's own speech
 * screen listens and hands back text. Never from a private tab.
 */
class VoiceSearchStart(
    private val context: Context, private val theme: ChromeTheme, private val host: BrowserHost,
    private val model: TabsModel, private val search: SearchBook, private val signals: UiSignals,
) {
    private var sheet: VoiceSheet? = null
    private val main = Handler(Looper.getMainLooper())

    fun start(chip: SearchEngine?) {
        val tab = model.current ?: return
        if (tab.isPrivate) return
        val id = tab.id
        if (host.hasPermission(Manifest.permission.RECORD_AUDIO)) listen(id, chip)
        // Refused is an answer too: the device's screen needs no permission of Mack's.
        // Posted: the answer arrives just before Mack is in front again.
        else host.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO)) { granted -> main.post { if (granted) listen(id, chip) else askDevice(id, chip) } }
    }

    /** Mack is leaving the screen, or something must not be covered: the microphone is let go. */
    fun dismiss() { sheet?.dismiss() }

    private fun listen(id: Int, chip: SearchEngine?) {
        if (model.current?.id != id) return
        dismiss()
        var listener: VoiceListener? = null
        lateinit var card: VoiceSheet
        // Android reports a closed card late: by then another may be up.
        card = VoiceSheet(context, theme.kit, tapMic = { listener?.finish() }, gone = { listener?.cancel(); if (sheet === card) sheet = null })
        listener = VoiceListener(context, show = card::heard, level = card::level) { step ->
            if (card.isShowing) when (step) { // closed by the user: nothing that arrives afterwards acts
                is VoiceSession.Step.Search -> { card.dismiss(); open(id, chip, step.words) }
                is VoiceSession.Step.Fail -> failed(card, id, chip, step)
                else -> Unit
            }
        }
        if (!listener.start()) askDevice(id, chip)
        else if (card.show()) sheet = card
        else listener.cancel() // no screen to show it on: the microphone is not used unseen
    }

    private fun failed(card: VoiceSheet, id: Int, chip: SearchEngine?, fail: VoiceSession.Step.Fail) {
        val message = when (fail.problem) {
            VoiceSession.Problem.NOTHING_HEARD -> context.getString(R.string.didnt_catch)
            VoiceSession.Problem.OFFLINE -> context.getString(R.string.voice_needs_net)
            VoiceSession.Problem.MIC_BUSY -> context.getString(R.string.mic_busy)
            VoiceSession.Problem.USE_SYSTEM -> { card.dismiss(); askDevice(id, chip); return }
        }
        val again = VoiceSheet.Choice(context.getString(R.string.try_again_word), primary = true) { listen(id, chip) }
        val cancel = VoiceSheet.Choice(context.getString(R.string.cancel)) {}
        if (fail.words.isEmpty()) card.failed(message, "", cancel, again)
        else card.failed(message, fail.words, cancel, VoiceSheet.Choice(context.getString(R.string.search_word)) { open(id, chip, fail.words) }, again)
    }

    private fun askDevice(id: Int, chip: SearchEngine?) {
        try {
            host.startForResult(VoiceListener.request(context.packageName)) { code, data ->
                if (code == Activity.RESULT_OK) open(id, chip, data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull())
            }
            // The speech screen gets no allowance from "Lock private tabs": if it takes Mack off the screen, they lock as usual.
            PrivateLock.away.left()
        } catch (_: ActivityNotFoundException) {
            signals.toast(context.getString(R.string.no_voice_app))
        }
    }

    /** What was said is searched or opened at once, as Chrome does: the bar then shows where it went. */
    private fun open(id: Int, chip: SearchEngine?, spoken: String?) {
        val now = model.current?.takeIf { it.id == id } ?: return // the words were meant for the tab that asked
        val said = VoiceSearch.addressText(spoken) ?: return
        val url = VoiceSearch.target(said, chip, search.default, search.all()) ?: return
        if (chip == null && HttpsOnly.isBareHost(said, url)) now.loadTypedHost(url) else now.loadUrl(url)
    }
}
