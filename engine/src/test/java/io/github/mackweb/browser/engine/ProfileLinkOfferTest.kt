package io.github.mackweb.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileLinkOfferTest {
    private fun offer(
        had: Boolean = false, has: Boolean = true, privateTab: Boolean = false, guest: Boolean = false, signedIn: Boolean = false,
        available: Boolean = true, declined: Boolean = false, offered: Boolean = false,
    ) = ProfileLinkOffer.shouldOffer(had, has, privateTab, guest, signedIn, available, declined, offered)

    @Test fun offeredWhenAWebSessionHasJustAppearedOnAnUnsignedProfile() { assertTrue(offer()) }
    @Test fun notForASessionThatWasAlreadyThere() { assertFalse(offer(had = true)) }
    @Test fun notWithoutASession() { assertFalse(offer(has = false)); assertFalse(offer(had = true, has = false)) }
    @Test fun neverInAPrivateTabOrGuest() { assertFalse(offer(privateTab = true)); assertFalse(offer(guest = true)) }
    @Test fun notWhenTheProfileAlreadyHasAnAccount() { assertFalse(offer(signedIn = true)) }
    @Test fun notWhenThisBuildCannotSignIn() { assertFalse(offer(available = false)) }
    @Test fun notAfterDontAskAndOnlyOnceARun() { assertFalse(offer(declined = true)); assertFalse(offer(offered = true)) }
    @Test fun onlyGooglesOwnSitesAreChecked() {
        for (h in listOf("google.com", "accounts.google.com", "MyAccount.Google.com", "mail.google.com", "www.youtube.com", "accounts.google.co.in")) assertTrue(h, ProfileLinkOffer.isGoogleHost(h))
        for (h in listOf("", "example.com", "google.com.evil.example", "notgoogle.com", "login.live.com")) assertFalse(h, ProfileLinkOffer.isGoogleHost(h))
    }
    @Test fun theWordingPromisesNoParticularAccount() {
        assertFalse(ProfileLinkOffer.TEXT.contains("this account", true)); assertFalse(ProfileLinkOffer.TEXT.contains("same account", true))
        assertTrue(ProfileLinkOffer.TEXT.length <= 60)
    }
}
