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

/** The "Downloading file..." pill. */
object DownloadBannerText {
    fun title(name: String?) = if (name.isNullOrBlank()) "Downloading file\u2026" else "Downloading $name"
    fun subtitle(notificationsAllowed: Boolean) = if (notificationsAllowed) "See notification for download status" else "See Downloads for status"
    /** Where the Details button goes. */
    val detailsUrl: String get() = InternalPage.DOWNLOADS.url
    const val AUTO_DISMISS_MS = 4500L
}

/** Vertical order of the floating pills under the address bar: they stack and never overlap. */
object BannerStack {
    /** Top offset in dp of the pill at [index] (0 is the highest). */
    fun offsetDp(index: Int, heightDp: Int = 56, gapDp: Int = 8, startDp: Int = 8) = startDp + index * (heightDp + gapDp)
}
