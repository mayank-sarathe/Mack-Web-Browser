package io.github.mackweb.browser.engine

/**
 * Which layers of a stack a screen reader must not read. A layer that takes over the whole area (the tab grid, a full-screen panel)
 * leaves the ones under it on screen for Android, which would read the page through it.
 */
object OverlayCover {
    /** [takesOver] lists the layers bottom to top. The result is how many layers, from the bottom, are covered. */
    fun coveredBelow(takesOver: List<Boolean>): Int = maxOf(0, takesOver.lastIndexOf(true))
}
