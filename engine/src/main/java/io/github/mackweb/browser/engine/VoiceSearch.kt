package io.github.mackweb.browser.engine

/**
 * The two buttons of a focused address bar not typed in (voice search and the QR scanner), and what spoken words open. The words
 * come from the device's speech screen: Mack receives only the text. `textEmpty` below means nothing has been typed: a page's own
 * address standing in the bar does not count.
 */
object VoiceSearch {
    const val DEFAULT_ON = false
    private const val MAX_QUERY = 2000

    fun micOffered(enabled: Boolean, focused: Boolean, textEmpty: Boolean, privateTab: Boolean) = enabled && focused && textEmpty && !privateTab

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
