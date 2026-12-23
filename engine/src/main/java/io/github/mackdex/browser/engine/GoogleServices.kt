package io.github.mackdex.browser.engine

/** One tile of the profile card's Google grid. [id] keys the bundled icon; [color] is the brand colour the icon sits on (ARGB). */
data class GoogleService(val id: String, val label: String, val url: String, val color: Int)

/** The services the profile card links to, in grid order (four per row). Every link is HTTPS and opens as a normal page. */
object GoogleServices {
    val all: List<GoogleService> = listOf(
        GoogleService("account", "Account", "https://myaccount.google.com/", 0xFF4285F4.toInt()),
        GoogleService("search", "Search", "https://www.google.com/", 0xFF4285F4.toInt()),
        GoogleService("youtube", "YouTube", "https://www.youtube.com/", 0xFFFF0000.toInt()),
        GoogleService("maps", "Maps", "https://maps.google.com/", 0xFF34A853.toInt()),
        GoogleService("play", "Play", "https://play.google.com/", 0xFF01875F.toInt()),
        GoogleService("news", "News", "https://news.google.com/", 0xFF1A73E8.toInt()),
        GoogleService("gmail", "Gmail", "https://mail.google.com/", 0xFFEA4335.toInt()),
        GoogleService("meet", "Meet", "https://meet.google.com/", 0xFF00897B.toInt()),
        GoogleService("chat", "Chat", "https://chat.google.com/", 0xFF1EA362.toInt()),
        GoogleService("drive", "Drive", "https://drive.google.com/", 0xFFF9AB00.toInt()),
        GoogleService("gemini", "Gemini", "https://gemini.google.com/", 0xFF7B61FF.toInt()),
        GoogleService("calendar", "Calendar", "https://calendar.google.com/", 0xFF1967D2.toInt()),
        GoogleService("photos", "Photos", "https://photos.google.com/", 0xFFE8710A.toInt()),
        GoogleService("translate", "Translate", "https://translate.google.com/", 0xFF4285F4.toInt()),
    )
    const val COLUMNS = 4
}

/** Sizes the profile card to its content, clamped to the room the screen really has (taller content scrolls, shorter does not). */
object ProfileCardSizing {
    /** The card is as wide as [maxWidthPx] allows but never wider than 94 % of the window, so a 360 dp phone keeps a margin. */
    fun width(hostWidthPx: Int, maxWidthPx: Int) = minOf(maxWidthPx, (hostWidthPx * 0.94f).toInt())

    /**
     * Room for the card: below the avatar when it is in the top half (minus [belowReservePx] for the dock and system bars),
     * above it when it is in the bottom bar. Never less than [floorPx], so a very short window still gets a usable card.
     */
    fun maxHeight(visTop: Int, visBottom: Int, anchorTop: Int, anchorBottom: Int, anchorOnTop: Boolean, touch: Boolean, aboveMarginPx: Int, belowReservePx: Int, floorPx: Int): Int {
        val room = if (touch && !anchorOnTop) anchorTop - visTop - aboveMarginPx else visBottom - anchorBottom - belowReservePx
        return room.coerceAtLeast(floorPx)
    }

    /** fit-content: the content height, clamped to the room. */
    fun height(contentPx: Int, maxPx: Int) = minOf(contentPx, maxPx)

    /** True when the content does not fit and the card has to scroll. */
    fun scrolls(contentPx: Int, maxPx: Int) = contentPx > maxPx
}
