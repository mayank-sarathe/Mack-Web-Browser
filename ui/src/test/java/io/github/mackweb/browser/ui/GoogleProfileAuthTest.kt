package io.github.mackweb.browser.ui

import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.NoCredentialException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64

class GoogleProfileAuthTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun b64(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
    private fun jwt(email: String, sub: String = "s1", name: String = "Ada Lovelace", pic: String = "https://example.test/a=s96-c") =
        "${b64("{}")}.${b64("""{"sub":"$sub","email":"$email","name":"$name","picture":"$pic"}""")}.sig"

    private val fetched = ArrayList<String>()
    private fun setup(): Triple<ProfileRepository, GoogleProfileAuth, AvatarLoader> {
        val repo = ProfileRepository(FileProfileStorage(File(tmp.root, "profiles.json")), tmp.root)
        val avatars = AvatarLoader(repo, fetch = { fetched += it; ByteArray(400) }, valid = { true }, runInBackground = { it() }, onMain = { it() })
        return Triple(repo, GoogleProfileAuth({ null }, "web-client", repo, avatars), avatars)
    }

    @Test fun tokenClaimsAreRead() {
        val c = GoogleIdToken.parse(jwt("ada@example.test"))!!
        assertEquals("s1", c.sub); assertEquals("ada@example.test", c.email); assertEquals("Ada Lovelace", c.name); assertEquals("https://example.test/a=s96-c", c.picture)
        assertEquals("pat", GoogleIdToken.parse("${b64("{}")}.${b64("""{"sub":"s","email":"pat@example.test"}""")}.x")!!.name)
        assertNull(GoogleIdToken.parse("not a token")); assertNull(GoogleIdToken.parse("${b64("{}")}.${b64("{}")}.x"))
        assertNull(GoogleIdToken.parse(jwt("a@b.test", pic = "http://insecure")) ?.picture)
    }

    @Test fun signInCreatesAProfileOrFillsTheGivenOne() {
        val (repo, auth, _) = setup()
        val made = auth.applyToken(jwt("ada@example.test"), null) as SignInOutcome.Success
        assertEquals("Ada Lovelace", repo.get(made.profileId)?.name); assertEquals(1, fetched.size); assertTrue(repo.avatarFile(made.profileId).length() > 0)
        val work = repo.add("Work")
        val r = auth.applyToken(jwt("bob@example.test", sub = "s2", name = "Bob"), work.id) as SignInOutcome.Success
        assertEquals(work.id, r.profileId); assertEquals("bob@example.test", repo.get(work.id)?.account?.email); assertEquals("Work", repo.get(work.id)?.name)
    }

    @Test fun theSameAccountIsRefusedOnAnotherProfileWithoutCreatingAnything() {
        val (repo, auth, _) = setup()
        val first = auth.applyToken(jwt("ada@example.test"), null) as SignInOutcome.Success
        val two = repo.add("Two"); val before = repo.all().size
        val r1 = auth.applyToken(jwt("ada@example.test"), two.id); val r2 = auth.applyToken(jwt("ada@example.test"), null)
        assertTrue((r1 as SignInOutcome.Failure).message.contains("Ada Lovelace")); assertTrue(r2 is SignInOutcome.Failure)
        assertNull(repo.get(two.id)?.account); assertEquals(before, repo.all().size)
        assertTrue(auth.applyToken(jwt("ada@example.test"), first.profileId) is SignInOutcome.Success) // the owner may sign in again
    }

    @Test fun signOutClearsOnlyThatProfile() {
        val (repo, auth, _) = setup()
        val a = (auth.applyToken(jwt("ada@example.test"), null) as SignInOutcome.Success).profileId
        val b = (auth.applyToken(jwt("bob@example.test", sub = "s2", name = "Bob"), null) as SignInOutcome.Success).profileId
        auth.signOut(a)
        assertNull(repo.get(a)?.account); assertFalse(repo.avatarFile(a).exists()); assertNotNull(repo.get(b)?.account); assertTrue(repo.avatarFile(b).exists())
    }

    @Test fun everyCredentialErrorBecomesAMessageExceptCancel() {
        assertEquals(SignInOutcome.Cancelled, GoogleProfileAuth.outcomeFor(GetCredentialCancellationException("x")))
        assertTrue((GoogleProfileAuth.outcomeFor(NoCredentialException("x")) as SignInOutcome.Failure).message.contains("no usable account"))
        assertEquals(SignInOutcome.Cancelled, GoogleProfileAuth.outcomeFor(androidx.credentials.exceptions.GetCredentialCancellationException("activity is cancelled by the user.")))
        assertTrue((GoogleProfileAuth.outcomeFor(androidx.credentials.exceptions.GetCredentialCancellationException("[16] Account reauth failed.")) as SignInOutcome.Failure).message.contains("Code 16"))
        assertTrue((GoogleProfileAuth.outcomeFor(GetCredentialProviderConfigurationException("x")) as SignInOutcome.Failure).message.contains("Play services"))
    }

    @Test fun signInWithoutAWindowOrConfigurationSaysWhy() {
        val (repo, auth, avatars) = setup(); var out: SignInOutcome? = null
        auth.signIn(null) { out = it }; assertTrue((out as SignInOutcome.Failure).message.contains("window"))
        GoogleProfileAuth({ null }, "", repo, avatars).signIn(null) { out = it }; assertTrue((out as SignInOutcome.Failure).message.contains("not configured"))
    }
}

class AvatarLoaderTest {
    @get:Rule val tmp = TemporaryFolder()
    private val acct = GoogleAccount("s", "ada@example.test", "Ada", "https://example.test/a=s96-c")

    @Test fun policyDownloadsOnlyAMissingSecurePhotoAtTheRightSize() {
        assertTrue(AvatarPolicy.needsDownload(acct, 0)); assertFalse(AvatarPolicy.needsDownload(acct, 900))
        assertFalse(AvatarPolicy.needsDownload(null, 0)); assertFalse(AvatarPolicy.needsDownload(acct.copy(photoUrl = "http://x"), 0)); assertFalse(AvatarPolicy.needsDownload(acct.copy(photoUrl = null), 0))
        assertEquals("https://example.test/a=s256-c", AvatarPolicy.sized(acct.photoUrl!!))
    }

    @Test fun aFailedDownloadIsRetriedLaterAndRefreshesTheUiOnSuccess() {
        val repo = ProfileRepository(FileProfileStorage(File(tmp.root, "profiles.json")), tmp.root)
        val p = repo.add("A"); repo.bindAccount(p.id, acct)
        var online = false; var refreshed = 0; val tried = ArrayList<String>()
        repo.avatarChanged = { refreshed++ }
        val loader = AvatarLoader(repo, fetch = { tried += it; if (online) ByteArray(500) else throw java.io.IOException("offline") }, valid = { true }, runInBackground = { it() }, onMain = { it() })
        loader.retryMissing()                         // offline at sign-in
        assertEquals(1, tried.size); assertFalse(repo.avatarFile(p.id).exists()); assertEquals(0, refreshed)
        online = true; loader.retryMissing()          // next launch / network back
        assertEquals(2, tried.size); assertTrue(repo.avatarFile(p.id).length() > 0); assertEquals(1, refreshed)
        loader.retryMissing(); assertEquals(2, tried.size) // nothing more to fetch
    }

    @Test fun anUnusablePictureLeavesNoFile() {
        val repo = ProfileRepository(FileProfileStorage(File(tmp.root, "profiles.json")), tmp.root)
        val p = repo.add("A"); repo.bindAccount(p.id, acct)
        AvatarLoader(repo, fetch = { ByteArray(500) }, valid = { false }, runInBackground = { it() }, onMain = { it() }).download(p.id)
        assertFalse(repo.avatarFile(p.id).exists())
    }
}
