package io.github.mackdex.browser.ui

import android.app.Activity
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

/**
 * Android's own account sheet (Credential Manager) for choosing the Google account of a profile. It only exists when a Google *Web*
 * client ID is configured (`GOOGLE_WEB_CLIENT_ID` in oauth.properties); without one [available] is false and the UI shows no button for it.
 * This identifies the profile owner. It cannot sign the profile's web pages in: Android keeps this browser's cookie jar apart from Gmail's.
 */
class NativeCredentialManager(private val activity: () -> Activity?, private val webClientId: String) {
    val available: Boolean get() = webClientId.isNotBlank()

    /** [done] runs on the main thread: (ID token, message). The token is null when nothing was chosen or something failed. */
    fun pickGoogleAccount(done: (String?, String) -> Unit) {
        val act = activity() ?: return done(null, "No window to show the account sheet in")
        if (!available) return done(null, "Google sign-in is not configured")
        val option = GetGoogleIdOption.Builder().setFilterByAuthorizedAccounts(false).setServerClientId(webClientId).setAutoSelectEnabled(false).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        CredentialManager.create(act).getCredentialAsync(act, request, CancellationSignal(), ContextCompat.getMainExecutor(act),
            object : androidx.credentials.CredentialManagerCallback<GetCredentialResponse, GetCredentialException> {
                override fun onResult(result: GetCredentialResponse) {
                    val c = result.credential
                    if (c is CustomCredential && c.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                        val token = runCatching { GoogleIdTokenCredential.createFrom(c.data).idToken }.getOrNull()
                        if (token != null) done(token, "") else done(null, "Android returned an account this browser cannot read")
                    } else done(null, "Android returned an unsupported credential")
                }
                override fun onError(e: GetCredentialException) = done(null, when (e) {
                    is GetCredentialCancellationException -> "Cancelled"
                    is NoCredentialException -> "No Google account on this device is available to choose"
                    else -> "Android could not show the account sheet"
                })
            })
    }
}
