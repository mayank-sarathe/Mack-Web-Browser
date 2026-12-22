package io.github.mackdex.browser.ui

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.net.URLDecoder
import java.util.Base64
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * The full PKCE round trip against a mock OIDC provider on a loopback port: authorize URL -> code -> token request with the verifier
 * -> ID token claims -> encrypted refresh token -> profile updated. The mock rejects a wrong verifier exactly as a real provider does.
 */
class OidcFlowTest {
    private lateinit var server: ServerSocket
    private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private var nonceOnFile = ""
    private var challengeOnFile = ""      // what /authorize "saw"
    private var tokenRequests = ArrayList<Map<String, String>>()
    private var idTokenClaims = """{"name":"Ada Lovelace","email":"ada@example.test","picture":"https://example.test/a.png"}"""

    /** Vault that keeps only AES-GCM ciphertext, like [SecureStore] does with the Keystore key. */
    private class MemVault(private val key: SecretKey) : TokenVault {
        val raw = HashMap<String, ByteArray>()
        override fun put(name: String, value: String) { raw[name] = AesGcm.encrypt(key, value) }
        override fun get(name: String) = raw[name]?.let { try { AesGcm.decrypt(key, it) } catch (_: Exception) { null } }
        override fun remove(name: String) { raw.remove(name) }
    }

    private class MemProfiles : AccountSink {
        val accounts = LinkedHashMap<String, Account?>(); var created = 0
        override fun hasProfile(id: String) = id in accounts
        override fun addProfile(name: String): String { val id = "p${++created}"; accounts[id] = null; return id }
        override fun setAccount(id: String, account: Account?) { accounts[id] = account }
        override fun ownerOf(provider: String, email: String, except: String?) =
            accounts.entries.firstOrNull { (k, a) -> k != except && a != null && a.provider == provider && a.email.equals(email, true) }?.key
    }

    private fun parse(q: String?) = (q ?: "").split('&').filter { it.isNotEmpty() }.associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
    private fun b64(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())

    /** A minimal one-route HTTP/1.1 server on a loopback port (the JDK's HttpServer is not on the Android unit-test classpath). */
    @Before fun start() {
        server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
        Thread {
            try {
                while (true) server.accept().use { sock ->
                    val inp = sock.getInputStream().buffered()
                    fun line(): String { val sb = StringBuilder(); while (true) { val c = inp.read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) sb.append(c.toChar()) }; return sb.toString() }
                    line() // request line
                    var len = 0
                    while (true) { val h = line(); if (h.isEmpty()) break; if (h.startsWith("content-length:", true)) len = h.substringAfter(':').trim().toInt() }
                    val form = parse(String(ByteArray(len).also { b -> var n = 0; while (n < len) n += inp.read(b, n, len - n) }, Charsets.UTF_8)); tokenRequests += form
                    val digest = java.security.MessageDigest.getInstance("SHA-256").digest((form["code_verifier"] ?: "").toByteArray(Charsets.US_ASCII))
                    val ok = form["code"] == "good-code" && Base64.getUrlEncoder().withoutPadding().encodeToString(digest) == challengeOnFile
                    val body = if (ok) JSONObject().put("id_token", "${b64("{}")}.${b64(JSONObject(idTokenClaims).put("nonce", nonceOnFile).toString())}.sig").put("refresh_token", "refresh-SECRET-123").put("access_token", "a").toString()
                        else """{"error":"invalid_grant"}"""
                    val bytes = body.toByteArray()
                    sock.getOutputStream().apply { write("HTTP/1.1 ${if (ok) "200 OK" else "400 Bad Request"}\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(bytes); flush() }
                }
            } catch (_: Exception) { /* closed by stop() */ }
        }.apply { isDaemon = true }.start()
    }

    @After fun stop() { server.close() }

    private val base get() = "http://127.0.0.1:${server.localPort}"
    private fun flow(vault: TokenVault, sink: AccountSink) = OidcFlow(
        { ProviderConfig("client-123", "mackdex-test://cb") }, { Endpoints("$base/authorize", "$base/token", "openid email profile", mapOf("prompt" to "select_account")) }, vault, sink)

    /** What the browser does at the provider: reads the authorize URL, remembers the challenge, returns the redirect parameters. */
    private fun browserVisits(url: String, code: String = "good-code", stateOverride: String? = null): Map<String, String> {
        val q = parse(URI(url).rawQuery)
        assertEquals("code", q["response_type"]); assertEquals("S256", q["code_challenge_method"]); assertEquals("client-123", q["client_id"])
        assertEquals("mackdex-test://cb", q["redirect_uri"]); assertEquals("select_account", q["prompt"]); assertTrue(q["nonce"]!!.length >= 16)
        challengeOnFile = q["code_challenge"]!!; nonceOnFile = q["nonce"]!!
        return mapOf("code" to code, "state" to (stateOverride ?: q["state"]!!))
    }

    @Test fun fullRoundTripCreatesProfileAndStoresRefreshTokenEncrypted() {
        val vault = MemVault(key); val profiles = MemProfiles(); val f = flow(vault, profiles)
        val url = f.begin(Provider.GOOGLE, null)!!
        // the pending state (verifier) is encrypted at rest
        assertTrue(vault.raw.getValue("pending").toString(Charsets.ISO_8859_1).let { !it.contains("code_verifier") && !it.contains(parse(URI(url).rawQuery)["state"]!!) })

        val r = f.complete(browserVisits(url))
        assertNotNull(r.message, r.profileId)
        assertEquals("Signed in with Google as ada@example.test", r.message)
        assertEquals("https://example.test/a.png", r.avatarUrl)
        assertEquals(Account("Google", "Ada Lovelace", "ada@example.test"), profiles.accounts[r.profileId])

        // the token request carried the verifier whose hash the provider saw at /authorize
        assertEquals("authorization_code", tokenRequests.single()["grant_type"]); assertEquals("client-123", tokenRequests.single()["client_id"])
        // refresh token: readable through the vault, never present as plaintext in what is stored
        assertEquals("refresh-SECRET-123", vault.get("rt_${r.profileId}"))
        assertFalse(vault.raw.values.any { String(it, Charsets.ISO_8859_1).contains("refresh-SECRET-123") })
        assertNull("pending sign-in is single-use", vault.get("pending"))
    }

    @Test fun signsAnExistingProfileInAndSignOutForgetsTheToken() {
        val vault = MemVault(key); val profiles = MemProfiles(); val id = profiles.addProfile("Work"); val f = flow(vault, profiles)
        val r = f.complete(browserVisits(f.begin(Provider.GOOGLE, id)!!))
        assertEquals(id, r.profileId); assertEquals(1, profiles.created)
        assertNotNull(profiles.accounts[id])
        f.signOut(id)
        assertNull(profiles.accounts[id]); assertNull(vault.get("rt_$id"))
    }

    @Test fun sameAccountCannotSignInOnASecondProfile() {
        val vault = MemVault(key); val profiles = MemProfiles(); val one = profiles.addProfile("One"); val two = profiles.addProfile("Two"); val f = flow(vault, profiles)
        assertEquals(one, f.complete(browserVisits(f.begin(Provider.GOOGLE, one)!!)).profileId)
        // second profile, same account: refused, nothing stored for it
        val r = f.complete(browserVisits(f.begin(Provider.GOOGLE, two)!!))
        assertNull(r.profileId); assertTrue(r.message, r.message.contains("already signed in"))
        assertNull(profiles.accounts[two]); assertNull(vault.get("rt_$two")); assertNotNull(profiles.accounts[one])
        // "new profile" for the same account is refused too, and creates nothing
        val created = profiles.created
        assertNull(f.complete(browserVisits(f.begin(Provider.GOOGLE, null)!!)).profileId); assertEquals(created, profiles.created)
        // the owning profile can sign in again (re-consent), and idToken route obeys the same rule
        assertEquals(one, f.complete(browserVisits(f.begin(Provider.GOOGLE, one)!!)).profileId)
        val tok = "${b64("{}")}.${b64(idTokenClaims)}.sig"
        assertNull(f.applyIdToken(Provider.GOOGLE, tok, two).profileId); assertNull(profiles.accounts[two])
        assertEquals(one, f.applyIdToken(Provider.GOOGLE, tok, one).profileId)
    }

    @Test fun nonceMismatchAndStalePendingAreRejected() {
        // provider answers with a different nonce than the one this sign-in sent
        val f = flow(MemVault(key), MemProfiles())
        val answer = browserVisits(f.begin(Provider.GOOGLE, null)!!); nonceOnFile = "someone-elses-nonce"
        val r = f.complete(answer)
        assertNull(r.profileId); assertTrue(r.message, r.message.contains("nonce"))
        // an overlapping second sign-in replaces the first: the first redirect no longer matches
        val p = MemProfiles(); val g = flow(MemVault(key), p)
        val first = browserVisits(g.begin(Provider.GOOGLE, null)!!)
        val second = browserVisits(g.begin(Provider.GOOGLE, null)!!)
        assertNull(g.complete(first).profileId)
        assertEquals(0, p.created)
        // a redirect that arrives after the pending sign-in expired is refused
        var clock = 1_000L
        val h = OidcFlow({ ProviderConfig("client-123", "mackdex-test://cb") }, { Endpoints("$base/authorize", "$base/token", "openid email profile", mapOf("prompt" to "select_account")) }, MemVault(key), MemProfiles(), { clock })
        val late = browserVisits(h.begin(Provider.GOOGLE, null)!!)
        clock += OidcFlow.PENDING_MAX_MS + 1
        val lr = h.complete(late)
        assertNull(lr.profileId); assertTrue(lr.message, lr.message.contains("too long"))
        assertNotNull(second)
    }

    @Test fun mismatchedStateIsRejectedWithoutContactingTheTokenEndpoint() {
        val f = flow(MemVault(key), MemProfiles())
        val r = f.complete(browserVisits(f.begin(Provider.GOOGLE, null)!!, stateOverride = "attacker"))
        assertNull(r.profileId); assertTrue(r.message, r.message.contains("state")); assertTrue(tokenRequests.isEmpty())
    }

    @Test fun codeBoundToAnotherVerifierIsRejectedByTheProvider() {
        val vault = MemVault(key); val profiles = MemProfiles(); val f = flow(vault, profiles)
        val url = f.begin(Provider.GOOGLE, null)!!
        val answer = browserVisits(url)
        challengeOnFile = Pkce.challenge(Pkce.verifier()) // the provider issued the code to a different client's challenge
        val r = f.complete(answer)
        assertNull(r.profileId); assertEquals(0, profiles.created); assertNull(vault.get("rt_p1"))
    }

    @Test fun providerErrorAndMissingPendingAreReported() {
        val f = flow(MemVault(key), MemProfiles())
        val url = f.begin(Provider.GOOGLE, null)!!
        val denied = f.complete(mapOf("error" to "access_denied", "state" to parse(URI(url).rawQuery)["state"]!!))
        assertNull(denied.profileId); assertTrue(denied.message.contains("access_denied"))
        assertNull(f.complete(mapOf("code" to "x", "state" to "y")).profileId) // pending already consumed
    }

    @Test fun unconfiguredProviderDoesNotStart() {
        val f = OidcFlow({ ProviderConfig("", "") }, { Endpoints("a", "b", "c") }, MemVault(key), MemProfiles())
        assertNull(f.begin(Provider.APPLE, null))
    }

    @Test fun idTokenFromAndroidAccountSheetUpdatesTheProfileWithoutNetwork() {
        val profiles = MemProfiles(); val f = flow(MemVault(key), profiles)
        val r = f.applyIdToken(Provider.GOOGLE, "${b64("{}")}.${b64(idTokenClaims)}.sig", null)
        assertEquals(Account("Google", "Ada Lovelace", "ada@example.test"), profiles.accounts[r.profileId]); assertTrue(tokenRequests.isEmpty())
        assertNull(f.applyIdToken(Provider.GOOGLE, "garbage", null).profileId)
    }
}
