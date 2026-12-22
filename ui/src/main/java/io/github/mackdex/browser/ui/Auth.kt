package io.github.mackdex.browser.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** PKCE (RFC 7636) helpers. Pure, unit-tested. */
object Pkce {
    private val rnd = SecureRandom()
    private fun b64(b: ByteArray) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    fun verifier(): String = b64(ByteArray(48).also { rnd.nextBytes(it) })
    fun challenge(verifier: String): String = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
    fun state(): String = b64(ByteArray(18).also { rnd.nextBytes(it) })
}

enum class Provider(val label: String, val authUrl: String, val tokenUrl: String, val scope: String, val extra: Map<String, String>) {
    GOOGLE("Google", "https://accounts.google.com/o/oauth2/v2/auth", "https://oauth2.googleapis.com/token", "openid email profile", mapOf("prompt" to "select_account")),
    MICROSOFT("Microsoft", "https://login.microsoftonline.com/common/oauth2/v2.0/authorize", "https://login.microsoftonline.com/common/oauth2/v2.0/token", "openid email profile offline_access", mapOf("prompt" to "select_account")),
    APPLE("Apple", "https://appleid.apple.com/auth/authorize", "https://appleid.apple.com/auth/token", "name email", mapOf("response_mode" to "form_post"));
    val key get() = name.lowercase()
    val endpoints get() = Endpoints(authUrl, tokenUrl, scope, extra)
}

/** Client settings for one provider, read at build time from the gitignored `oauth.properties`. No secrets live in source. */
data class ProviderConfig(val clientId: String, val redirectUri: String, val clientSecret: String = "", val appScheme: String = "") {
    val configured get() = clientId.isNotBlank() && redirectUri.isNotBlank()
    /** Scheme the Android intent filter listens on: the redirect's own scheme, or [appScheme] when the redirect is an https relay (Apple). */
    val listenScheme get() = appScheme.ifBlank { Uri.parse(redirectUri).scheme.orEmpty() }
}

class OAuthConfig(private val map: Map<Provider, ProviderConfig>) {
    operator fun get(p: Provider) = map[p] ?: ProviderConfig("", "")
    companion object { val NONE = OAuthConfig(emptyMap()) }
}

/** [TokenVault] backed by a non-exportable Android Keystore AES key. Tokens are never written in plaintext. */
class SecureStore(context: Context) : TokenVault {
    private val prefs = context.getSharedPreferences("secure_tokens", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
            generateKey()
        }
    }

    override fun put(name: String, value: String) { prefs.edit().putString(name, Base64.encodeToString(AesGcm.encrypt(key(), value), Base64.NO_WRAP)).apply() }

    override fun get(name: String): String? = try { AesGcm.decrypt(key(), Base64.decode(prefs.getString(name, null) ?: "", Base64.NO_WRAP)) } catch (_: Exception) { null }

    override fun remove(name: String) { prefs.edit().remove(name).apply() }
    private companion object { const val ALIAS = "mackdex_oauth_v1" }
}

/**
 * Authorization Code + PKCE sign-in for Google, Microsoft and Apple. The provider's page opens in a Chrome Custom Tab (the user's own
 * browser session, a real address bar) and falls back to any browser when none supports Custom Tabs; the redirect comes back to
 * [handleRedirect]. What we keep: display name, email, avatar and the refresh token (encrypted). There is no cloud sync behind it.
 * The protocol itself is [OidcFlow].
 */
class AuthManager(private val context: Context, val config: OAuthConfig, secure: TokenVault, private val book: ProfileBook, private val nativeGoogle: NativeCredentialManager? = null) {
    private val main = Handler(Looper.getMainLooper())
    private val flow = OidcFlow({ config[it] }, { it.endpoints }, secure, object : AccountSink {
        override fun hasProfile(id: String) = book.all().any { it.id == id }
        override fun addProfile(name: String) = book.add(name).id
        override fun setAccount(id: String, account: Account?) { book.setAccount(id, account); if (account == null) book.avatarFile(id).delete() }
        override fun ownerOf(provider: String, email: String, except: String?) = book.profileForAccount(provider, email, except)?.name
    })

    fun configured(p: Provider) = config[p].configured

    /** True when tapping the provider's button can do something: a client ID for the browser flow, or (Google) the Android account sheet. */
    fun available(p: Provider) = configured(p) || (p == Provider.GOOGLE && nativeGoogle?.available == true)

    /** Google through Android's account sheet. Falls back to the browser flow when the sheet is not configured. */
    fun beginNativeGoogle(targetProfile: String?, done: (String?, String) -> Unit): Boolean {
        val n = nativeGoogle?.takeIf { it.available } ?: return begin(Provider.GOOGLE, targetProfile).also { if (!it) done(null, "Could not open the Google sign-in page") }
        n.pickGoogleAccount { token, msg ->
            if (token == null) { done(null, msg); return@pickGoogleAccount }
            Thread {
                val r = flow.applyIdToken(Provider.GOOGLE, token, targetProfile)
                main.post { r.avatarUrl?.let { u -> r.profileId?.let { fetchAvatar(it, u) } }; done(r.profileId, r.message) }
            }.start()
        }
        return true
    }

    /** [targetProfile] null = create a new profile for the account once sign-in succeeds. */
    fun begin(p: Provider, targetProfile: String?): Boolean {
        val url = flow.begin(p, targetProfile) ?: return false
        return try {
            // Custom Tabs when a browser offers them; otherwise the same intent opens a plain browser tab.
            val tab = androidx.browser.customtabs.CustomTabsIntent.Builder().setShowTitle(true).build()
            tab.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            tab.launchUrl(context, Uri.parse(url)); true
        } catch (_: Exception) {
            try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (_: Exception) { false }
        }
    }

    fun isRedirect(uri: Uri?): Boolean = uri != null && Provider.entries.any { config[it].configured && config[it].listenScheme.equals(uri.scheme, true) }

    /** [done] runs on the main thread: (profileId, message). profileId is null on failure. */
    fun handleRedirect(uri: Uri, done: (String?, String) -> Unit) {
        val params = listOf("state", "code", "error").mapNotNull { k -> uri.getQueryParameter(k)?.let { k to it } }.toMap()
        Thread {
            val r = flow.complete(params)
            main.post {
                r.avatarUrl?.let { u -> r.profileId?.let { fetchAvatar(it, u) } }
                done(r.profileId, r.message)
            }
        }.start()
    }

    fun signOut(profileId: String) = flow.signOut(profileId)

    private fun fetchAvatar(id: String, url: String) = Thread {
        try {
            val c = URL(url).openConnection() as HttpURLConnection; c.connectTimeout = 8000; c.readTimeout = 8000
            c.inputStream.use { i -> book.avatarFile(id).outputStream().use { o -> i.copyTo(o) } }
            main.post { book.avatarChanged?.invoke() }
        } catch (_: Exception) {}
    }.start()
}
