package io.github.mackweb.browser.engine

/** When a download must be confirmed by the user, as plain rules. */
object DownloadConsent {
    /** A second download from the same site in the same tab, this soon after one that started unasked, is asked about. */
    const val REPEAT_MS = 60_000L

    /**
     * [askWhere] is the "Ask where to save files" setting. With it off a download still asks when its tab is not on screen, or when
     * the same site in that tab already started one without asking moments ago ([lastAutomatic], null when it did not), or when
     * nothing the user did asked for it ([used] false: no recent touch, key or navigation of their own).
     */
    fun mustAsk(askWhere: Boolean, inFront: Boolean, lastAutomatic: Long?, now: Long, used: Boolean = true): Boolean =
        askWhere || !inFront || !used || (lastAutomatic != null && now - lastAutomatic < REPEAT_MS)
}

/** Which files in the partial-downloads folder belong to no download any more. */
object DownloadLeftovers {
    /** `<id>.part` (the bytes), `<id>.seg` (the segment map, with the address), its temporary copy, and `<id>.done` (complete, not yet saved). */
    private val mine = Regex("(\\d+)\\.(part|seg|seg\\.tmp|done)")

    /** The names in [files] whose download id is not in [known]. Anything that is not a download's file is left alone. */
    fun orphans(files: List<String>, known: Set<Long>): List<String> =
        files.filter { name -> mine.matchEntire(name)?.groupValues?.get(1)?.toLongOrNull()?.let { it !in known } == true }
}
