package io.github.mackweb.browser.ui

import android.content.Context

/**
 * What signing in and syncing report, in the user's language. The messages are made in English where they happen (some are compared,
 * and they also go to the log), and translated here when they are shown. One that is not listed is shown as it came.
 */
internal fun Context.accountMessage(english: String): String {
    ACCOUNT_MESSAGES[english]?.let { return getString(it) }
    SYNCED.matchEntire(english)?.let { return it.groupValues[1].toInt().let { n -> resources.getQuantityString(R.plurals.synced_bookmarks, n, n) } }
    for ((pattern, id) in ACCOUNT_PATTERNS) pattern.matchEntire(english)?.let { return getString(id, it.groupValues[1]) }
    return english
}

private val SYNCED = Regex("Synced (\\d+) bookmarks with Google Drive")

private val ACCOUNT_PATTERNS = listOf(
    Regex("Google Drive error (\\d+)") to R.string.drive_error,
    Regex("That Google account is already signed in on \u201C(.*)\u201D") to R.string.account_in_use,
    Regex("Signed in with Google as (.*)") to R.string.signed_in_as,
    Regex("Android could not open the Google account sheet \\((.*)\\)") to R.string.account_sheet_failed,
    Regex("Google sign-in failed \\((.*)\\)\\. If this keeps happening, update Google Play services\\.") to R.string.sign_in_failed,
)

private val ACCOUNT_MESSAGES = mapOf(
    "A sync is already running" to R.string.sync_running,
    "No window to ask Google for permission in" to R.string.sync_no_window,
    "Google rejected the sign-in. Sign in again and retry" to R.string.drive_rejected,
    "Google Drive refused access (is the Drive API enabled for this app's Google project?)" to R.string.drive_refused,
    "Could not reach Google Drive" to R.string.drive_unreachable,
    "Could not reach Google Drive." to R.string.drive_unreachable,
    "Google gave no access token" to R.string.drive_no_token,
    "Permission was not granted" to R.string.drive_not_granted,
    "Google's permission screen could not open. Try again." to R.string.drive_screen_failed,
    "Google could not authorise Drive access on this device" to R.string.drive_not_authorised,
    DriveSync.NEEDS_CONSENT to R.string.drive_needs_permission,
    "Google sign-in is not configured in this build" to R.string.sign_in_unavailable,
    "Google sign-in needs the browser window in front. Try again." to R.string.sign_in_needs_front,
    "Android returned an account this browser cannot read" to R.string.account_unreadable_type,
    "Signed in, but the profile could not be updated. Try again." to R.string.sign_in_not_saved,
    "Could not read the Google account" to R.string.account_unreadable,
    "That profile no longer exists" to R.string.profile_gone,
    "Google sign-in found no usable account. Check the account in Android Settings, then try again." to R.string.sign_in_no_account,
    "Google sign-in is not available here (Google Play services is missing or out of date)" to R.string.sign_in_no_play,
    "Tab sync is off" to R.string.tab_sync_off,
    "This device lost its sync key. Set up tab sync again." to R.string.tab_sync_key_lost,
    "Synced with your other devices" to R.string.synced_devices,
    "Tab sync was turned off: the synced data was deleted from another device" to R.string.tab_sync_turned_off,
)
