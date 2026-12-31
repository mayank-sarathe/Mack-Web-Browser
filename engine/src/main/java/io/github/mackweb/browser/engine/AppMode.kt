package io.github.mackweb.browser.engine

/** What the browser's own bars do on a video or meeting site in the phone layout (Settings, Appearance & Layout). */
enum class AppBars {
    /** They slide away while a video plays or a call runs; a handle, a scroll up or Back brings them back. */
    AUTO,
    /** They stay, and do not even slide away on a scroll. */
    VISIBLE,
    /** They are away as soon as the page is open; only the handle is left. */
    HIDDEN;

    companion object {
        fun parse(name: String?) = entries.firstOrNull { it.name == name } ?: HIDDEN
    }
}

/** App mode: which sites get it, and when the bars are wanted off the screen. Decided from facts only. */
object AppModePolicy {
    /** How long bars the user asked for stay before they may slide away again. */
    const val REVEAL_MS = 8_000L
    /** How long after the sound stops the bars stay away, to get over buffering and the gap between two videos. */
    const val IDLE_MS = 6_000L

    private val DOMAINS = listOf("youtube.com", "youtubekids.com", "dailymotion.com", "vimeo.com", "twitch.tv", "netflix.com", "primevideo.com", "hotstar.com",
        "zoom.us", "webex.com")
    /** Under those domains, but not places to watch: music playing is no reason to lose the bars there. */
    private val NOT_VIDEO = setOf("music.youtube.com", "studio.youtube.com")
    private val HOSTS = setOf("meet.google.com", "teams.microsoft.com", "teams.live.com", "teams.cloud.microsoft", "teams.microsoft.us",
        "gcc.teams.microsoft.com", "gov.teams.microsoft.us", "dod.teams.microsoft.us", "meet.jit.si")

    /** An https page of a video or meeting site. A sign-in page is on another host, so it keeps the usual bars. */
    fun isAppSite(url: String): Boolean {
        val uri = runCatching { java.net.URI(url.substringBefore('?').substringBefore('#')) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", true)) return false
        val host = uri.host?.lowercase() ?: return false
        return host in HOSTS || host !in NOT_VIDEO && DOMAINS.any { host == it || host.endsWith(".$it") }
    }

    private val MEETING_DOMAINS = listOf("zoom.us", "webex.com")

    fun isMeetingSite(url: String): Boolean = isAppSite(url) && runCatching { java.net.URI(url.substringBefore('?').substringBefore('#')).host.lowercase() }
        .getOrNull()?.let { host -> host in HOSTS || MEETING_DOMAINS.any { host == it || host.endsWith(".$it") } } == true

    /** A page with a player or a call on it, where a finger moving down is meant for the player, not for reloading the page. */
    fun isPlayerPage(url: String): Boolean {
        if (!isAppSite(url)) return false
        val uri = runCatching { java.net.URI(url.substringBefore('?').substringBefore('#')) }.getOrNull() ?: return false
        return uri.host.lowercase() in HOSTS || PLAYER_PATHS.any { uri.path.orEmpty().startsWith(it) }
    }

    private val PLAYER_PATHS = listOf("/watch", "/shorts", "/live", "/video/", "/embed/")

    /** Whether a drag on this page can mean "show me the bars": in Shorts it means the next or previous video. */
    fun dragReveals(url: String) = !url.substringBefore('?').contains("/shorts")

    /** [active]: the page is playing sound or is in a call. [revealUntil]: until when the user asked to see the bars. */
    fun wantsAway(mode: AppBars, active: Boolean, now: Long, revealUntil: Long): Boolean =
        now >= revealUntil && (mode == AppBars.HIDDEN || (mode == AppBars.AUTO && active))
}
