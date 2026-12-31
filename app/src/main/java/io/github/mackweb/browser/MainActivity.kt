package io.github.mackweb.browser

import io.github.mackweb.browser.ui.PIP_BACK
import io.github.mackweb.browser.ui.PIP_FORWARD
import io.github.mackweb.browser.ui.PIP_PLAY_PAUSE
import io.github.mackweb.browser.ui.R as UiR
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.content.pm.PackageManager
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import io.github.mackweb.browser.engine.LaunchAction
import io.github.mackweb.browser.engine.MackDexLaunch
import io.github.mackweb.browser.engine.PrivateLock
import io.github.mackweb.browser.engine.webview.WebViewEngine
import io.github.mackweb.browser.screenshare.MackDexPresence
import io.github.mackweb.browser.shields.NativeShields
import io.github.mackweb.browser.shields.ShieldsRequestFilter
import io.github.mackweb.browser.userscripts.UserscriptStore
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.mackweb.browser.ui.BrowserHost
import io.github.mackweb.browser.ui.GpuWatch
import io.github.mackweb.browser.ui.BrowserComponent
import io.github.mackweb.browser.ui.BrowserView
import io.github.mackweb.browser.ui.TodoReminderCenter

private const val PIP_ACTION = "io.github.mackweb.browser.PIP"
private const val PIP_CODE = "code"

class MainActivity : AppCompatActivity(), BrowserHost {
    private lateinit var browser: BrowserView
    private var permissionDone: ((Boolean) -> Unit)? = null
    private val waiting = ArrayDeque<Pair<Array<String>, (Boolean) -> Unit>>() // a page may ask for camera and mic separately
    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val done = permissionDone; permissionDone = null
        done?.invoke(result.values.all { it })
        if (permissionDone == null) waiting.removeFirstOrNull()?.let { requestPermissions(it.first, it.second) }
    }

    override fun isInFront() = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)

    override fun hasPermission(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    override fun requestPermissions(permissions: Array<String>, done: (Boolean) -> Unit) {
        if (permissionDone != null) { waiting.add(Pair(permissions, done)); return }
        permissionDone = done
        permissionLauncher.launch(permissions)
    }

    /**
     * Mack is about to open a screen of its own that reports back (file chooser, folder picker, Android's capture or default-browser
     * question). "Lock private tabs" does not lock for the stop this causes; [ownScreenClosed] ends it. See PrivateLock.Away.
     */
    private fun ownScreenOpens() = PrivateLock.away.started(android.os.SystemClock.elapsedRealtime())
    private fun ownScreenClosed() { if (::browser.isInitialized) browser.onOwnScreenResult() }

    override fun requestScreenCapture(intent: Intent, result: (Int, Intent?) -> Unit) {
        io.github.mackweb.browser.screenshare.CaptureRequestActivity.request(this, intent) { code, data -> ownScreenClosed(); result(code, data) }
        ownScreenOpens() // after the call: it first answers a question that was still open, which would end this one's allowance
    }

    private var startedDone: ((Int, Intent?) -> Unit)? = null
    private val starter = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r -> ownScreenClosed(); startedDone?.invoke(r.resultCode, r.data); startedDone = null }

    override fun startForResult(intent: Intent, result: (Int, Intent?) -> Unit) {
        startedDone?.invoke(RESULT_CANCELED, null) // a second request replaces the first
        startedDone = result
        ownScreenOpens()
        try { starter.launch(intent) } catch (e: Exception) { PrivateLock.away.left(); throw e }
    }

    private val roles get() = getSystemService(android.app.role.RoleManager::class.java)

    override fun browserRole(): Pair<Boolean, Boolean> {
        val rm = roles ?: return false to false
        val available = rm.isRoleAvailable(android.app.role.RoleManager.ROLE_BROWSER)
        return available to (available && rm.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER))
    }

    /** Android's own question. Reached only from a button the user taps (the setup guide's extras, Settings > About, the ⋮ menu, the once-a-day question). */
    override fun requestBrowserRole(done: (Boolean) -> Unit) {
        val rm = roles
        if (rm == null || !rm.isRoleAvailable(android.app.role.RoleManager.ROLE_BROWSER)) { done(false); return }
        if (rm.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER)) { done(true); return }
        val asked = android.os.SystemClock.elapsedRealtime()
        startForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_BROWSER)) { code, _ ->
            val held = code == RESULT_OK || rm.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER)
            // After earlier refusals Android answers at once without showing its question: its Default apps screen is then the way that is left.
            if (!held && android.os.SystemClock.elapsedRealtime() - asked < 400) try { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) } catch (_: Exception) {}
            done(held)
        }
    }

    private var filesDone: ((List<String>?) -> Unit)? = null
    private val filePicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> filesPicked(uris) }
    private val oneFilePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> filesPicked(listOfNotNull(uri)) }

    private fun filesPicked(uris: List<android.net.Uri>) {
        ownScreenClosed()
        val done = filesDone; filesDone = null
        done?.invoke(uris.takeIf { it.isNotEmpty() }?.map { it.toString() })
    }

    override fun pickFiles(mimeTypes: List<String>, multiple: Boolean, result: (List<String>?) -> Unit) {
        filesDone?.invoke(null) // a second request replaces the first
        filesDone = result
        val types = mimeTypes.flatMap { it.split(',') }.map { it.trim() }.filter { it.contains('/') }.ifEmpty { listOf("*/*") }
        ownScreenOpens()
        try { (if (multiple) filePicker else oneFilePicker).launch(types.toTypedArray()) } catch (e: Exception) { PrivateLock.away.left(); throw e }
    }

    private var saveDone: ((String?) -> Unit)? = null
    private var saveMime = "*/*"
    private val saver = registerForActivityResult(object : ActivityResultContracts.CreateDocument("*/*") {
        override fun createIntent(context: android.content.Context, input: String) = super.createIntent(context, input).setType(saveMime)
    }) { uri -> ownScreenClosed(); saveDone?.invoke(uri?.toString()); saveDone = null }

    override fun saveFile(name: String, mime: String, result: (String?) -> Unit) {
        saveDone?.invoke(null); saveDone = result; saveMime = mime
        ownScreenOpens()
        try { saver.launch(name) } catch (e: Exception) { PrivateLock.away.left(); throw e }
    }

    override fun setFullscreen(on: Boolean) {
        val c = WindowInsetsControllerCompat(window, window.decorView)
        window.attributes = window.attributes.also { it.layoutInDisplayCutoutMode = if (on) android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS else android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT }
        if (on) { c.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars()); c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE }
        else c.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
    }

    override fun enterPictureInPicture(width: Int, height: Int, playing: Boolean): Boolean = try {
        enterPictureInPictureMode(pipParams(width, height, playing))
    } catch (_: Exception) { false }

    override fun updatePictureInPicture(width: Int, height: Int, playing: Boolean) {
        try { setPictureInPictureParams(pipParams(width, height, playing)) } catch (_: Exception) {}
    }

    override fun isScreenOn(): Boolean = getSystemService(android.os.PowerManager::class.java).isInteractive

    private fun pipParams(width: Int, height: Int, playing: Boolean): android.app.PictureInPictureParams {
        val w = width.coerceAtLeast(1); val h = height.coerceAtLeast(1)
        // Android only accepts ratios between 1:2.39 and 2.39:1.
        val ratio = (w.toFloat() / h).coerceIn(0.42f, 2.39f)
        fun button(code: Int, icon: Int, label: Int) = android.app.RemoteAction(
            android.graphics.drawable.Icon.createWithResource(this, icon), getString(label), getString(label),
            android.app.PendingIntent.getBroadcast(this, code, android.content.Intent(PIP_ACTION).setPackage(packageName).putExtra(PIP_CODE, code),
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT))
        return android.app.PictureInPictureParams.Builder()
            .setAspectRatio(android.util.Rational((ratio * 1000).toInt(), 1000))
            .setActions(listOf(
                button(PIP_BACK, android.R.drawable.ic_media_rew, UiR.string.pip_back),
                button(PIP_PLAY_PAUSE, if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play, if (playing) UiR.string.pause else UiR.string.pip_play),
                button(PIP_FORWARD, android.R.drawable.ic_media_ff, UiR.string.pip_forward)))
            .build()
    }

    /** The floating window's buttons. Registered for Mack alone. */
    private val pipButtons = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: android.content.Intent) {
            if (::browser.isInitialized) browser.onPipAction(intent.getIntExtra(PIP_CODE, 0))
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::browser.isInitialized) browser.onLanguageApplied()
    }

    override fun onUserLeaveHint() { super.onUserLeaveHint(); if (::browser.isInitialized) browser.onUserLeaveHint() }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (::browser.isInitialized) browser.onPictureInPictureModeChanged(isInPictureInPictureMode)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidx.core.content.ContextCompat.registerReceiver(this, pipButtons, android.content.IntentFilter(PIP_ACTION), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        val shields = ShieldsRequestFilter(this)
        val engine = WebViewEngine(this, shields, BrowserComponent.bridges(), io.github.mackweb.browser.ui.earlyPageScripts(this),
            keepPrivate = io.github.mackweb.browser.ui.PrivateSessionStore.keepsData(this))
        browser = BrowserComponent(this, engine, this, shields, UserscriptStore(this)).build()
        browser.setGoogleWebClientId(BuildConfig.OAUTH_GOOGLE_WEB_CLIENT_ID)
        setContentView(browser)
        ViewCompat.setOnApplyWindowInsetsListener(browser) { v, insets ->
            // systemBars + cutout + keyboard, plus tappable elements (a 3-button nav bar or a floating dock that takes taps) so the Touch bottom bar is never under them
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime() or WindowInsetsCompat.Type.tappableElement())
            v.updatePadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Leaving does not end the activity: Back has to be Mack's again when the user returns.
                if (!browser.handleBack()) { isEnabled = false; onBackPressedDispatcher.onBackPressed(); isEnabled = true }
            }
        })
        ContextCompat.registerReceiver(this, screenOff, android.content.IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
        val dex = fromMackDex(intent)
        browser.setLaunchContext(dex, if (dex) intent.getStringExtra(EXTRA_LAYOUT) else null)
        // Reopened from Recents, a link or a shared text would be opened or searched again.
        val replayed = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        val fresh = savedInstanceState == null && !replayed
        browser.start(if (fresh) intent else null, if (fresh) launchAction(intent) else null)
        // reopening from Recents replays the old intent: that is not a tap on a reminder
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) openReminder(intent)
        Log.i(TAG, "engine=${engine.name} shields=${NativeShields.version()} mackdexTrusted=${MackDexPresence.isMackDexTrusted(this)}")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (fromMackDex(intent)) browser.setLaunchContext(true, intent.getStringExtra(EXTRA_LAYOUT))
        val launch = launchAction(intent)
        if (launch != null) { if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) browser.openLaunchAction(launch) }
        else if (!openReminder(intent)) browser.handleIntent(intent)
    }

    /**
     * Whether [delivered] really came from MackDex ([MackDexLaunch]). `getReferrer()` believes a referrer the sender wrote into the
     * intent before what Android recorded, so those extras are removed first, from this intent and from the one it was started with.
     */
    private fun fromMackDex(delivered: Intent): Boolean {
        try {
            for (i in listOf(intent, delivered)) { i.removeExtra(Intent.EXTRA_REFERRER); i.removeExtra(Intent.EXTRA_REFERRER_NAME) }
        } catch (_: RuntimeException) { return false } // extras that cannot be read
        return MackDexLaunch.matches(MackDexPresence.isMackDexTrusted(this), referrer?.toString())
    }

    /**
     * What the search widget or a launcher shortcut asks for. It counts only through the non-exported alias, and nothing but the
     * action is read, so another app cannot use this to open a tab, the camera or an address.
     */
    private fun launchAction(intent: Intent): LaunchAction? =
        if (intent.component?.className == LaunchActivity.ENTRY) LaunchAction.parse(intent.action) else null

    /** A tap on a To-Do reminder, which can only come through the non-exported alias. */
    private fun openReminder(intent: Intent): Boolean {
        if (intent.component?.className != TodoReminderCenter.ENTRY) return false
        browser.openTodo(intent.getStringExtra(TodoReminderCenter.EXTRA_PROFILE) ?: return false)
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = browser.handleKey(event) || super.dispatchKeyEvent(event)
    override fun onTrimMemory(level: Int) { super.onTrimMemory(level); browser.onTrimMemory(level) }
    override fun onPause() { browser.onPause(isInPictureInPictureMode); super.onPause() }
    override fun onStop() { browser.onStop(); super.onStop() }
    override fun onResume() {
        super.onResume(); browser.onResume()
        // Back in the browser with the capture question left behind (Home was pressed on it): answer it, so the page is not left waiting.
        window.decorView.postDelayed({
            if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) io.github.mackweb.browser.screenshare.CaptureRequestActivity.dropIfLeft()
        }, 2000)
    }
    override fun onStart() { super.onStart(); GpuWatch.listen { browser.offerGraphicsRestart(::restartProcess) } }
    override fun onDestroy() { try { unregisterReceiver(screenOff) } catch (_: Exception) {}; try { unregisterReceiver(pipButtons) } catch (_: Exception) {}; GpuWatch.listen(null); browser.destroy(); super.onDestroy() }

    /** The screen going dark locks the private tabs even while a screen Mack opened itself (a file chooser, say) is still in front. */
    private val screenOff = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) { if (::browser.isInitialized) browser.onScreenOff() }
    }

    /** A new process is the only way back from a failed graphics driver: the WebView's GPU thread lives in this one. */
    private fun restartProcess() {
        startActivity(Intent.makeRestartActivityTask(componentName))
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    private companion object { const val TAG = "MackWebBrowser"; const val EXTRA_LAYOUT = "io.github.mackdex.extra.LAYOUT" }
}
