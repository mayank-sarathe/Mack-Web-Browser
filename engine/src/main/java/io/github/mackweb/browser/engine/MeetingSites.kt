package io.github.mackweb.browser.engine

import java.net.URI
import java.net.URLDecoder

/** Meeting services that send phones to their native app. They are always asked for as a desktop site, so the meeting opens in the browser. */
object MeetingSites {
    private val DESKTOP_HOSTS = setOf("meet.google.com", "teams.microsoft.com", "teams.live.com", "teams.cloud.microsoft", "web.whatsapp.com", "discord.com")

    private val DESKTOP_DOMAINS = listOf("zoom.us", "webex.com")

    private fun hostOf(url: String): String? = try {
        val u = URI(url.trim().substringBefore('?').substringBefore('#'))
        if (u.scheme.equals("https", true) || u.scheme.equals("http", true)) u.host?.lowercase() else null
    } catch (_: Exception) { null }

    fun needsDesktop(url: String): Boolean {
        val host = hostOf(url) ?: return false
        return host in DESKTOP_HOSTS || DESKTOP_DOMAINS.any { host == it || host.endsWith(".$it") } // Zoom and Webex hand out their own hosts
    }

    /** Google's retired "open in the Meet app" hop (meet.app.goo.gl/?link=...): the meeting it wraps, or [url] unchanged. */
    fun unwrap(url: String): String {
        if (hostOf(url) != "meet.app.goo.gl") return url
        val raw = url.substringAfter('?', "").split('&').firstOrNull { it.startsWith("link=") }?.substring(5) ?: return url
        val link = try { URLDecoder.decode(raw, "UTF-8") } catch (_: Exception) { return url }
        return if (link.startsWith("https://") && hostOf(link) == "meet.google.com") link else url
    }
}
