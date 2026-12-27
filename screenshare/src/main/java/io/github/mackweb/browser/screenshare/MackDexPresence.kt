package io.github.mackweb.browser.screenshare

import android.content.Context
import android.content.pm.PackageManager

/** Whether the MackDex desktop shell is on this device, for desktop layout and status. Screen sharing does not use it. */
object MackDexPresence {
    private const val MACKDEX_PACKAGE = "io.github.mackdex"

    fun isMackDexInstalled(context: Context): Boolean = try { context.packageManager.getPackageInfo(MACKDEX_PACKAGE, 0); true } catch (_: Exception) { false }

    /** True if MackDex is installed and signed with the same certificate as this app. */
    fun isMackDexTrusted(context: Context): Boolean = try {
        context.packageManager.checkSignatures(context.packageName, MACKDEX_PACKAGE) == PackageManager.SIGNATURE_MATCH
    } catch (_: Exception) { false }
}
