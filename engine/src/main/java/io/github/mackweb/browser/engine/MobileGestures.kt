package io.github.mackweb.browser.engine

/** Which pages may be bookmarked or shared from the phone menu: real web pages only, never Start Page, `mack://`, `about:` or an error page. */
object SheetActions {
    fun canBookmarkOrShare(url: String?, isErrorPage: Boolean) = !isErrorPage && !MapPages.isInternal(url) && UrlPolicy.isNavigable(url.orEmpty())
}

/** Pull-to-refresh belongs to ordinary pages at the very top. Never on maps (a downward pan must not reload), a video or call page, the Start Page or `mack://` pages. */
object PullToRefreshPolicy {
    fun allows(url: String?, atTop: Boolean) = atTop && !MapPages.isInternal(url) && !MapPages.isMapUrl(url) && !AppModePolicy.isPlayerPage(url.orEmpty())
}

/** What a finger drag on the phone address bar means. */
enum class OmniboxGesture { NONE, TAP, PREVIOUS_TAB, NEXT_TAB, OPEN_GRID }

/**
 * Classifies a finished drag on the address bar. [dx]/[dy] are pixels from touch-down to lift-off (screen coordinates, y grows downward),
 * [slop] is the platform touch slop, [vx]/[vy] the release velocity in px/s. A short or slow drag is a tap or nothing, so focusing the bar never misfires.
 * With the bar at the bottom, swiping UP opens the tab grid; with the bar on top, swiping DOWN does.
 */
object OmniboxSwipe {
    const val DISTANCE_SLOPS = 6f
    const val FLING_PX_PER_S = 900f

    /** True once the movement is clearly a drag (not a tap) and mostly in one axis; used to take over the touch from the text field. */
    fun isDrag(dx: Float, dy: Float, slop: Float) = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) > slop * 1.5f

    fun classify(dx: Float, dy: Float, vx: Float, vy: Float, slop: Float, barOnTop: Boolean, barWidth: Float): OmniboxGesture {
        val ax = kotlin.math.abs(dx); val ay = kotlin.math.abs(dy)
        if (ax <= slop && ay <= slop) return OmniboxGesture.TAP
        if (ax >= ay) {
            val far = ax > maxOf(slop * DISTANCE_SLOPS, barWidth * 0.18f)
            val fast = ax > slop * 3 && kotlin.math.abs(vx) > FLING_PX_PER_S
            if (!far && !fast) return OmniboxGesture.NONE
            return if (dx < 0) OmniboxGesture.NEXT_TAB else OmniboxGesture.PREVIOUS_TAB
        }
        val far = ay > slop * DISTANCE_SLOPS
        val fast = ay > slop * 3 && kotlin.math.abs(vy) > FLING_PX_PER_S
        if (!far && !fast) return OmniboxGesture.NONE
        val opens = if (barOnTop) dy > 0 else dy < 0
        return if (opens) OmniboxGesture.OPEN_GRID else OmniboxGesture.NONE
    }
}

/** Decides whether a tab card swiped sideways in the grid closes. Pinned tabs never do: the card springs back. */
object CardSwipe {
    const val DISMISS_FRACTION = 0.38f
    fun shouldClose(dx: Float, cardWidth: Float, pinned: Boolean) = !pinned && cardWidth > 0f && kotlin.math.abs(dx) >= cardWidth * DISMISS_FRACTION
}

/** The three pills at the top of the phone tab grid. */
enum class GridMode(val label: String) { TABS("Tabs"), GROUPS("Groups"), GUEST("Guest") }

/** One rule for "does this page lay out as a single phone column": the Touch chrome, or a window narrower than 600 dp (measured, never assumed). */
object PhoneLayout {
    const val NARROW_DP = 600f
    fun singleColumn(widthDp: Float, touchChrome: Boolean) = touchChrome || widthDp < NARROW_DP
}

/**
 * Navigation state of a single-column list/detail page (phone Settings): the category list first, a category full width after a tap,
 * and Back returns to the list. [back] says whether it consumed the Back press.
 */
class SinglePaneNav {
    var current: String? = null
        private set
    val isList get() = current == null
    fun open(key: String) { current = key }
    fun reset() { current = null }
    fun back(): Boolean { if (current == null) return false; current = null; return true }
    /** The address fragment for the page shown: `profiles` inside a section, null on the list (`mack://settings`). */
    val fragment: String? get() = current?.lowercase()
}
