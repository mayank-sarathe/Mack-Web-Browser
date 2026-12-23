package io.github.mackdex.browser.engine

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** What the connection-security icon before the address shows. Pure: derived from the tab's URL and whether the page failed. */
enum class ConnectionSecurity(val title: String) {
    SECURE("Secure connection (HTTPS)"), NOT_SECURE("Not secure (HTTP)"), CERT_ERROR("Certificate error or page failed to load"),
    CERT_BYPASSED("Certificate error ignored for this site (not safe)"), INTERNAL("Internal MackDex page"), NEUTRAL("Local or generated page"), NONE("");

    companion object {
        fun classify(url: String, isErrorPage: Boolean, issue: SecurityIssue? = null): ConnectionSecurity {
            val u = url.trim().lowercase()
            return when {
                issue != null && issue.bypassed && !u.startsWith("mackdex://") -> CERT_BYPASSED
                issue != null && !u.startsWith("mackdex://") -> CERT_ERROR
                u.isEmpty() || u == UrlPolicy.BLANK -> NONE
                u.startsWith("mackdex://") -> INTERNAL
                isErrorPage -> CERT_ERROR
                u.startsWith("https://") -> SECURE
                u.startsWith("http://") -> NOT_SECURE
                else -> NEUTRAL // data:, blob:, file:, about:
            }
        }
    }
}

/** Which logo the engine slot uses: the built-in brand mark by id, or a monogram for a custom engine. */
sealed class EngineIconKey {
    data class BuiltIn(val id: String) : EngineIconKey()
    data class Monogram(val letter: String) : EngineIconKey()
    companion object {
        fun of(e: SearchEngine): EngineIconKey = if (e.builtIn) BuiltIn(e.id) else Monogram(e.name.trim().take(1).uppercase().ifEmpty { "?" })
    }
}

/** Rules of the phone bottom bar that do not need a view. */
object NavBarPolicy {
    /** Hidden while the keyboard is up (it would float mid-screen) and while the tab grid has its own bottom bar. */
    fun visible(imeVisible: Boolean, tabGridOpen: Boolean) = !imeVisible && !tabGridOpen

    /** What [state] decides: whether the bar is shown at all, and whether a stale scroll-hide offset must be cleared. */
    data class State(val visible: Boolean, val resetScroll: Boolean)

    /**
     * The single rule for the phone bottom bar. Shown in the Split touch layout whenever no keyboard, tab grid or full-screen content owns the
     * screen; hidden otherwise. On a page that must always have its bars (Start Page, `mackdex://`, error page) any scroll-hide left over from the
     * previous page is cleared, so the bar can never stay stranded off screen.
     */
    fun state(split: Boolean, touchChrome: Boolean, imeVisible: Boolean, tabGridOpen: Boolean, fullscreen: Boolean, pinnedPage: Boolean): State {
        val show = split && touchChrome && !fullscreen && visible(imeVisible, tabGridOpen)
        return State(show, show && pinnedPage)
    }
    /** Flat matte palette of the phone bottom bar: one ink for all five icons, a hairline on top, no accent colour. */
    fun surface(dark: Boolean) = if (dark) 0xFF121316.toInt() else 0xFFF6F7F9.toInt()
    fun ink(dark: Boolean) = if (dark) 0xFFECEEF2.toInt() else 0xFF1F2124.toInt()
    fun hairline(dark: Boolean) = if (dark) 0xFF2C2E33.toInt() else 0xFFDADCE0.toInt()
    /** The Bookmarks outline is hollow; it is filled with the ink only while the page is bookmarked. */
    fun bookmarkFilled(bookmarked: Boolean) = bookmarked
    /** The bar is the phone chrome: it belongs to portrait phones and portrait tablets (any width below the desktop layout). */
    /** Left/right padding the nav bar itself adds. [BrowserView]'s host already pads past a side 3-button rail or cutout, so adding it again shifts the icons away from the rail. */
    fun horizontalPad(inset: Int, parentPads: Boolean) = if (parentPads) 0 else inset.coerceAtLeast(0)
    fun belongsToWidth(widthDp: Float) = widthDp < 1024f
    /** The ribbon is crisp when the page is bookmarked and toned down when it is not. */
    fun ribbonAlpha(bookmarked: Boolean) = if (bookmarked) 1f else 0.55f

    fun luminance(argb: Int): Double {
        fun ch(v: Int): Double { val c = v / 255.0; return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * ch((argb shr 16) and 0xFF) + 0.7152 * ch((argb shr 8) and 0xFF) + 0.0722 * ch(argb and 0xFF)
    }
    fun contrast(a: Int, b: Int): Double { val x = luminance(a); val y = luminance(b); return (max(x, y) + 0.05) / (min(x, y) + 0.05) }

    /**
     * The ribbon colour: the theme accent when it is a readable blue-ish colour on the bar, otherwise a fixed blue (Dark: periwinkle,
     * Light: a deep blue). A grey or low-contrast palette accent never reaches the bar.
     */
    fun ribbonColor(accent: Int, dark: Boolean): Int {
        val fallback = if (dark) 0xFF9DB7F9.toInt() else 0xFF2F5FD0.toInt()
        val bg = if (dark) 0xFF202226.toInt() else 0xFFF6F7F9.toInt()
        val r = (accent shr 16) and 0xFF; val g = (accent shr 8) and 0xFF; val b = accent and 0xFF
        val sat = (max(r, max(g, b)) - min(r, min(g, b))) / 255.0
        val bluish = b >= r && b >= g - 20
        return if (sat >= 0.35 && bluish && contrast(accent or 0xFF000000.toInt(), bg) >= 3.0) accent or 0xFF000000.toInt() else fallback
    }
}

/** Keeps the phone bottom bar clear of the MackDex desktop dock, which floats over the bottom edge and is not reported as a window inset. */
enum class DockClearance(val label: String) {
    AUTO("Automatic"), OFF("Off"), ON("Above dock");
    /** Extra bottom space in dp: the dock's height when it is (or is assumed to be) there, 0 otherwise. Only the phone chrome uses it. */
    fun dp(fromMackDex: Boolean, touchChrome: Boolean, mackdexInstalled: Boolean = false, msSinceMackDexLaunch: Long = Long.MAX_VALUE): Int =
        if (touchChrome && (this == ON || (this == AUTO && (fromMackDex || recentMackDex(mackdexInstalled, msSinceMackDexLaunch))))) DOCK_DP else 0
    companion object {
        const val DOCK_DP = 46
        /** MackDex's dock may still be on screen after a launch that carried no marker, or when we come back from Recents: installed AND launched from within a day. */
        const val RECENT_WINDOW_MS = 24L * 60 * 60 * 1000
        fun recentMackDex(installed: Boolean, msSinceLaunch: Long) = installed && msSinceLaunch in 0..RECENT_WINDOW_MS
        fun parse(s: String?) = entries.firstOrNull { it.name == s } ?: AUTO
    }
}
