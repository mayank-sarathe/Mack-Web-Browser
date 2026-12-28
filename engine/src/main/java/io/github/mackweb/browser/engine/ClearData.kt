package io.github.mackweb.browser.engine

/** How far back "Clear browsing data" reaches. [windowMs] null is all time. */
enum class ClearRange(val label: String, val phrase: String, val windowMs: Long?) {
    HOUR("Last hour", "from the last hour", HistoryLogic.HOUR),
    DAY("Last 24 hours", "from the last 24 hours", 24 * HistoryLogic.HOUR),
    WEEK("Last 7 days", "from the last 7 days", 7 * 24 * HistoryLogic.HOUR),
    FOUR_WEEKS("Last 4 weeks", "from the last 4 weeks", 28 * 24 * HistoryLogic.HOUR),
    ALL("All time", "from all time", null),
}

/** What the user ticked. The range applies to history and the download list; cookies, site data and cache are always all time. */
data class ClearSelection(
    val range: ClearRange = ClearRange.ALL, val history: Boolean = true, val siteData: Boolean = true, val downloads: Boolean = false,
) {
    val any get() = history || siteData || downloads
    /** The record of what Shields blocked has no times to choose by, so it goes only with all of history. */
    val shieldsRecord get() = history && range == ClearRange.ALL
}

/** The words of the "Clear browsing data" screen: whose data goes, and what exactly. */
object ClearDataText {
    /** [sharedSiteData]: this WebView cannot keep profiles apart, so cookies and site data are one store for all of them. */
    fun scope(profileName: String, guest: Boolean, sharedSiteData: Boolean): String {
        val who = if (guest) "Only this Guest session is cleared." else "Only the current profile, \u201C$profileName\u201D, is cleared."
        return if (!sharedSiteData) who
        else "$who Exception: this Android System WebView shares cookies and site data between profiles, so those are cleared for all of them."
    }

    fun summary(s: ClearSelection): String {
        if (!s.any) return "Choose what to delete."
        val parts = listOfNotNull(
            "history and recently closed tabs ${s.range.phrase}".takeIf { s.history },
            "cookies, site data and cache from all time".takeIf { s.siteData },
            "finished entries in the download list ${s.range.phrase}".takeIf { s.downloads },
        )
        return "Deletes " + parts.joinToString("; ") + "." +
            (if (s.shieldsRecord) " The record of what Shields blocked, shared by all profiles, is deleted too." else "") +
            (if (s.siteData) " You will be signed out of sites." else "") +
            " Bookmarks and downloaded files are kept."
    }
}
