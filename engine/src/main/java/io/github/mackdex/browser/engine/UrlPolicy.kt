package io.github.mackdex.browser.engine

import java.net.URI

/** Which URLs the browser will navigate to, and how typed text becomes a URL. Pure JVM so it is unit-tested. */
object UrlPolicy {
    const val SEARCH_TEMPLATE = "https://duckduckgo.com/?q="
    const val BLANK = "about:blank"

    private val DANGEROUS = Regex("^\\s*(javascript|data|file|content|intent|blob|view-source|vbscript|filesystem):", RegexOption.IGNORE_CASE)
    private val HAS_HTTP_SCHEME = Regex("^https?://\\S+$", RegexOption.IGNORE_CASE)
    private val HOST_LIKE = Regex("^([\\w-]+\\.)+[a-zA-Z]{2,}(:\\d{1,5})?([/?#]\\S*)?$")
    private val IPV4 = Regex("^(\\d{1,3}\\.){3}\\d{1,3}(:\\d{1,5})?([/?#]\\S*)?$")
    private val LOCALHOST = Regex("^localhost(:\\d{1,5})?([/?#]\\S*)?$", RegexOption.IGNORE_CASE)

    /** Only web pages (and about:blank) may be loaded. Everything else (intent:, file:, javascript: ...) is refused. */
    fun isNavigable(url: String): Boolean {
        if (url == BLANK) return true
        val scheme = try { URI(url).scheme?.lowercase() } catch (_: Exception) { return false }
        return scheme == "https" || scheme == "http"
    }

    fun isSecure(url: String): Boolean = url.startsWith("https://", ignoreCase = true)

    /** Turn omnibox text into a URL: a web address, or a search. Never produces a non-web scheme. */
    fun resolveInput(input: String): String {
        val text = input.trim()
        if (text.isEmpty()) return BLANK
        if (DANGEROUS.containsMatchIn(text)) return search(text)
        if (HAS_HTTP_SCHEME.matches(text)) return text
        if (LOCALHOST.matches(text) || IPV4.matches(text)) return "http://$text"
        if (HOST_LIKE.matches(text)) return "https://$text"
        return search(text)
    }

    private fun search(text: String) = SEARCH_TEMPLATE + java.net.URLEncoder.encode(text, "UTF-8")
}
