package io.github.mackweb.browser.engine

/**
 * The two buttons of an address bar not typed in (voice search and the QR scanner), and what spoken words open. The words
 * come from the device's speech screen: Mack receives only the text. `textEmpty` below means nothing has been typed: a page's own
 * address standing in the bar does not count.
 */
object VoiceSearch {
    const val DEFAULT_ON = true
    private const val MAX_QUERY = 2000

    /**
     * The mic stays in the address bar on every page, whether or not the bar is in use, until something is typed. The one exception is a
     * phone bar too narrow for it beside the site name: there it appears once the bar is tapped.
     */
    fun micOffered(enabled: Boolean, textEmpty: Boolean, privateTab: Boolean) = enabled && textEmpty && !privateTab

    /** A whole utterance that is a web address said aloud: "google dot com", "Google.com", "bbc . co . uk". */
    private val SPOKEN_ADDRESS = Regex("""(?:[a-z0-9-]+(?:\s*\.\s*|\s+dot\s+))+(?:com|in|org|net|edu|gov|io|co|uk|ai|app|dev|info|me|tv)""")

    /**
     * The spoken [text] as it would have been typed: an address said aloud is written as one, anything else stays as it was
     * said. Null when nothing was said.
     */
    fun addressText(text: CharSequence?): String? {
        val said = text?.take(MAX_QUERY)?.map { if (it.isISOControl()) ' ' else it }?.joinToString("")?.trim()
        if (said.isNullOrEmpty()) return null
        val lower = said.lowercase(java.util.Locale.ROOT)
        return if (SPOKEN_ADDRESS.matches(lower)) lower.replace(Regex("""\s+dot\s+|\s*\.\s*"""), ".") else said
    }

    fun scanOffered(focused: Boolean, textEmpty: Boolean, hasCamera: Boolean) = focused && textEmpty && hasCamera

    /**
     * The address to open for the spoken [text]: an http(s) page or a search, never a `mack://` page. [chip] is the engine picked
     * for this one search (`@yt`), which then searches for the words as they are. Null when nothing was said.
     */
    fun target(text: CharSequence?, chip: SearchEngine?, engine: SearchEngine, engines: List<SearchEngine>): String? {
        if (chip == null) return IncomingIntent.target(IncomingIntent.Source.SEARCH.name, text, engine, engines)
        val query = text?.take(MAX_QUERY)?.map { if (it.isISOControl()) ' ' else it }?.joinToString("")?.trim()
        return if (query.isNullOrEmpty()) null else chip.urlFor(query)
    }
}
