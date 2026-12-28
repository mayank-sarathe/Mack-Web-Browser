package io.github.mackweb.browser.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import io.github.mackweb.browser.engine.VoiceSession
import io.github.mackweb.browser.engine.VoiceSession.Step

/**
 * The microphone side of one voice search: the device's speech service, the pause timer, and [VoiceSession] deciding between
 * them. [show] gets the words as they come, [level] the loudness from 0 to 1, [done] a [Step.Search] or a [Step.Fail] once.
 * Main thread only. [cancel] ends it silently and lets the microphone go.
 */
internal class VoiceListener(
    private val context: Context, private val show: (String) -> Unit, private val level: (Float) -> Unit, private val done: (Step) -> Unit,
) : RecognitionListener {
    private val session = VoiceSession()
    private val timer = Handler(Looper.getMainLooper())
    private val timedOut = Runnable { take(session.timedOut()) }
    private var recognizer: SpeechRecognizer? = null
    private var startedAt = 0L
    private val again = Runnable { if (!listen()) done(Step.Fail(VoiceSession.Problem.NOTHING_HEARD, "")) }

    /** False when this device has no speech service an app may use. */
    fun start(): Boolean {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) return false
        startedAt = SystemClock.elapsedRealtime()
        return listen()
    }

    private fun listen(): Boolean = try {
        recognizer = SpeechRecognizer.createSpeechRecognizer(context).also {
            it.setRecognitionListener(this)
            it.startListening(request(context.packageName))
        }
        restartTimer()
        true
    } catch (_: RuntimeException) {
        cancel(); false
    }

    private fun elapsed() = SystemClock.elapsedRealtime() - startedAt

    /** The user taps the mic: they have finished speaking. */
    fun finish() = take(session.stopAsked())

    fun cancel() {
        timer.removeCallbacks(timedOut)
        timer.removeCallbacks(again)
        release()
    }

    private fun release() {
        val mic = recognizer ?: return
        recognizer = null
        mic.setRecognitionListener(null)
        mic.destroy()
    }

    private fun take(step: Step) {
        if (recognizer == null) return // a late report from a turn already over
        when (step) {
            is Step.Show -> { show(step.words); if (step.restartTimer) restartTimer() }
            Step.Stop -> { restartTimer(); recognizer?.stopListening() }
            is Step.Search, is Step.Fail -> { cancel(); done(step) }
            // A new recognizer, a moment later: the old one may still be letting the microphone go.
            Step.Again -> { timer.removeCallbacks(timedOut); release(); timer.postDelayed(again, AGAIN_AFTER_MS) }
            Step.Ignore -> Unit
        }
    }

    private fun restartTimer() {
        timer.removeCallbacks(timedOut)
        timer.postDelayed(timedOut, session.waitMs)
    }

    override fun onReadyForSpeech(params: Bundle?) = Unit
    override fun onBeginningOfSpeech() = take(session.speaking())
    override fun onRmsChanged(rmsdB: Float) = level((rmsdB / 10f).coerceIn(0f, 1f))
    override fun onBufferReceived(buffer: ByteArray?) = Unit
    override fun onEndOfSpeech() = take(session.speechEnded())
    override fun onError(error: Int) {
        Log.i(TAG, "speech service error $error after ${elapsed()} ms") // no words, ever
        take(session.error(error, elapsed()))
    }

    override fun onResults(results: Bundle?) = take(session.result(first(results), elapsed()))
    override fun onPartialResults(partialResults: Bundle?) = take(session.partial(first(partialResults)))
    override fun onEvent(eventType: Int, params: Bundle?) = Unit

    private fun first(results: Bundle?) = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

    companion object {
        private const val TAG = "MackVoice"
        private const val AGAIN_AFTER_MS = 150L

        /** What is asked of a speech service, by Mack's own screen and by the device's. */
        fun request(packageName: String): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            // No silence lengths: Google's service counts them from the moment the microphone opens, and closed it after a
            // second, before anything was said. [VoiceSession] times the pause after the words instead.
    }
}
