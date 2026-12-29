package io.github.mackweb.browser.engine.webview

import android.content.Context

/** Why a connection was refused, in the user's language: the engine says it in English. One that is not listed is shown as it came. */
internal fun Context.tlsReason(english: String): String = TLS_REASONS[english]?.let { getString(it) } ?: english

private val TLS_REASONS = mapOf(
    "The certificate is not valid yet." to R.string.web_cert_not_yet,
    "The certificate has expired." to R.string.web_cert_expired,
    "The certificate is for a different website name." to R.string.web_cert_name,
    "The certificate was not issued by a trusted authority (it may be self-signed)." to R.string.web_cert_authority,
    "The certificate has expired or is not valid yet (if every site says this, check the date on this device)." to R.string.web_cert_date,
    "The certificate is not valid." to R.string.web_cert_invalid,
    "This site did not answer with a secure (HTTPS) connection. It may not support HTTPS, or its setup is broken." to R.string.web_no_https,
    "This site uses an outdated security protocol or cipher that Android System WebView blocks. It cannot be bypassed over HTTPS." to R.string.web_old_protocol,
)
