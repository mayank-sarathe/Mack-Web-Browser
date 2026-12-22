package io.github.mackdex.browser.ui

import android.os.Handler
import android.os.Looper
import io.github.mackdex.browser.engine.EngineTab
import org.json.JSONObject
import org.json.JSONTokener
import java.net.HttpURLConnection
import java.net.URL

/** What a provider's own account page shows about the signed-in person. */
data class WebIdentity(val provider: WebProvider, val name: String, val email: String, val avatarUrl: String?)

/** Pure parsing of what the page probe returns, kept apart from Android so it can be unit-tested. */
object WebIdentityParser {
    /** `Google Account: Jane Doe  (jane@example.com)` and the like. */
    private val LABEL = Regex("""^[^:]+:\s*(.+?)\s*[\r\n(]\s*\(?([^()\s]+@[^()\s]+)\)?\s*$""", RegexOption.DOT_MATCHES_ALL)
    private val EMAIL = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")

    fun parse(provider: WebProvider, json: String?): WebIdentity? {
        val o = try { JSONObject(json ?: return null) } catch (_: Exception) { return null }
        var name = o.optString("name").trim(); var email = o.optString("email").trim()
        val label = o.optString("label").trim()
        if (label.isNotEmpty() && (name.isEmpty() || email.isEmpty())) {
            LABEL.find(label)?.let { m -> if (name.isEmpty()) name = m.groupValues[1].trim(); if (email.isEmpty()) email = m.groupValues[2].trim() }
        }
        if (email.isNotEmpty()) email = EMAIL.find(email)?.value.orEmpty()
        if (email.isEmpty() && name.isEmpty()) return null
        if (name.isEmpty()) name = email.substringBefore('@')
        val avatar = o.optString("avatar").takeIf { it.startsWith("https://") }
        return WebIdentity(provider, name.take(60), email, avatar)
    }

    /** The provider whose account page [url] is, or null. */
    fun providerFor(url: String?): WebProvider? {
        val host = Regex("^https://([^/?#:]+)").find(url ?: return null)?.groupValues?.get(1)?.lowercase() ?: return null
        return when {
            host == "myaccount.google.com" || host == "accounts.google.com" || host == "mail.google.com" || host == "www.google.com" || host == "drive.google.com" || host == "meet.google.com" -> WebProvider.GOOGLE
            host == "account.microsoft.com" || host == "myaccount.microsoft.com" || host == "outlook.live.com" || host == "www.office.com" || host == "login.live.com" -> WebProvider.MICROSOFT
            host == "appleid.apple.com" || host == "account.apple.com" -> WebProvider.APPLE
            else -> null
        }
    }
}

/** When the scraper may run, and whether a delayed read is still about the same profile and page. Pure, unit-tested. */
object ScrapePolicy {
    /** Google identity comes from the Android account sheet when that is configured, so its pages are never probed. */
    fun skip(provider: WebProvider, googleNative: Boolean) = provider == WebProvider.GOOGLE && googleNative
    fun stillValid(profileId: String, activeId: String, isGuest: Boolean, tabProvider: WebProvider?, provider: WebProvider) =
        !isGuest && profileId == activeId && tabProvider == provider
}

/**
 * After a web sign-in, reads the signed-in name, email and photo that the provider's own page shows in its header and puts them on the
 * profile, so the toolbar avatar and the profile card show the real account. Read-only, once per page load, only for the active profile.
 */
class AccountScraper(private val profiles: ProfileBook, private val accounts: AccountSessionManager, private val googleNative: () -> Boolean = { false }, private val changed: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())

    private val probe = """(function(){try{var o={};var h=location.hostname;
if(/google/.test(h)){var a=document.querySelector('a[aria-label^="Google Account"],a[href*="SignOutOptions"],a[aria-label*="@"]');if(a){o.label=a.getAttribute('aria-label')||'';var i=a.querySelector('img');if(i)o.avatar=i.src}
var e=document.querySelector('[data-email]');if(e)o.email=e.getAttribute('data-email');
if(!o.avatar){var im=document.querySelector('img[src*="googleusercontent.com/a"]');if(im)o.avatar=im.src}}
else if(/microsoft|live\.com|office\.com/.test(h)){var p=document.querySelector('#mectrl_currentAccount_primary,[data-bi-id=mectrl-primary]');var s=document.querySelector('#mectrl_currentAccount_secondary,[data-bi-id=mectrl-secondary]');if(p)o.name=p.textContent;if(s)o.email=s.textContent;var im=document.querySelector('#mectrl_currentAccount_picture img,img#mectrl_currentAccount_picture');if(im)o.avatar=im.src;
if(!o.email){var m=document.querySelector('[data-email],[aria-label*="@"]');if(m)o.email=m.getAttribute('data-email')||m.getAttribute('aria-label')||''}}
else if(/apple/.test(h)){var n=document.querySelector('.person-name,[class*="account-name"],[class*="full-name"]');if(n)o.name=n.textContent;var m=document.querySelector('[class*="apple-id"],[class*="email"]');if(m)o.email=m.textContent}
return JSON.stringify(o)}catch(x){return '{}'}})()"""

    /** Called when a page finishes loading in [tab]. Tries now and twice more, because account headers render after the page. */
    fun pageLoaded(tab: EngineTab) {
        if (tab.isPrivate || profiles.isGuest) return
        val provider = WebIdentityParser.providerFor(tab.url) ?: return
        if (ScrapePolicy.skip(provider, googleNative())) return
        val profileId = profiles.activeId
        if (accounts.state(profileId, provider) != WebSessionState.SESSION_ACTIVE) return
        listOf(600L, 3000L, 8000L).forEach { delay -> main.postDelayed({ if (ScrapePolicy.stillValid(profileId, profiles.activeId, profiles.isGuest, tab.url?.let { WebIdentityParser.providerFor(it) }, provider)) read(tab, provider, profileId) }, delay) }
    }

    private fun read(tab: EngineTab, provider: WebProvider, profileId: String) {
        tab.evaluate(probe) { raw ->
            if (profiles.activeId != profileId || profiles.isGuest) return@evaluate
            val json = try { JSONTokener(raw ?: "").nextValue() as? String } catch (_: Exception) { null }
            val id = WebIdentityParser.parse(provider, json) ?: return@evaluate
            main.post { apply(id, profileId) }
        }
    }

    private fun apply(id: WebIdentity, profileId: String) {
        val cur = profiles.all().firstOrNull { it.id == profileId } ?: return
        if (cur.account?.email == id.email && cur.account?.provider == id.provider.label && profiles.avatarFile(profileId).length() > 0) return
        // An account belongs to one profile, and a profile that already has one keeps it: the page may show a different login.
        if (cur.account != null && !(cur.account.provider == id.provider.label && cur.account.email.equals(id.email, true))) return
        if (profiles.profileForAccount(id.provider.label, id.email, profileId) != null) return
        profiles.setAccount(profileId, Account(id.provider.label, id.name, id.email))
        changed()
        val url = id.avatarUrl ?: return
        Thread {
            try {
                val sized = url.replace(Regex("=s\\d+(-c)?$"), "=s256-c")
                val c = URL(sized).openConnection() as HttpURLConnection
                c.connectTimeout = 6000; c.readTimeout = 8000
                val bytes = c.inputStream.use { it.readBytes() }
                if (bytes.size in 200..2_000_000 && android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) != null) {
                    profiles.avatarFile(profileId).writeBytes(bytes)
                    main.post { changed() }
                }
            } catch (_: Exception) { }
        }.start()
    }
}
