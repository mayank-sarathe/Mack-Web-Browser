package io.github.mackweb.browser.ui

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.ExternalLaunch
import io.github.mackweb.browser.engine.ExternalLinks

/**
 * "Open in another app?" for a link the browser does not handle itself (`tel:`, `mailto:`, `upi:`, `intent:`, `market:` ...).
 * Nothing is started until the user taps Open. One question at a time, so a page cannot stack dialogs. A link with a web fallback
 * of its own offers it as a second choice ("Open web page", with its host); it is also what loads when no app answers.
 */
class ExternalLinkPrompt(private val context: Context, private val kit: () -> Kit, private val toast: (String) -> Unit) {
    private var dialog: Dialog? = null
    private val throttle = ExternalLinks.Throttle()

    fun ask(tab: EngineTab, link: ExternalLinks.Link) {
        if (dialog?.isShowing == true || !throttle.mayAsk(tab.id)) return
        // A link that cannot be turned into a safe intent does nothing at all. Its web fallback is NOT loaded here: that would be a
        // navigation the page chose and the user never agreed to.
        val intent = intentFor(link, context.packageName) ?: return
        throttle.asked(tab.id)
        val site = io.github.mackweb.browser.engine.UrlPolicy.webHostOf(tab.url) ?: "This page"
        val fallback = link.fallback
        val web = fallback?.let { "\n\nOr open the web page at ${ExternalLaunch.clean(io.github.mackweb.browser.engine.UrlPolicy.webHostOf(it) ?: it)} here in Mack." }.orEmpty()
        dialog = StyledDialog.show(context, kit(), "Open in another app?", ExternalLaunch.question(site, intent.dataString, intent.action, intent.`package`) + web,
            positive = "Open", negative = if (fallback != null) "Open web page" else "Stay in Mack", cancel = if (fallback != null) "Stay here" else null,
            guardMs = 500, consent = true, onNegative = fallback?.let { url -> { tab.loadUrl(url) } }) {
            try { context.startActivity(intent) } catch (_: Exception) { noApp(tab, link) }
        }
    }

    private fun noApp(tab: EngineTab, link: ExternalLinks.Link) {
        val fb = link.fallback
        if (fb != null) tab.loadUrl(fb) else toast("No app on this device can open this link")
    }

    companion object {
        /**
         * The intent for [link], hardened the way browsers do it: browsable targets only, no explicit component, no selector, no
         * permission-granting flags, and never this app itself. Null when the link cannot be turned into a safe intent.
         */
        fun intentFor(link: ExternalLinks.Link, ownPackage: String): Intent? {
            val i = try {
                if (link.scheme == "intent") Intent.parseUri(link.url, Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, Uri.parse(link.url))
            } catch (_: Exception) { return null }
            val dataScheme = i.data?.scheme?.lowercase()
            if (dataScheme == "file" || dataScheme == "content" || dataScheme == "javascript") return null
            if (i.`package` == ownPackage || i.component?.packageName == ownPackage) return null
            i.addCategory(Intent.CATEGORY_BROWSABLE)
            i.component = null
            i.selector = null
            i.flags = Intent.FLAG_ACTIVITY_NEW_TASK   // nothing the link asked for survives: no grant flags, no task tricks
            return i
        }
    }
}
