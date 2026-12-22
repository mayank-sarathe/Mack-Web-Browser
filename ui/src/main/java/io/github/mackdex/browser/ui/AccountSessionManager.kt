package io.github.mackdex.browser.ui

import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.mackdex.browser.engine.BrowserEngine

/**
 * A web sign-in a profile can have. Signing in happens on the provider's real page inside a tab of that profile, so its cookies live
 * only in that profile's isolated cookie jar; every later Meet, Teams, Docs, Drive or GitHub tab in the profile is already signed in.
 * No client ID is needed, and nothing leaves the device.
 */
enum class WebProvider(
    val label: String, val loginUrl: String,
    /** Cookie names that only exist while signed in. A page-visit cookie alone does not count. */
    val markers: Set<String>, val probeUrls: List<String>, val clearUrls: List<String>, val brand: Int,
) {
    GOOGLE("Google", "https://accounts.google.com/AccountChooser?continue=https%3A%2F%2Fmyaccount.google.com%2F",
        setOf("SID", "SAPISID", "__Secure-1PSID", "__Secure-3PSID", "LSID"),
        listOf("https://accounts.google.com/", "https://www.google.com/", "https://myaccount.google.com/"),
        listOf("https://accounts.google.com/", "https://www.google.com/", "https://google.com/", "https://myaccount.google.com/", "https://mail.google.com/",
            "https://meet.google.com/", "https://docs.google.com/", "https://drive.google.com/", "https://accounts.youtube.com/", "https://www.youtube.com/"), 0xFF4285F4.toInt()),
    MICROSOFT("Microsoft", "https://login.microsoftonline.com/",
        setOf("ESTSAUTH", "ESTSAUTHPERSISTENT", "ESTSAUTHLIGHT", "MSPAuth", "RPSSecAuth", "MSPOK"),
        listOf("https://login.microsoftonline.com/", "https://login.live.com/"),
        listOf("https://login.microsoftonline.com/", "https://login.live.com/", "https://account.live.com/", "https://teams.microsoft.com/",
            "https://outlook.office.com/", "https://www.office.com/", "https://live.com/", "https://microsoft.com/"), 0xFF2F2F2F.toInt()),
    APPLE("Apple", "https://appleid.apple.com/sign-in",
        setOf("myacinfo", "aidsp", "DSID"),
        listOf("https://appleid.apple.com/", "https://idmsa.apple.com/"),
        listOf("https://appleid.apple.com/", "https://idmsa.apple.com/", "https://www.icloud.com/"), 0xFF111111.toInt());

    val key get() = name.lowercase()
}

enum class WebSessionState { NOT_CONNECTED, SESSION_ACTIVE, SIGNED_OUT }

/** Which web providers each profile has connected, whether their session is still alive, and clearing one provider's session only. */
class AccountSessionManager(private val prefs: SharedPreferences, private val engine: BrowserEngine, private val profiles: ProfileBook) {
    private fun key(profileId: String) = "web_accounts_$profileId"
    private fun jar(profileId: String) = profiles.engineProfile(profileId)

    fun connected(profileId: String): Set<WebProvider> =
        prefs.getStringSet(key(profileId), emptySet()).orEmpty().mapNotNull { k -> WebProvider.entries.firstOrNull { it.key == k } }.toSet()

    fun markConnected(profileId: String, p: WebProvider) { prefs.edit { putStringSet(key(profileId), connected(profileId).map { it.key }.toSet() + p.key) } }

    fun hasSession(profileId: String, p: WebProvider): Boolean = p.probeUrls.any { url ->
        val names = engine.cookiesFor(url, jar(profileId))?.split(';')?.map { it.substringBefore('=').trim() }.orEmpty()
        names.any { it in p.markers }
    }

    fun state(profileId: String, p: WebProvider): WebSessionState = when {
        hasSession(profileId, p) -> WebSessionState.SESSION_ACTIVE
        p in connected(profileId) -> WebSessionState.SIGNED_OUT
        else -> WebSessionState.NOT_CONNECTED
    }

    /** Signs [p] out of this profile only: its cookies are expired in this profile's jar and the change is written to disk. */
    fun disconnect(profileId: String, p: WebProvider) {
        engine.clearSiteCookies(jar(profileId), p.clearUrls)
        engine.flushCookies(jar(profileId))
        prefs.edit { putStringSet(key(profileId), connected(profileId).map { it.key }.toSet() - p.key) }
    }

    fun forget(profileId: String) { prefs.edit { remove(key(profileId)) } }

    fun pillText(profileId: String, p: WebProvider): String? = when (state(profileId, p)) {
        WebSessionState.SESSION_ACTIVE -> "${p.label} · Session active"
        WebSessionState.SIGNED_OUT -> "${p.label} · Signed out"
        WebSessionState.NOT_CONNECTED -> null
    }
}
