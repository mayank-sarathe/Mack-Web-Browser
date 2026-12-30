package io.github.mackweb.browser.ui

/** What the browser chrome needs from the Activity that hosts it. */
interface BrowserHost {
    fun hasPermission(permission: String): Boolean

    /** Shows the Android permission dialog (the user answers it). [done] gets true only if every permission was granted. */
    fun requestPermissions(permissions: Array<String>, done: (Boolean) -> Unit)

    /** Opens the system document picker. [result] gets content URIs, or null if the user cancelled. */
    fun pickFiles(mimeTypes: List<String>, multiple: Boolean, result: (List<String>?) -> Unit)

    /** Opens the system "save as" picker; [result] gets the content URI to write to, or null if cancelled. */
    fun saveFile(name: String, mime: String, result: (String?) -> Unit)

    /** Launches Android's screen-capture consent screen for the standalone screen share. [result] gets the result code and data. */
    fun requestScreenCapture(intent: android.content.Intent, result: (Int, android.content.Intent?) -> Unit) = result(android.app.Activity.RESULT_CANCELED, null)

    /** Starts any Android screen and returns its result (used for the folder picker). Same plumbing as [requestScreenCapture]. */
    fun startForResult(intent: android.content.Intent, result: (Int, android.content.Intent?) -> Unit) = requestScreenCapture(intent, result)

    /** Android's default-browser role: whether this device has it, and whether Mack holds it. */
    fun browserRole(): Pair<Boolean, Boolean> = false to false

    /** Shows Android's own "set as default browser" question. Only ever called from the user's tap on that button. [done] gets whether Mack holds the role afterwards. */
    fun requestBrowserRole(done: (Boolean) -> Unit) = done(false)

    /** Hides or shows the system bars for full-screen video. */
    fun setFullscreen(on: Boolean)

    /** Floats the window as Picture-in-Picture with this aspect ratio and its video buttons. False when the system refuses. */
    fun enterPictureInPicture(width: Int, height: Int, playing: Boolean): Boolean = false

    /** The floating window's Play or Pause button follows the video. */
    fun updatePictureInPicture(width: Int, height: Int, playing: Boolean) {}

    /** False once the screen is off: a floating window that stops then was locked away, not closed. */
    fun isScreenOn(): Boolean = true

    /** Whether this window is the one in use (resumed). */
    fun isInFront(): Boolean = true
}
