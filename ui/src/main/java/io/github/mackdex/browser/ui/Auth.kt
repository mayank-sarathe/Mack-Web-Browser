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

/** AES-GCM encryption with a non-exportable Android Keystore key. Tokens are never written in plaintext. */
class SecureStore(context: Context) {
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

    fun put(name: String, value: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val ct = c.doFinal(value.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(name, Base64.encodeToString(c.iv + ct, Base64.NO_WRAP)).apply()
    }

    fun get(name: String): String? = try {
        val raw = Base64.decode(prefs.getString(name, null) ?: "", Base64.NO_WRAP).also { if (it.size < 13) throw IllegalStateException() }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12)) }
        String(c.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
    } catch (_: Exception) { null }

    fun remove(name: String) { prefs.edit().remove(name).apply() }
    private companion object { const val ALIAS = "mackdex_oauth_v1" }
}

/**
 * Authorization Code + PKCE sign-in for Google, Microsoft and Apple. The browser (the system's default one, which gives a real
 * address bar and the user's own sessions) shows the provider's page; the redirect comes back to [handleRedirect].
 * What we keep: display name, email, avatar and the refresh token (encrypted). There is no cloud sync behind it.
 */
class AuthManager(private val context: Context, val config: OAuthConfig, private val secure: SecureStore, private val book: ProfileBook) {
    private val main = Handler(Looper.getMainLooper())

    fun configured(p: Provider) = config[p].configured

    /** [targetProfile] null = create a new profile for the account once sign-in succeeds. */
    fun begin(p: Provider, targetProfile: String?): Boolean {
        val c = config[p]; if (!c.configured) return false
        val verifier = Pkce.verifier(); val state = Pkce.state()
        secure.put("pending", JSONObject().put("p", p.key).put("v", verifier).put("s", state).put("t", targetProfile ?: "").toString())
        val q = linkedMapOf("client_id" to c.clientId, "redirect_uri" to c.redirectUri, "response_type" to "code", "scope" to p.scope,
            "state" to state, "code_challenge" to Pkce.challenge(verifier), "code_challenge_method" to "S256") + p.extra
        val url = p.authUrl + "?" + q.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        return try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (_: Exception) { false }
    }

    fun isRedirect(uri: Uri?): Boolean = uri != null && Provider.values().any { config[it].configured && config[it].listenScheme.equals(uri.scheme, true) }

    /** [done] runs on the main thread: (profileId, message). profileId is null on failure. */
    fun handleRedirect(uri: Uri, done: (String?, String) -> Unit) {
        val pending = try { JSONObject(secure.get("pending") ?: "") } catch (_: Exception) { null }
        secure.remove("pending")
        if (pending == null) { done(null, "Sign-in was not started here"); return }
        val p = Provider.values().first { it.key == pending.getString("p") }
        if (uri.getQueryParameter("state") != pending.getString("s")) { done(null, "Sign-in answer did not match (state)"); return }
        uri.getQueryParameter("error")?.let { done(null, "$p: $it"); return }
        val code = uri.getQueryParameter("code") ?: run { done(null, "No code returned"); return }
        val c = config[p]
        Thread {
            val result = try {
                val form = linkedMapOf("grant_type" to "authorization_code", "code" to code, "redirect_uri" to c.redirectUri, "client_id" to c.clientId, "code_verifier" to pending.getString("v"))
                if (c.clientSecret.isNotBlank()) form["client_secret"] = c.clientSecret
                val tok = JSONObject(post(p.tokenUrl, form))
                val claims = claims(tok.getString("id_token"))
                val name = claims.optString("name").ifBlank { claims.optString("preferred_username") }.ifBlank { claims.optString("email").substringBefore('@') }.ifBlank { p.label + " user" }
                val email = claims.optString("email").ifBlank { claims.optString("preferred_username") }
                val avatar = claims.optString("picture").takeIf { it.startsWith("https://") }
                var target = pending.getString("t")
                main.post { /* profile bookkeeping below runs on main */ }
                Triple(tok, Triple(name, email, avatar), target)
            } catch (e: Exception) { null }
            main.post {
                if (result == null) { done(null, "Could not finish ${p.label} sign-in"); return@post }
                val (tok, who, target) = result
                val id = if (target.isNotEmpty() && book.all().any { it.id == target }) target else book.add(who.first).id
                book.setAccount(id, Account(p.label, who.first, who.second))
                tok.optString("refresh_token").takeIf { it.isNotEmpty() }?.let { secure.put("rt_$id", it) }
                who.third?.let { fetchAvatar(id, it) }
                done(id, "Signed in with ${p.label} as ${who.second.ifBlank { who.first }}")
            }
        }.start()
    }

    fun signOut(profileId: String) { secure.remove("rt_$profileId"); book.setAccount(profileId, null); book.avatarFile(profileId).delete() }

    private fun fetchAvatar(id: String, url: String) = Thread {
        try {
            val c = URL(url).openConnection() as HttpURLConnection; c.connectTimeout = 8000; c.readTimeout = 8000
            c.inputStream.use { i -> book.avatarFile(id).outputStream().use { o -> i.copyTo(o) } }
            main.post { book.avatarChanged?.invoke() }
        } catch (_: Exception) {}
    }.start()

    private fun post(url: String, form: Map<String, String>): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 10000; c.readTimeout = 15000
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded"); c.setRequestProperty("Accept", "application/json")
        c.outputStream.use { it.write(form.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }.toByteArray()) }
        val ok = c.responseCode in 200..299
        val body = (if (ok) c.inputStream else c.errorStream).bufferedReader().use { it.readText() }
        if (!ok) throw IllegalStateException("token endpoint ${c.responseCode}")
        return body
    }

    /** The ID token comes straight from the provider's token endpoint over TLS, so its claims are read without a signature check (OIDC Core 3.1.3.7). */
    private fun claims(jwt: String): JSONObject =
        JSONObject(String(java.util.Base64.getUrlDecoder().decode(jwt.split('.')[1]), Charsets.UTF_8))
}
