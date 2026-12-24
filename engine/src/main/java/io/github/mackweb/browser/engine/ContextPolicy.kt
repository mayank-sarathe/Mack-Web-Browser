package io.github.mackweb.browser.engine

/** Decides who owns right-click and long-press: on map pages the page does, so its own pin drop and coordinate menu open. */
object ContextPolicy {
    fun passesThrough(url: String?): Boolean = url != null && MapPages.isMapUrl(url)
}
