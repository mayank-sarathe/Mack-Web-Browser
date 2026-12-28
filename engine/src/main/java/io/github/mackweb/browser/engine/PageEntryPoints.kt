package io.github.mackweb.browser.engine

import java.security.MessageDigest

/** Which pages can be shown as a QR code or put on the Home screen, and how the shortcut is named. */
object PageEntryPoints {
    private const val MAX_NAME = 40

    /** A real web page: not the Start Page, a `mack://` page or an error page. */
    fun isWebPage(url: String?, isError: Boolean): Boolean =
        !isError && url != null && (url.startsWith("https://", true) || url.startsWith("http://", true)) && UrlPolicy.isNavigable(url)

    /** Never for a private or guest tab: the launcher would keep the address after the tab is gone. */
    fun canAddToHome(url: String?, isError: Boolean, private: Boolean, guest: Boolean): Boolean = isWebPage(url, isError) && !private && !guest

    fun shortcutName(typed: String?, url: String): String =
        typed.orEmpty().trim().ifEmpty { UrlPolicy.hostOf(url).removePrefix("www.").ifEmpty { url } }.take(MAX_NAME).trim()

    /** One shortcut per address: adding the same page again updates it. */
    fun shortcutId(url: String): String = "page-" + MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
}
