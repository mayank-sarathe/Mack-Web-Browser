package io.github.mackdex.browser.engine

/** When the "Desktop sites requested by default" pill with its switch is shown. */
object DesktopBannerPolicy {
    enum class Reason(val text: String) {
        WORK_MODE("Desktop sites requested by default"),
        DESKTOP_LAYOUT("Desktop sites requested by default"),
        SHARE("Desktop site recommended for screen sharing"),
    }

    /** What needs the desktop site right now, most specific first; null when nothing does. */
    fun reasonFor(sharing: Boolean, fromMackDex: Boolean, desktopChrome: Boolean): Reason? = when {
        sharing -> Reason.SHARE
        fromMackDex -> Reason.WORK_MODE
        desktopChrome -> Reason.DESKTOP_LAYOUT
        else -> null
    }

    /** Shown only when something needs the desktop site, the preference is OFF and the user did not dismiss it this session. */
    fun shouldShow(reason: Reason?, desktopOn: Boolean, dismissed: Boolean) = reason != null && !desktopOn && !dismissed
}

/** Vertical order of the floating pills under the address bar: they stack and never overlap. */
object BannerStack {
    /** Top offset in dp of the pill at [index] (0 is the highest). */
    fun offsetDp(index: Int, heightDp: Int = 56, gapDp: Int = 8, startDp: Int = 8) = startDp + index * (heightDp + gapDp)
}
