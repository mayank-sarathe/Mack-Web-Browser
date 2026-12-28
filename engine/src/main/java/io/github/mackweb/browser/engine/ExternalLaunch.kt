package io.github.mackweb.browser.engine

/**
 * The words of "Open in another app?", taken from the intent that will really be started and not from the link's text: an `intent:`
 * link can say one thing at its start and launch another. Pure JVM so the wording is unit-tested.
 */
object ExternalLaunch {
    private val WORDS = mapOf(
        "tel" to "a phone call", "sms" to "a text message", "smsto" to "a text message", "mms" to "a text message", "mailto" to "an email",
        "geo" to "a map", "upi" to "a UPI payment app", "market" to "the app store", "whatsapp" to "WhatsApp", "tg" to "Telegram",
    )
    private const val SHOWN = 140

    /** [data] and [action] are the intent's; [app] is the package it is aimed at, when it names one; [site] is who asks. */
    fun question(site: String, data: String?, action: String?, app: String?): String {
        val what = WORDS[data.orEmpty().substringBefore(':', "").lowercase()] ?: "another app"
        val to = if (app.isNullOrBlank()) "another app on your device" else "this app on your device: ${clean(app)}"
        val shown = data?.takeIf { it.isNotBlank() } ?: "action: ${action.orEmpty()}"
        return "$site wants to open $what. Mack will hand this to $to\n\n${clean(shown)}"
    }

    /** No control characters or text-direction marks, which could make the line read as something else, and not longer than the dialog needs. */
    fun clean(text: String): String = text.filterNot { it.category == CharCategory.CONTROL || it.category == CharCategory.FORMAT }
        .let { if (it.length > SHOWN) it.take(SHOWN) + "…" else it }
}
