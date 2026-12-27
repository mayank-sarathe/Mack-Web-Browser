package io.github.mackweb.browser.engine

/**
 * After the user signs in to Google on the web, the browser offers to sign its own profile in too. The two are separate: the
 * browser cannot know which account the web page used (nothing is read from Google's pages), it only sees that a Google web
 * session now exists where there was none. The offer leads to Android's own account sheet, where the user picks the account.
 */
object ProfileLinkOffer {
    const val TEXT = "Sign in to your Mack profile too?"
    const val YES = "Sign in"
    const val NO = "Don\u2019t ask"

    /** Google's own sites: the only pages after which the question is worth checking. */
    fun isGoogleHost(host: String): Boolean {
        val h = host.lowercase()
        return h == "google.com" || h.endsWith(".google.com") || h == "youtube.com" || h.endsWith(".youtube.com") || SafeHosts.needsDeviceIdentity(h)
    }

    /**
     * True when a web session is found that was not there at the last look in this run ([hadSession] false, [hasSession] true:
     * a sign-in just finished, or it is the first Google page of the run) in an ordinary tab of a profile that has no Google
     * account yet. Never in Guest or a private tab, never after "Don't ask", and once per run of the app.
     */
    fun shouldOffer(
        hadSession: Boolean, hasSession: Boolean, privateTab: Boolean, guest: Boolean, profileSignedIn: Boolean,
        signInAvailable: Boolean, declined: Boolean, offeredThisRun: Boolean,
    ): Boolean = !hadSession && hasSession && !privateTab && !guest && !profileSignedIn && signInAvailable && !declined && !offeredThisRun
}
