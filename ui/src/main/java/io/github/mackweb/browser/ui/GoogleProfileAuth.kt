package io.github.mackweb.browser.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.credentials.CredentialManagerCallback
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import org.json.JSONObject

/** What the profile needs from Google's ID token. */
data class GoogleClaims(val sub: String, val email: String, val name: String, val picture: String?)

object GoogleIdToken {
    /** Reads the claims of an ID token that Android's Credential Manager obtained for this app. Null when it is not a usable token. */
    fun parse(jwt: String): GoogleClaims? = try {
        val o = JSONObject(String(java.util.Base64.getUrlDecoder().decode(jwt.split('.')[1]), Charsets.UTF_8))
        val email = o.optString("email"); val sub = o.optString("sub")
        if (email.isBlank() || sub.isBlank()) null
        else GoogleClaims(sub, email, o.optString("name").ifBlank { email.substringBefore('@') }, o.optString("picture").takeIf { it.startsWith("https://") })
    } catch (_: Exception) { null }
}

sealed interface SignInOutcome {
    data class Success(val profileId: String, val message: String) : SignInOutcome
    /** The user closed the sheet; nothing to report. */
    data object Cancelled : SignInOutcome
    data class Failure(val message: String) : SignInOutcome
}

/**
 * The one way a profile gets a Google identity: Android's account sheet (Credential Manager), then the ID token's name, email and photo.
 * Nothing is scraped from web pages. Errors are never swallowed: each one is logged by type (no personal data) and, unless the user
 * cancelled, returned as a message that the UI shows.
 */
class GoogleProfileAuth(
    private val activity: () -> Activity?, private val webClientId: String, private val repo: ProfileRepository,
    private val avatars: AvatarLoader, private val log: (String) -> Unit = {},
) {
    val available: Boolean get() = webClientId.isNotBlank()

    /** [target] null creates a new profile for the account. [done] runs on the main thread. */
    fun signIn(target: String?, done: (SignInOutcome) -> Unit) {
        if (!available) return done(SignInOutcome.Failure("Google sign-in is not configured in this build")).also { log("sign-in refused: no web client id") }
        val act = activity() ?: return done(SignInOutcome.Failure("Google sign-in needs the browser window in front. Try again.")).also { log("sign-in refused: no activity") }
        // The sign-in-button flow: the one Google documents for a button. It can add an account and re-authorize one; the bottom sheet cannot.
        val option = GetSignInWithGoogleOption.Builder(webClientId).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        try {
            io.github.mackweb.browser.engine.PrivateLock.away.started(android.os.SystemClock.elapsedRealtime(), answers = false) // Google's account screen is Mack's own doing
            CredentialManager.create(act).getCredentialAsync(act, request, CancellationSignal(), ContextCompat.getMainExecutor(act),
                object : CredentialManagerCallback<GetCredentialResponse, GetCredentialException> {
                    override fun onResult(result: GetCredentialResponse) {
                        val c = result.credential
                        val token = if (c is CustomCredential && (c.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL || c.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_SIWG_CREDENTIAL)) runCatching { GoogleIdTokenCredential.createFrom(c.data).idToken }.getOrNull() else null
                        if (token == null) { log("credential not a Google ID token: ${c.type}"); done(SignInOutcome.Failure("Android returned an account this browser cannot read")) }
                        else done(try { applyToken(token, target) } catch (e: Exception) { log("binding the account failed: ${e.javaClass.simpleName}"); SignInOutcome.Failure("Signed in, but the profile could not be updated. Try again.") })
                    }
                    override fun onError(e: GetCredentialException) { log("credential error: ${e.javaClass.simpleName} type=${e.type} msg=${e.errorMessage}"); done(outcomeFor(e)) }
                })
        } catch (e: Exception) {
            log("credential manager failed: ${e.javaClass.simpleName}")
            done(SignInOutcome.Failure("Android could not open the Google account sheet (${e.javaClass.simpleName})"))
        }
    }

    /** Puts the account of [token] on [target] (or a new profile). Refuses an account another profile already has. */
    fun applyToken(token: String, target: String?): SignInOutcome {
        val c = GoogleIdToken.parse(token) ?: return SignInOutcome.Failure("Could not read the Google account").also { log("ID token unreadable") }
        repo.profileForEmail(c.email, target)?.let { return SignInOutcome.Failure("That Google account is already signed in on \u201c${it.name}\u201d") }
        val existing = target?.takeIf { repo.get(it) != null }
        val id = existing ?: repo.add(c.name).id
        return when (val r = repo.bindAccount(id, GoogleAccount(c.sub, c.email, c.name, c.picture))) {
            BindResult.Bound -> { avatars.download(id); SignInOutcome.Success(id, "Signed in with Google as ${c.email}") }
            is BindResult.Duplicate -> SignInOutcome.Failure("That Google account is already signed in on \u201c${r.ownerName}\u201d")
            BindResult.UnknownProfile -> SignInOutcome.Failure("That profile no longer exists")
        }
    }

    fun signOut(id: String) = repo.clearAccount(id, "user signed out")

    companion object {
        fun outcomeFor(e: GetCredentialException): SignInOutcome = when (e) {
            is GetCredentialCancellationException -> SignInOutcome.Cancelled
            is NoCredentialException -> SignInOutcome.Failure("Google sign-in found no usable account. Check the account in Android Settings, then try again.")
            is GetCredentialProviderConfigurationException -> SignInOutcome.Failure("Google sign-in is not available here (Google Play services is missing or out of date)")
            else -> SignInOutcome.Failure("Google sign-in failed (${e.javaClass.simpleName}). If this keeps happening, update Google Play services.")
        }

        /** The Activity behind [c], however many wrappers sit in between; null if there is none. */
        fun activityOf(c: Context?): Activity? { var x = c; while (x is ContextWrapper) { if (x is Activity) return x; x = x.baseContext }; return x as? Activity }
    }
}
