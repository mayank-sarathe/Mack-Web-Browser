package io.github.mackweb.browser.engine

import java.util.Collections

enum class SslKind { CERT, PROTOCOL }

/**
 * A TLS problem with the page a tab is showing. [bypassed] is true only after the user chose "Proceed anyway" for this host in this session.
 * [httpUrl] is the plain-HTTP twin of the address, offered as an explicit, separate choice for protocol failures.
 */
data class SecurityIssue(val kind: SslKind, val host: String, val code: String, val reason: String, val failingUrl: String, val bypassed: Boolean = false) {
    val httpUrl: String? get() = SslPolicy.httpFallback(failingUrl)
}

/** Pure rules for TLS failures. The WebView client only translates its callbacks into these calls. */
object SslPolicy {
    /** `android.net.http.SslError.getPrimaryError()` values: NOTYETVALID 0, EXPIRED 1, IDMISMATCH 2, UNTRUSTED 3, DATE_INVALID 4, INVALID 5. */
    fun certIssue(primaryError: Int): Pair<String, String> = when (primaryError) {
        0 -> "ERR_CERT_DATE_INVALID" to "The certificate is not valid yet."
        1 -> "ERR_CERT_DATE_INVALID" to "The certificate has expired."
        2 -> "ERR_CERT_COMMON_NAME_INVALID" to "The certificate is for a different website name."
        3 -> "ERR_CERT_AUTHORITY_INVALID" to "The certificate was not issued by a trusted authority (it may be self-signed)."
        4 -> "ERR_CERT_DATE_INVALID" to "The certificate has expired or is not valid yet (if every site says this, check the date on this device)."
        else -> "ERR_CERT_INVALID" to "The certificate is not valid."
    }

    /**
     * Android System WebView never calls its SSL-error callback for an unsupported TLS version or cipher: the handshake fails and the
     * page load reports a generic error. [errorCode] -11 is `ERROR_FAILED_SSL_HANDSHAKE`; [description] carries the net error name.
     */
    fun isProtocolError(errorCode: Int, description: String?): Boolean {
        val d = description.orEmpty().uppercase()
        return d.contains("ERR_SSL_VERSION_OR_CIPHER_MISMATCH") || d.contains("ERR_SSL_PROTOCOL_ERROR") || d.contains("SSL_PROTOCOL_ERROR") ||
            d.contains("ERR_SSL_OBSOLETE") || errorCode == -11
    }

    fun protocolIssue(url: String, description: String?): SecurityIssue {
        val code = Regex("ERR_[A-Z0-9_]+").find(description.orEmpty().uppercase())?.value ?: "ERR_SSL_PROTOCOL_ERROR"
        // ERR_SSL_PROTOCOL_ERROR is mostly a server with no HTTPS at all (it answers in plain HTTP), not an old protocol.
        val why = if (code == "ERR_SSL_PROTOCOL_ERROR") "This site did not answer with a secure (HTTPS) connection. It may not support HTTPS, or its setup is broken."
        else "This site uses an outdated security protocol or cipher that Android System WebView blocks. It cannot be bypassed over HTTPS."
        return SecurityIssue(SslKind.PROTOCOL, hostOf(url), code, why, url)
    }

    fun certIssue(url: String, primaryError: Int): SecurityIssue = certIssue(primaryError).let { (code, why) -> SecurityIssue(SslKind.CERT, hostOf(url), code, why, url) }

    fun hostOf(url: String): String = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://(?:[^/?#@]*@)?([^/?#:]+)").find(url.trim())?.groupValues?.get(1)?.lowercase().orEmpty()

    /** `https://host/path?q` becomes `http://host/path?q`; anything that is not https has no fallback. Never loaded automatically. */
    fun httpFallback(url: String): String? = if (url.startsWith("https://", ignoreCase = true)) "http://" + url.substring(8) else null
}

/**
 * Hosts the user chose to open despite a certificate error. Lives in memory only: it is not saved, so a restart forgets every exception,
 * and one host never covers another (no wildcard, no subdomain match).
 */
class SslExceptionStore {
    private val hosts: MutableSet<String> = Collections.synchronizedSet(HashSet())
    fun allow(host: String) { if (host.isNotBlank()) { hosts += host.lowercase(); revoked.remove(host.lowercase()) } }
    /** Removes the exception. The remembered [issue] makes the next visit to this host (for [REVOKED_TTL_MS]) show the warning again without touching the network, see [revokedIssue]. */
    fun revoke(host: String, issue: SecurityIssue? = null, now: Long = System.currentTimeMillis()) {
        hosts -= host.lowercase()
        if (issue != null) revoked[host.lowercase()] = issue to now
    }

    /**
     * Android WebView keeps the pooled connection that was opened with the exception and reuses it without checking the certificate, so after "Remove exception" the
     * bad site would load again silently and be labelled secure. For a while after the user removes an exception the host is therefore treated as still having its
     * certificate error. Pooled connections are closed after a few minutes idle; a restart clears everything.
     */
    fun revokedIssue(host: String, now: Long = System.currentTimeMillis()): SecurityIssue? {
        val h = host.lowercase(); val e = revoked[h] ?: return null
        if (now - e.second > REVOKED_TTL_MS) { revoked.remove(h); return null }
        return e.first
    }
    private val revoked = java.util.concurrent.ConcurrentHashMap<String, Pair<SecurityIssue, Long>>()
    companion object { const val REVOKED_TTL_MS = 10 * 60 * 1000L }
    fun isAllowed(host: String) = host.lowercase() in hosts
    fun clear() { hosts.clear(); revoked.clear() }
    val size get() = hosts.size
}
