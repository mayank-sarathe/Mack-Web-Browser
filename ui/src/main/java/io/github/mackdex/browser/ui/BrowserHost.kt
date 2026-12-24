package io.github.mackdex.browser.ui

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

    /** Hides or shows the system bars for full-screen video. */
    fun setFullscreen(on: Boolean)

    /** Floats the window as Picture-in-Picture with this aspect ratio. False when the system refuses. */
    fun enterPictureInPicture(width: Int, height: Int): Boolean = false
}
