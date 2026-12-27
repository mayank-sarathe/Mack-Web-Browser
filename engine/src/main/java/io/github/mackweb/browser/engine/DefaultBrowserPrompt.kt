package io.github.mackweb.browser.engine

/** When Mack asks, by itself, to be the default browser: at most once per calendar day. The menu item is always the user's own tap. */
object DefaultBrowserPrompt {
    const val MENU_ITEM = "Set as default browser"
    const val TITLE = "Make Mack your everyday browser"
    const val MESSAGE = "Set it as default, and links from your other apps open right here."
    const val YES = "Set as default"
    const val NO = "Not now"
    const val READ_MORE = "Read more"
    const val READ_MORE_URL = "https://github.com/mayank-sarathe/Mack-Web-Browser#why-mack"

    /** The reasons on the sheet, each with its icon name. Only what Mack really does (README, "What makes Mack different"). */
    val REASONS = listOf(
        "monitor" to "Share your screen in web meetings, with no meeting app",
        "shield" to "Built-in ad and tracker blocking",
        "download" to "Turbo downloads over parallel connections",
        "split" to "Desktop-style tabs, plus split view on big screens",
    )

    /**
     * Days are epoch days of the device's local date; [askedDay] and [guideDay] are null when it never happened.
     * [guidePending]: the setup guide is on screen or was never finished.
     */
    fun shouldAsk(
        today: Long, askedDay: Long?, guideDay: Long?, roleAvailable: Boolean, roleHeld: Boolean,
        guidePending: Boolean, guest: Boolean, launchHasLink: Boolean,
    ): Boolean = roleAvailable && !roleHeld && !guidePending && !guest && !launchHasLink && askedDay != today && guideDay != today
}
