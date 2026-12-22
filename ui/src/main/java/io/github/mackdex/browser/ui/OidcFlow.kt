package io.github.mackdex.browser.ui

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Where a provider's endpoints are. The real ones are on [Provider]; tests point it at a loopback server. */
data class Endpoints(val authUrl: String, val tokenUrl: String, val scope: String, val extra: Map<String, String> = emptyMap())

/** Encrypted key/value storage for tokens and the pending sign-in. */
interface TokenVault {
    fun put(name: String, value: String)
    fun get(name: String): String?
    fun remove(name: String)
}

/** What a finished sign-in changes in the profile list. Implemented on [ProfileBook]; a fake in tests. */
interface AccountSink {
    fun hasProfile(id: String): Boolean
    fun addProfile(name: String): String
    fun setAccount(id: String, account: Account?)
    /** Name of another profile already signed in as this account, or null. Default: no check. */
    fun ownerOf(provider: String, email: String, except: String?): String? = null
}

/** AES-256-GCM with a random 96-bit IV prepended. The key lives in the Android Keystore in production ([SecureStore]). */
object AesGcm {
    private val rnd = SecureRandom()
    fun encrypt(key: SecretKey, plain: String): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        return c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8))
    }
    fun decrypt(key: SecretKey, raw: ByteArray): String {
        require(raw.size > 12) { "too short" }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, raw, 0, 12)) }
        return String(c.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
    }
}

/** The outcome of finishing a sign-in. [profileId] is null on failure. [avatarUrl] is for the caller to fetch. */
data class SignInResult(val profileId: String?, val message: String, val avatarUrl: String? = null)

/**
 * The whole Authorization Code + PKCE exchange, with no Android types: build the authorize URL, remember the pending sign-in
 * (encrypted), verify `state`, trade the code for tokens with the verifier, read the ID token's claims, store the refresh token
 * (encrypted) and update the profile. [complete] blocks on the network: call it off the main thread.
 */
class OidcFlow(
    private val configFor: (Provider) -> ProviderConfig, private val endpointsFor: (Provider) -> Endpoints,
    private val vault: TokenVault, private val sink: AccountSink, private val now: () -> Long = System::currentTimeMillis,
) {
    /** The URL to open, or null when the provider has no client ID. [targetProfile] null = a new profile is created on success. */
    fun begin(p: Provider, targetProfile: String?): String? {
        val c = configFor(p); if (!c.configured) return null
        val e = endpointsFor(p)
        val verifier = Pkce.verifier(); val state = Pkce.state(); val nonce = Pkce.state()
        vault.put("pending", JSONObject().put("p", p.key).put("v", verifier).put("s", state).put("t", targetProfile ?: "").put("n", nonce).put("ts", now()).toString())
        val q = linkedMapOf("client_id" to c.clientId, "redirect_uri" to c.redirectUri, "response_type" to "code", "scope" to e.scope,
            "state" to state, "nonce" to nonce, "code_challenge" to Pkce.challenge(verifier), "code_challenge_method" to "S256") + e.extra
        return e.authUrl + (if ('?' in e.authUrl) "&" else "?") + form(q)
    }

    fun complete(params: Map<String, String>): SignInResult {
        val pending = try { JSONObject(vault.get("pending") ?: "") } catch (_: Exception) { null }
        vault.remove("pending")
        if (pending == null) return SignInResult(null, "Sign-in was not started here")
        val p = Provider.entries.first { it.key == pending.getString("p") }
        if (params["state"] != pending.getString("s")) return SignInResult(null, "Sign-in answer did not match (state)")
        if (now() - pending.optLong("ts", 0L) !in 0..PENDING_MAX_MS) return SignInResult(null, "Sign-in took too long. Start it again")
        params["error"]?.let { return SignInResult(null, "${p.label}: $it") }
        val code = params["code"] ?: return SignInResult(null, "No code returned")
        val c = configFor(p)
        return try {
            val f = linkedMapOf("grant_type" to "authorization_code", "code" to code, "redirect_uri" to c.redirectUri, "client_id" to c.clientId, "code_verifier" to pending.getString("v"))
            if (c.clientSecret.isNotBlank()) f["client_secret"] = c.clientSecret
            val tok = JSONObject(post(endpointsFor(p).tokenUrl, f))
            val claims = claims(tok.getString("id_token"))
            if (claims.optString("nonce") != pending.optString("n", "\u0000")) return SignInResult(null, "Sign-in answer did not match (nonce)")
            val name = claims.optString("name").ifBlank { claims.optString("preferred_username") }.ifBlank { claims.optString("email").substringBefore('@') }.ifBlank { p.label + " user" }
            val email = claims.optString("email").ifBlank { claims.optString("preferred_username") }
            val avatar = claims.optString("picture").takeIf { it.startsWith("https://") }
            val target = pending.getString("t")
            sink.ownerOf(p.label, email, target.ifEmpty { null })?.let { return SignInResult(null, "That ${p.label} account is already signed in on profile \u201c$it\u201d") }
            val id = if (target.isNotEmpty() && sink.hasProfile(target)) target else sink.addProfile(name)
            sink.setAccount(id, Account(p.label, name, email))
            tok.optString("refresh_token").takeIf { it.isNotEmpty() }?.let { vault.put("rt_$id", it) }
            SignInResult(id, "Signed in with ${p.label} as ${email.ifBlank { name }}", avatar)
        } catch (e: Exception) { SignInResult(null, "Could not finish ${p.label} sign-in") }
    }

    /** An ID token that Credential Manager already obtained: same claims, same profile update, no network. */
    fun applyIdToken(p: Provider, idToken: String, targetProfile: String?): SignInResult = try {
        val claims = claims(idToken)
        val name = claims.optString("name").ifBlank { claims.optString("email").substringBefore('@') }.ifBlank { p.label + " user" }
        val email = claims.optString("email")
        sink.ownerOf(p.label, email, targetProfile?.ifEmpty { null })?.let { return SignInResult(null, "That ${p.label} account is already signed in on profile \u201c$it\u201d") }
        val id = if (!targetProfile.isNullOrEmpty() && sink.hasProfile(targetProfile)) targetProfile else sink.addProfile(name)
        sink.setAccount(id, Account(p.label, name, email))
        SignInResult(id, "Signed in with ${p.label} as ${email.ifBlank { name }}", claims.optString("picture").takeIf { it.startsWith("https://") })
    } catch (e: Exception) { SignInResult(null, "Could not read the ${p.label} account") }

    companion object { const val PENDING_MAX_MS = 10 * 60 * 1000L }

    fun signOut(profileId: String) { vault.remove("rt_$profileId"); sink.setAccount(profileId, null) }

    private fun form(m: Map<String, String>) = m.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }

    private fun post(url: String, f: Map<String, String>): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 10000; c.readTimeout = 15000
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded"); c.setRequestProperty("Accept", "application/json")
        c.outputStream.use { it.write(form(f).toByteArray()) }
        val ok = c.responseCode in 200..299
        val body = (if (ok) c.inputStream else c.errorStream).bufferedReader().use { it.readText() }
        if (!ok) throw IllegalStateException("token endpoint ${c.responseCode}")
        return body
    }

    /** The ID token comes straight from the provider's token endpoint over TLS, so its claims are read without a signature check (OIDC Core 3.1.3.7). */
    fun claims(jwt: String): JSONObject = JSONObject(String(java.util.Base64.getUrlDecoder().decode(jwt.split('.')[1]), Charsets.UTF_8))
}
