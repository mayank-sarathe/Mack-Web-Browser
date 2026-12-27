package io.github.mackweb.browser.userscripts

import java.net.IDN

/** The parts of an http or https address that patterns are checked against. User name, password and fragment are left out. */
internal class PageUrl(val scheme: String, val host: String, val port: Int, val path: String, val withoutUserInfo: String) {
    companion object {
        private val SHAPE = Regex("^(https?)://([^/?#]*)([^#]*)(#.*)?$", RegexOption.IGNORE_CASE)

        fun parse(url: String): PageUrl? {
            val m = SHAPE.matchEntire(url) ?: return null
            val scheme = m.groupValues[1].lowercase()
            val authority = m.groupValues[2].substringAfterLast('@')
            val colon = authority.lastIndexOf(':').takeIf { it > authority.lastIndexOf(']') } ?: -1
            val host = (if (colon < 0) authority else authority.substring(0, colon)).lowercase().removeSuffix(".")
            if (host.isEmpty()) return null
            val port = (if (colon < 0) null else authority.substring(colon + 1).toIntOrNull()) ?: if (scheme == "http") 80 else 443
            val rest = m.groupValues[3]
            val path = if (rest.startsWith("/")) rest else "/$rest"
            return PageUrl(scheme, host, port, path, "${m.groupValues[1]}://$authority$rest${m.groupValues[4]}")
        }
    }
}

/**
 * A WebExtension match pattern, the syntax of `@match`: `<scheme>://<host><path>` or `<all_urls>`. The scheme is `http`, `https` or
 * `*` (either). The host is `*`, an exact name, or `*.name` (that name and its subdomains); a `*` anywhere else in it is invalid, so a
 * wildcard can never reach past the host. The path starts with `/`, `*` in it matches anything, and it is compared with the query.
 */
class MatchPattern private constructor(private val scheme: String, private val host: String, private val port: Int?, private val path: Regex) {
    fun matches(url: String): Boolean {
        val u = PageUrl.parse(url) ?: return false
        if (scheme != "*" && scheme != u.scheme) return false
        if (port != null && port != u.port) return false
        val hostFits = when {
            host == "*" -> true
            host.startsWith("*.") -> u.host == host.substring(2) || u.host.endsWith(host.substring(1))
            else -> u.host == host
        }
        return hostFits && path.matches(u.path)
    }

    companion object {
        const val ALL_URLS = "<all_urls>"
        private val SHAPE = Regex("^(\\*|https?)://([^/?#]+)(/[^#]*)$", RegexOption.IGNORE_CASE)
        private val HOST = Regex("^(\\*|(\\*\\.)?[\\p{L}\\p{M}\\p{N}_-]+(\\.[\\p{L}\\p{M}\\p{N}_-]+)*\\.?|\\[[0-9A-Fa-f:.]+])$")

        /** Null when [pattern] is not a valid match pattern. */
        fun parse(pattern: String): MatchPattern? {
            if (pattern == ALL_URLS) return MatchPattern("*", "*", null, Regex(".*"))
            val m = SHAPE.matchEntire(pattern) ?: return null
            val authority = m.groupValues[2]
            val colon = authority.lastIndexOf(':').takeIf { it > authority.lastIndexOf(']') } ?: -1
            var host = if (colon < 0) authority else authority.substring(0, colon)
            val portText = if (colon < 0) "*" else authority.substring(colon + 1)
            val port = if (portText == "*") null else portText.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            if (!HOST.matches(host)) return null
            if (host != "*" && !host.startsWith("[")) {
                val wild = host.startsWith("*.")
                val name = try { IDN.toASCII(host.removePrefix("*.").removeSuffix("."), IDN.ALLOW_UNASSIGNED) } catch (_: IllegalArgumentException) { return null }
                host = if (wild) "*.$name" else name
            }
            val path = Regex(m.groupValues[3].split('*').joinToString(".*") { Regex.escape(it) }, RegexOption.DOT_MATCHES_ALL)
            return MatchPattern(m.groupValues[1].lowercase(), host.lowercase(), port, path)
        }
    }
}

/**
 * The older `@include` / `@exclude` syntax: a glob over the whole address, or a regular expression written as `/…/`.
 * In an include, a `*` in the scheme or host part stays there: `https://`*`.example.com/`*` does not match
 * `https://evil.com/x.example.com/`. An exclude keeps the wide meaning, so it can only take more pages away.
 */
internal object UrlGlob {
    private val SCHEME = Regex("^[A-Za-z*]+://")

    fun matches(glob: String, url: String, confineHost: Boolean): Boolean {
        val target = PageUrl.parse(url)?.withoutUserInfo ?: return false
        if (glob.length > 2 && glob.startsWith("/") && glob.endsWith("/")) {
            return try { Regex(glob.substring(1, glob.length - 1), RegexOption.IGNORE_CASE).containsMatchIn(target) } catch (_: IllegalArgumentException) { false }
        }
        return Regex(toRegex(glob, confineHost), setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).matches(target)
    }

    private fun toRegex(glob: String, confineHost: Boolean): String {
        val scheme = if (confineHost) SCHEME.find(glob)?.value else null
        val hostStart = scheme?.length ?: 0
        val slash = if (scheme != null) glob.indexOf('/', hostStart) else -1
        val hostEnd = if (scheme == null) 0 else if (slash < 0) glob.length else slash
        val out = StringBuilder()
        var from = 0
        for (i in glob.indices) {
            if (glob[i] != '*') continue
            out.append(Regex.escape(glob.substring(from, i))); from = i + 1
            out.append(when {
                i < hostStart -> "[a-z]*"
                // With no path written, a closing `*` stands for the rest of the address.
                i < hostEnd && !(slash < 0 && i == glob.lastIndex) -> "[^/?#]*"
                else -> ".*"
            })
        }
        return out.append(Regex.escape(glob.substring(from))).toString()
    }
}
