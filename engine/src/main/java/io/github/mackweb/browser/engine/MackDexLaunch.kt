package io.github.mackweb.browser.engine

/**
 * Whether a launch is MackDex's. MackDex starts Mack itself and adds only its layout name, but any app can add the same name or call
 * itself MackDex in a referrer extra. So neither counts: only the sender that Android recorded does, and only while the installed
 * MackDex is signed like Mack. It decides the look of the window, nothing else; nothing may be allowed because of it.
 */
object MackDexLaunch {
    const val PACKAGE = "io.github.mackdex"

    /**
     * [recordedReferrer] is `Activity.getReferrer()` read after the sender's own referrer extras were taken out of the intent: then it
     * can only be `android-app://` plus the package Android saw making the call.
     */
    fun matches(mackDexTrusted: Boolean, recordedReferrer: String?): Boolean = mackDexTrusted && recordedReferrer == "android-app://$PACKAGE"
}
