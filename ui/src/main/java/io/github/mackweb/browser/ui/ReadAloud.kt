package io.github.mackweb.browser.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import io.github.mackweb.browser.engine.ReaderText
import io.github.mackweb.browser.engine.SpeechVoice

/**
 * Speaks an article with the device's text-to-speech engine, using only a voice that works offline (never the engine's default if
 * that one needs the network). One piece is queued at a time, so pause keeps the place. The engine is let go on [stop].
 * All calls, and [onChange], are on the main thread.
 */
class ReadAloud(private val context: Context, private val ui: Handler, private val toast: (String) -> Unit, private val onChange: () -> Unit) {
    enum class State { IDLE, STARTING, PLAYING, PAUSED }

    var state = State.IDLE
        private set
    private var tts: TextToSpeech? = null
    private var pieces: List<String> = emptyList()
    private var index = 0
    private var rate = 1f
    /** Raised whenever what is queued stops counting, so a late callback of the engine is ignored. */
    private var generation = 0

    private val audio get() = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener({ change -> if (change < 0) pause() }, ui)
        .build()
    /** Headphones pulled out: the article is not read out to the room. */
    private val noisy = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) = pause() }
    private var listening = false

    fun start(blocks: List<String>, pageLanguage: String, speed: Float) {
        stop()
        pieces = ReaderText.pieces(blocks)
        if (pieces.isEmpty()) { toast(context.getString(R.string.nothing_to_read)); return }
        rate = speed; index = 0; state = State.STARTING
        val mine = ++generation
        // Posted: with no engine installed the answer can arrive before the constructor has returned.
        tts = TextToSpeech(context.applicationContext) { status -> ui.post { if (mine == generation) ready(status, pageLanguage) } }
        onChange()
    }

    private fun ready(status: Int, pageLanguage: String) {
        val engine = tts ?: return
        if (status != TextToSpeech.SUCCESS) return fail(context.getString(R.string.no_tts))
        val voices = try { engine.voices?.filterNotNull().orEmpty() } catch (_: Exception) { emptyList() }
        val device = context.resources.configuration.locales[0].toLanguageTag()
        val preferred = try { engine.defaultVoice?.name } catch (_: Exception) { null }
        val chosen = ReaderText.voiceFor(
            voices.map { SpeechVoice(it.name, it.locale.toLanguageTag(), it.quality, it.isNetworkConnectionRequired, TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()) },
            pageLanguage, device, preferred,
        )
        val voice = voices.firstOrNull { it.name == chosen?.name }
        if (voice == null || engine.setVoice(voice) != TextToSpeech.SUCCESS) {
            return fail(context.getString(R.string.no_offline_voice, languageName(pageLanguage, device)))
        }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { ui.post { finished(utteranceId) } }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { ui.post { if (utteranceId == currentId()) fail(context.getString(R.string.voice_failed)) } }
        })
        play()
    }

    private fun currentId() = "$generation:$index"

    private fun finished(id: String?) {
        if (state != State.PLAYING || id != currentId()) return
        index++
        if (index >= pieces.size) stop() else speak()
    }

    private fun play() {
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { state = State.PAUSED; onChange(); return } // a phone call, say
        if (!listening) { ContextCompat.registerReceiver(context, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED); listening = true }
        state = State.PLAYING
        speak()
        onChange()
    }

    private fun speak() {
        val engine = tts ?: return
        engine.setSpeechRate(rate)
        if (engine.speak(pieces[index], TextToSpeech.QUEUE_FLUSH, null, currentId()) != TextToSpeech.SUCCESS) fail(context.getString(R.string.voice_failed))
    }

    fun pause() {
        if (state != State.PLAYING) return
        state = State.PAUSED; generation++
        tts?.stop()
        onChange()
    }

    /** Goes on from the start of the piece it was paused in. */
    fun resume() { if (state == State.PAUSED) play() }

    fun setRate(speed: Float) {
        rate = speed
        if (state != State.PLAYING) return
        generation++
        speak() // QUEUE_FLUSH: the piece starts again at the new speed
    }

    fun stop() {
        if (state == State.IDLE && tts == null) return
        generation++
        state = State.IDLE
        tts?.let { it.stop(); it.shutdown() }
        tts = null; pieces = emptyList(); index = 0
        audio.abandonAudioFocusRequest(focus)
        if (listening) { context.unregisterReceiver(noisy); listening = false }
        onChange()
    }

    /** [ReaderText.languageName] in the language of the interface. */
    private fun languageName(pageTag: String, deviceTag: String): String {
        fun locale(tag: String) = java.util.Locale.forLanguageTag(tag.trim().replace('_', '-'))
        val of = locale(pageTag).takeIf { it.language.isNotEmpty() } ?: locale(deviceTag)
        return of.getDisplayLanguage(context.resources.configuration.locales[0]).ifEmpty { context.getString(R.string.this_language) }
    }

    private fun fail(message: String) { stop(); toast(message) }
}
