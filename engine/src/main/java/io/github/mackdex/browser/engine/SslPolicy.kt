package io.github.mackdex.browser.engine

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
        4 -> "ERR_CERT_DATE_INVALID" to "The device date makes the certificate look invalid."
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
        return SecurityIssue(SslKind.PROTOCOL, hostOf(url), code,
            "This site uses an outdated security protocol or cipher that Android System WebView blocks. It cannot be bypassed over HTTPS.", url)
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
    fun allow(host: String) { if (host.isNotBlank()) hosts += host.lowercase() }
    fun revoke(host: String) { hosts -= host.lowercase() }
    fun isAllowed(host: String) = host.lowercase() in hosts
    fun clear() = hosts.clear()
    val size get() = hosts.size
}
