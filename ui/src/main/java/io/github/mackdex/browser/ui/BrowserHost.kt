package io.github.mackdex.browser.ui

/** What the browser chrome needs from the Activity that hosts it. */
interface BrowserHost {
    fun hasPermission(permission: String): Boolean

    /** Shows the Android permission dialog (the user answers it). [done] gets true only if every permission was granted. */
    fun requestPermissions(permissions: Array<String>, done: (Boolean) -> Unit)
}
