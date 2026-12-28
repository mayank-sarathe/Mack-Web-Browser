package io.github.mackweb.browser.userscripts

import io.github.mackweb.browser.engine.SafeHosts
import java.security.MessageDigest

/** The pure rules about what a userscript may do, and how that is put to the user. */
object ScriptRules {
    const val XHR = "GM_xmlhttpRequest"

    /** The `@grant`s Mack provides. `GM_addStyle`, `GM_info` and `unsafeWindow` change nothing a plain script could not do. */
    val GRANTS = listOf("GM_getValue", "GM_setValue", "GM_deleteValue", "GM_listValues", "GM_setClipboard", "GM_openInTab", XHR)
    private val HARMLESS = setOf("none", "unsafeWindow", "GM_addStyle", "GM_info")

    fun unsupported(meta: UserscriptMetadata): List<String> = meta.grants.filter { it !in GRANTS && it !in HARMLESS }.distinct()

    private val GLOB_SCHEME = Regex("^[A-Za-z*]+://")

    /** The most `@match`, `@include` and `@exclude` lines a script may have, and the longest one: the review screen shows them all. */
    const val MAX_PATTERNS = 1000
    const val MAX_PATTERN_LENGTH = 500

    /** Sign-in and payment pages, which a broad pattern does not reach. */
    fun isProtectedHost(host: String): Boolean = SafeHosts.isSignIn(host) || SafeHosts.isPayment(host)

    /** True for a host part that stands for many unrelated sites: `*`, `*.com`, `*.co.in`. */
    private fun broadHost(host: String): Boolean {
        if (!host.contains('*')) return false
        if (!host.startsWith("*.")) return true
        val rest = host.substring(2)
        return rest.contains('*') || !rest.contains('.') || Regex("^(co|com|net|org|gov|ac|edu)\\.[a-z]{2}$").matches(rest.lowercase())
    }

    fun isBroadMatch(pattern: String): Boolean =
        pattern == MatchPattern.ALL_URLS || broadHost(pattern.substringAfter("://").substringBefore('/').substringBefore(':'))

    fun isBroadInclude(glob: String): Boolean {
        if (glob.length > 2 && glob.startsWith("/") && glob.endsWith("/")) return true
        // Without a scheme in front, a `*` is not held to the host: `*.a.example/*` also fits `https://bank.example/?x.a.example/`.
        if (glob.contains('*') && !GLOB_SCHEME.containsMatchIn(glob)) return true
        return broadHost(glob.substringAfter("://").substringBefore('/').substringBefore(':'))
    }

    /** An `@connect` line as a host that may be approved, or null: no `*`, no `self`, no address, no name of the local network. */
    fun connectHost(line: String): String? {
        val h = line.trim().lowercase().removeSuffix(".")
        return h.takeIf { ScriptNet.publicName(it) }
    }

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Whether [bytes] fit the hash written on an `@require` line (`#sha256=hex` or `#sha256-base64`); true when none is written. */
    fun hashFits(url: String, bytes: ByteArray): Boolean {
        val fragment = url.substringAfter('#', "")
        if (fragment.isEmpty()) return true
        // Every hash on the line must be one that can be checked; md5 and the rest are refused rather than skipped.
        return fragment.split(';', ',').all { part ->
            when {
                part.startsWith("sha256=") -> part.substring(7).equals(sha256(bytes), ignoreCase = true)
                part.startsWith("sha256-") -> part.substring(7) == java.util.Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes))
                else -> false
            }
        }
    }

    /** A script's name, safe inside a string literal or a dialog line. */
    fun label(name: String): String = name.filter { it.isLetterOrDigit() || it in " ._-" }

    private fun clean(text: String, max: Int = MAX_PATTERN_LENGTH): String {
        val c = text.filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }.trim()
        return if (c.length > max) c.take(max) + "…" else c
    }

    /** What [next] can do that [old] could not: sites, powers, hosts, libraries. Empty when an update needs no new review. */
    fun addedPowers(old: Userscript, next: Userscript): List<String> {
        fun excludes(s: Userscript) = s.meta.excludes + s.meta.excludeMatches
        return ((next.matches - old.matches.toSet()).map { "Runs on $it" } +
            (next.includes - old.includes.toSet()).map { "Runs on $it" } +
            (excludes(old) - excludes(next).toSet()).map { "No longer excluded: $it" } +
            (next.grants - old.grants.toSet()).map { "New power: $it" } +
            (next.connects - old.connects.toSet()).map { "Sends to $it" } +
            next.requires.filter { r -> old.requires.none { it.url == r.url && it.sha256 == r.sha256 } }.map { "New or changed library: ${it.url}" }
        ).map { clean(it, MAX_PATTERN_LENGTH + 40) }
    }

    /** One part of the review screen. */
    class Section(val title: String, val lines: List<String>)

    /** Where [s] runs and what it can do, in plain words. */
    fun review(s: Userscript): List<Section> {
        val meta = s.meta
        val where = (s.matches + s.includes).map { clean(it) }.toMutableList()
        if (s.matches.any { isBroadMatch(it) } || s.includes.any { isBroadInclude(it) }) where += "Patterns for any site skip the sign-in and payment sites Mack knows."
        (meta.excludes + meta.excludeMatches).forEach { where += "Not on ${clean(it)}" }
        val can = arrayListOf("Read and change everything on those pages, and send what it reads anywhere the page can.")
        if (s.grants.any { it.endsWith("Value") || it == "GM_listValues" }) can += "Keep its own data on this device."
        if ("GM_setClipboard" in s.grants) can += "Put text on your clipboard (not from private tabs)."
        if ("GM_openInTab" in s.grants) can += "Open tabs."
        if (XHR in s.grants) can += if (s.connects.isEmpty()) "It asks to contact other servers but names none it may use, so it cannot." else
            "Contact these servers and their subdomains, without your cookies: ${s.connects.joinToString(", ")}"
        val out = arrayListOf(Section("Runs on", where), Section("Can", can))
        out += Section("When", listOf(when (meta.runAt) { "document-start" -> "Before the page's own scripts."; "document-end", "document-body" -> "When the page's structure is ready."; else -> "After the page has loaded." }))
        if (s.requires.isNotEmpty()) out += Section("Also runs this code", s.requires.map { "${clean(it.url)} (SHA-256 ${it.sha256.take(12)}…)" })
        unsupported(meta).takeIf { it.isNotEmpty() }?.let { out += Section("Not supported, so it may not work", it.take(40).map { g -> clean(g, 80) }) }
        out += Section("Limit", listOf("Scripts share the page's own JavaScript world. This is weaker than a browser extension: a page can watch or change what a script does there. Add only scripts you trust, on sites you trust."))
        return out
    }
}
