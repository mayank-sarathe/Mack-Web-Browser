package io.github.mackweb.browser.engine

import java.util.Locale

/** A speech voice as far as choosing one is concerned. [languageTag] is like "en-GB". */
data class SpeechVoice(val name: String, val languageTag: String, val quality: Int, val needsNetwork: Boolean, val installed: Boolean)

/** Read aloud: what is spoken, in which pieces, and by which voice. */
object ReaderText {
    /** Pieces are about this long, so pause and resume lose little. Far under Android's limit of 4000 characters for one utterance. */
    const val PIECE = 400

    /** The article's paragraphs cut into pieces to speak: whole sentences together up to [max]; a longer sentence is cut between words. */
    fun pieces(blocks: List<String>, max: Int = PIECE): List<String> {
        val out = ArrayList<String>()
        for (block in blocks) {
            val text = block.replace(SPACE, " ").trim()
            if (text.none { it.isLetterOrDigit() }) continue
            var held = ""
            for (sentence in text.split(SENTENCE_END).map { it.trim() }.filter { it.isNotEmpty() }) {
                for (part in cut(sentence, max)) {
                    if (held.isNotEmpty() && held.length + 1 + part.length > max) { out += held; held = "" }
                    held = if (held.isEmpty()) part else "$held $part"
                }
            }
            if (held.isNotEmpty()) out += held
        }
        return out
    }

    private fun cut(sentence: String, max: Int): List<String> {
        if (sentence.length <= max) return listOf(sentence)
        val out = ArrayList<String>()
        var rest = sentence
        while (rest.length > max) {
            var at = rest.lastIndexOf(' ', max)
            if (at <= 0) at = if (rest[max - 1].isHighSurrogate() && max > 1) max - 1 else max
            out += rest.substring(0, at).trim()
            rest = rest.substring(at).trim()
        }
        if (rest.isNotEmpty()) out += rest
        return out
    }

    /**
     * The voice to read a page in [pageTag] with, or null when the device has none that works offline for that language: a voice
     * that needs the network is never chosen. A page that names no language is read in the device's ([deviceTag]).
     * [preferred] is the engine's own default voice.
     */
    fun voiceFor(voices: Collection<SpeechVoice>, pageTag: String, deviceTag: String, preferred: String? = null): SpeechVoice? {
        val device = locale(deviceTag)
        val page = locale(pageTag).takeIf { it.language.isNotEmpty() } ?: device
        val country = page.country.ifEmpty { if (language(page) == language(device)) device.country else "" }
        return voices.filter { !it.needsNetwork && it.installed && language(locale(it.languageTag)) == language(page) }
            .sortedWith(
                compareByDescending<SpeechVoice> { country.isNotEmpty() && locale(it.languageTag).country.equals(country, true) }
                    .thenByDescending { it.name == preferred }
                    .thenByDescending { it.quality }
                    .thenBy { it.name },
            ).firstOrNull()
    }

    /** The name of the page's language, for the message that says no voice was found. */
    fun languageName(pageTag: String, deviceTag: String): String =
        (locale(pageTag).takeIf { it.language.isNotEmpty() } ?: locale(deviceTag)).getDisplayLanguage(Locale.ENGLISH).ifEmpty { "this language" }

    private fun locale(tag: String) = Locale.forLanguageTag(tag.trim().replace('_', '-'))

    /** Three-letter codes, so "en" and "eng" (some speech engines) are one language. */
    private fun language(l: Locale): String = try { l.isO3Language } catch (_: java.util.MissingResourceException) { l.language }

    private val SPACE = Regex("[\\s\\u00a0]+")
    private val SENTENCE_END = Regex("(?<=[.!?…।])\\s+|(?<=[。！？])")
}
