package io.github.mackweb.browser.engine.webview

/**
 * Scriptlets for a WebView without document-start scripts, started from `onPageStarted` on the main thread. What the filter knows
 * at once runs at once. While the filter lists are still loading nothing waits here: the question is asked again on [background],
 * which may wait, and the answer runs on [main] late, or not at all when the page has gone by then.
 */
internal class LateScriptlets(private val background: (Runnable) -> Unit, private val main: (Runnable) -> Unit) {
    /** [now] answers null while the lists load; [waited] may block; [stillOn] says whether the page of that address is still the one shown. */
    fun start(url: String, now: (String) -> String?, waited: (String) -> String, stillOn: (String) -> Boolean, run: (String) -> Unit) {
        val known = now(url)
        if (known != null) { if (known.isNotEmpty()) run(known); return }
        background(Runnable {
            val code = try { waited(url) } catch (_: Throwable) { "" }
            if (code.isNotEmpty()) main(Runnable { if (stillOn(url)) run(code) })
        })
    }
}
