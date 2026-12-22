package io.github.mackdex.browser.engine

/**
 * The user agents the browser sends. Android System WebView's own default UA carries a `; wv)` marker and `Version/4.0`, which
 * Google treats as an embedded browser and answers with `403: disallowed_useragent`. Every UA built here is clean of both.
 */
object UserAgents {
    /** The Chrome major version of [defaultUa] (the WebView's own UA), or [FALLBACK_MAJOR]. */
    fun major(defaultUa: String): String = Regex("Chrome/(\\d+)").find(defaultUa)?.groupValues?.get(1) ?: FALLBACK_MAJOR

    /** Mobile Chrome, in the reduced form Chrome itself sends (Android 10, device "K"), tracking the installed WebView's version. */
    fun mobile(defaultUa: String): String =
        "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/${major(defaultUa)}.0.0.0 Mobile Safari/537.36"

    /** Desktop Chrome on Linux. */
    fun desktop(defaultUa: String): String =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/${major(defaultUa)}.0.0.0 Safari/537.36"

    /** True when [ua] would not be recognised as an embedded WebView. */
    fun isClean(ua: String): Boolean = !Regex(";\\s*wv\\)").containsMatchIn(ua) && !ua.contains("Version/")

    private const val FALLBACK_MAJOR = "120"
}
