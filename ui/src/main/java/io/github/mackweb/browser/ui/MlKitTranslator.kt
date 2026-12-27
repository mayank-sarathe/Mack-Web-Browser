package io.github.mackweb.browser.ui

import android.content.Context
import com.google.mlkit.common.MlKit
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions

/**
 * The only file that calls Google's ML Kit (closed source). Text is translated on the device; the library reports usage to Google
 * (PRIVACY.md). Its start-up provider is removed in the app manifest, so nothing of it runs until this object is first created,
 * which only happens after the user has agreed. Every callback arrives on the main thread.
 */
internal class MlKitTranslator(context: Context) {
    init {
        // Throws when this process has already initialised it, which is fine.
        try { MlKit.initialize(context.applicationContext) } catch (_: IllegalStateException) {}
    }

    private val models get() = RemoteModelManager.getInstance()
    private fun model(language: String) = TranslateRemoteModel.Builder(language).build()

    fun identify(text: String, done: (String?) -> Unit) {
        val client = LanguageIdentification.getClient()
        client.identifyLanguage(text).addOnCompleteListener { done(if (it.isSuccessful) it.result else null); client.close() }
    }

    /** The languages whose model is on the device; null when ML Kit cannot say. */
    fun downloaded(done: (Set<String>?) -> Unit) {
        models.getDownloadedModels(TranslateRemoteModel::class.java).addOnCompleteListener { t ->
            done(if (t.isSuccessful) t.result.map { it.language }.toSet() else null)
        }
    }

    fun download(language: String, wifiOnly: Boolean, done: (Boolean) -> Unit) {
        val conditions = DownloadConditions.Builder().apply { if (wifiOnly) requireWifi() }.build()
        models.download(model(language), conditions).addOnCompleteListener { done(it.isSuccessful) }
    }

    fun delete(language: String, done: () -> Unit) { models.deleteDownloadedModel(model(language)).addOnCompleteListener { done() } }

    /** One source and target pair; [close] it when the page is done. */
    class Run(private val translator: Translator) {
        private var closed = false
        fun translate(text: String, done: (String?) -> Unit) {
            if (closed) return
            translator.translate(text).addOnCompleteListener { if (!closed) done(if (it.isSuccessful) it.result else null) }
        }
        fun close() { if (!closed) { closed = true; translator.close() } }
    }

    fun open(source: String, target: String) =
        Run(Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(target).build()))

    companion object {
        /** A fixed list inside the library: reading it starts nothing and sends nothing. */
        val languages: List<String> by lazy { TranslateLanguage.getAllLanguages() }
    }
}
