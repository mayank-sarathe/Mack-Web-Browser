package io.github.mackweb.browser.engine

/** One meeting service shown as a tile on both Start Pages. [icon] is the bundled brand icon id (BrandIcons). */
data class MeetingService(val id: String, val name: String, val url: String, val sub: String)

/** Result of checking what the user typed into "Join with a link". */
sealed class JoinLink {
    data class Valid(val url: String) : JoinLink()
    data class Invalid(val hint: String) : JoinLink()
}

/** What the Start Page search box holds: a search, any web address, or a link to one of the seven meeting services. */
enum class InputKind { SEARCH, LINK, MEETING }

/** The seven official meeting services and the validation of a pasted meeting link. Pure, unit-tested. */
object MeetingServices {
    val ALL = listOf(
        MeetingService("meet", "Google Meet", "https://meet.google.com/new", "New meeting"),
        MeetingService("teams", "Teams", "https://teams.microsoft.com/", "teams.microsoft.com"),
        MeetingService("zoom", "Zoom", "https://zoom.us/join", "Join a meeting"),
        MeetingService("discord", "Discord", "https://discord.com/app", "discord.com"),
        MeetingService("zoho", "Zoho Meeting", "https://meeting.zoho.in/", "meeting.zoho.in"),
        MeetingService("webex", "Webex", "https://web.webex.com/", "web.webex.com"),
        MeetingService("jitsi", "Jitsi Meet", "https://meet.jit.si/", "meet.jit.si"),
    )

    const val HINT = "Paste an https:// meeting link"

    /**
     * Accepts an http(s) link, or a bare address such as `meet.google.com/abc-defg-hij` (https is added). Anything else (other schemes,
     * spaces, plain words, empty text) is invalid with a short hint for the page to show.
     */
    fun parseJoinLink(input: String): JoinLink {
        val t = input.trim()
        if (t.isEmpty()) return JoinLink.Invalid("Paste a meeting link first")
        if (t.any { it.isWhitespace() }) return JoinLink.Invalid("A link has no spaces")
        val scheme = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):").find(t)?.groupValues?.get(1)?.lowercase()
        val full = when {
            scheme == "http" || scheme == "https" -> t
            // `meet.example.com:8443/r` is a host with a port; any other `word:` (javascript:, mailto:, file:, intent:) is not a meeting link
            scheme != null -> if (scheme.contains('.') && t.getOrNull(scheme.length + 1)?.isDigit() == true) "https://$t" else return JoinLink.Invalid(HINT)
            else -> "https://$t"
        }
        val host = Regex("^https?://([^/?#]+)", RegexOption.IGNORE_CASE).find(full)?.groupValues?.get(1)?.substringAfterLast('@')?.substringBefore(':')?.lowercase()
            ?: return JoinLink.Invalid(HINT)
        val ok = host.contains('.') && !host.startsWith('.') && !host.endsWith('.') && host.all { it.isLetterOrDigit() || it == '.' || it == '-' }
        return if (ok) JoinLink.Valid(full) else JoinLink.Invalid(HINT)
    }

    /** Hosts (and their subdomains) of the seven services. The Start Pages read this very list (`meetHosts` in the page payload), so a link typed into the search box is recognised the same everywhere. */
    val HOSTS = listOf(
        "meet.google.com", "teams.microsoft.com", "teams.live.com", "zoom.us", "discord.gg", "discord.com",
        "meeting.zoho.in", "meeting.zoho.com", "meeting.zoho.eu", "webex.com", "meet.jit.si",
    )

    private val SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    private val HOST_WITH_PORT = Regex("^[^/?#:]+\\.[^/?#:]*:\\d")
    private val LOCAL = Regex("^localhost(:\\d{1,5})?([/?#]\\S*)?$", RegexOption.IGNORE_CASE)
    private val HOST = Regex("^([a-z0-9-]+\\.)+[a-z]{2,}$")

    /**
     * Decides what the search box's trailing button should say. Mirrors `UrlPolicy.resolveInput`: only text that really becomes a web address is a LINK
     * (spaces, plain words and other schemes such as javascript: or mailto: stay a SEARCH), and a LINK whose host is one of [HOSTS] is a MEETING.
     */
    fun classify(input: String): InputKind {
        val t = input.trim()
        if (t.isEmpty() || t.any { it.isWhitespace() }) return InputKind.SEARCH
        if (LOCAL.matches(t)) return InputKind.LINK
        val hasHttp = Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(t)
        if (!hasHttp && SCHEME.containsMatchIn(t) && !HOST_WITH_PORT.containsMatchIn(t)) return InputKind.SEARCH
        val authority = t.replace(Regex("^https?://", RegexOption.IGNORE_CASE), "").substringBefore('/').substringBefore('?').substringBefore('#')
        val host = authority.substringAfterLast('@').replace(Regex(":\\d{1,5}$"), "").lowercase()
        if (host == "localhost") return InputKind.LINK
        if (!HOST.matches(host)) return InputKind.SEARCH
        return if (HOSTS.any { host == it || host.endsWith(".$it") }) InputKind.MEETING else InputKind.LINK
    }
}
