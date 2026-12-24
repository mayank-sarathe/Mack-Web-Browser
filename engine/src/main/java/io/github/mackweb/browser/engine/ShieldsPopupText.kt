package io.github.mackweb.browser.engine

/** Pure wording and formatting for the toolbar Shields badge and the Shields popup card. Unit-tested; no Android types. */
object ShieldsPopupText {
    /** The popup opens with Advanced options folded away. */
    const val ADVANCED_DEFAULT_EXPANDED = false
    const val FOOTER_UP = "If this site seems broken, try Shields down."
    const val FOOTER_DOWN = "This may reduce Mack's privacy protections."
    const val OFF_NOTE = "Shields are off for this site"

    /** The toolbar badge text: null (hidden) at 0 or while Shields are off for the site, "99+" above 99. */
    fun badge(blocked: Int, shieldsOff: Boolean): String? = when {
        shieldsOff || blocked <= 0 -> null
        blocked > 99 -> "99+"
        else -> blocked.toString()
    }

    /** Split into the bold count and the rest of the sentence: "3" + "trackers, ads, and more blocked". */
    fun blockedParts(blocked: Int): Pair<String, String> {
        val n = blocked.coerceAtLeast(0)
        return n.toString() to (if (n == 1) "tracker, ad, or more blocked" else "trackers, ads, and more blocked")
    }

    fun blockedText(blocked: Int): String = blockedParts(blocked).let { "${it.first} ${it.second}" }

    /** The status words before the bold one: "Shields <up> for this site". */
    fun statusParts(up: Boolean): Triple<String, String, String> = Triple("Shields ", if (up) "up" else "down", " for this site")

    fun statusLabel(up: Boolean): String = statusParts(up).let { it.first + it.second + it.third }

    fun footer(up: Boolean): String = if (up) FOOTER_UP else FOOTER_DOWN
}
