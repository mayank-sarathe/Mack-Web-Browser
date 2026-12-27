package io.github.mackweb.browser.engine

/** When Mack asks, by itself, to be the default browser: at most once per calendar day. The menu item is always the user's own tap. */
object DefaultBrowserPrompt {
    const val MENU_ITEM = "Set as default browser"
    const val TITLE = "Make Mack your default browser?"
    const val MESSAGE = "Links from other apps will open in Mack. You can also do this any time from the ⋮ menu."
    const val YES = "Set as default"
    const val NO = "Not now"

    /**
     * Days are epoch days of the device's local date; [askedDay] and [guideDay] are null when it never happened.
     * [guidePending]: the setup guide is on screen or was never finished.
     */
    fun shouldAsk(
        today: Long, askedDay: Long?, guideDay: Long?, roleAvailable: Boolean, roleHeld: Boolean,
        guidePending: Boolean, guest: Boolean, launchHasLink: Boolean,
    ): Boolean = roleAvailable && !roleHeld && !guidePending && !guest && !launchHasLink && askedDay != today && guideDay != today
}
