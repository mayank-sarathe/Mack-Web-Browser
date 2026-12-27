package io.github.mackweb.browser.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.SharedPreferences
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.PasscodeHash
import io.github.mackweb.browser.engine.PrivateLock

/** What Settings > Privacy shows and changes about the private-tab lock. Every change that weakens it asks for the passcode itself. */
interface PrivateLockSettings {
    val on: Boolean
    /** This device has a fingerprint or a face enrolled that Mack may ask for. */
    val biometricAvailable: Boolean
    val biometric: Boolean
    /** Asks for a new passcode twice. [done] runs after either outcome, so the switch can be redrawn. */
    fun turnOn(done: () -> Unit)
    fun turnOff(done: () -> Unit)
    fun changePasscode(done: () -> Unit)
    fun setBiometric(on: Boolean, done: () -> Unit)
    /** The way out of a forgotten passcode: closes every private tab (their data is deleted) and removes the lock. */
    fun reset(done: () -> Unit)
}

/**
 * "Lock private tabs" on the device: keeps the salted hash (never the passcode) in the browser's private preferences, hides locked
 * private tabs, draws the lock screen over the window, and asks for the passcode or a fingerprint. The decisions are
 * [PrivateLock]'s; this class only carries them out.
 */
class PrivateTabLock(
    private val context: Context, private val theme: ChromeTheme, private val prefs: SharedPreferences, private val model: TabsModel,
    private val tabs: TabController, private val profiles: ProfileRepository, private val signals: UiSignals,
) : PrivateLockSettings {
    private val kit get() = theme.kit
    private val session = PrivateLock.Session()
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "mdx-private-lock").apply { isDaemon = true } }
    private val activity: Activity? get() = GoogleProfileAuth.activityOf(context)

    /** Set by the chrome: closes menus, panels, the tab grid and anything else that could be showing a private tab. */
    var closeOverlays: () -> Unit = {}
    /** Set by the chrome: the tab grid is open. */
    var gridOpen: () -> Boolean = { false }
    /** Set by the chrome: its root view, which is taken out of focus and TalkBack while the lock screen covers it. */
    var chromeRoot: () -> View? = { null }

    // ---- what is kept ----

    private var record: String?
        get() = prefs.getString(PrefKeys.PRIVATE_LOCK_HASH, null)
        set(v) { prefs.edit().apply { if (v == null) remove(PrefKeys.PRIVATE_LOCK_HASH) else putString(PrefKeys.PRIVATE_LOCK_HASH, v) }.apply() }
    /** Time since the device started: unlike the wall clock, the user cannot set it forward to end a wait. */
    private fun now() = android.os.SystemClock.elapsedRealtime()
    /** Which start of the device [now] belongs to. A restart begins [now] again from zero, and then the whole wait starts over. */
    private fun boot(): Long = try { android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.BOOT_COUNT).toLong() } catch (_: Exception) { 0L }
    private var attempts: PrivateLock.Attempts
        get() {
            val kept = PrivateLock.Attempts(prefs.getInt(PrefKeys.PRIVATE_LOCK_FAILS, 0), prefs.getLong(PrefKeys.PRIVATE_LOCK_RETRY_AT, 0), prefs.getLong(PrefKeys.PRIVATE_LOCK_BOOT, -1))
            // Measured in an earlier start of the device (or never measured): the full wait of this count begins now, and is written down so it runs out.
            return kept.rebased(now(), boot()).also { if (it != kept && kept.failures > 0) attempts = it }
        }
        // commit, not apply: a wrong try must be on disk before its answer is shown, so ending the app cannot hand the try back
        set(v) { prefs.edit().putInt(PrefKeys.PRIVATE_LOCK_FAILS, v.failures).putLong(PrefKeys.PRIVATE_LOCK_RETRY_AT, v.retryAtMs).putLong(PrefKeys.PRIVATE_LOCK_BOOT, v.bootId).commit() }

    override val on: Boolean get() = PasscodeHash.isValid(record)
    override val biometric: Boolean get() = on && prefs.getBoolean(PrefKeys.PRIVATE_LOCK_BIOMETRIC, false)
    override val biometricAvailable: Boolean
        get() = try {
            context.getSystemService(BiometricManager::class.java)?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
        } catch (_: Exception) { false }

    // ---- state ----

    private fun privateTabs() = if (profiles.isGuest) 0 else model.tabs.count { it.isPrivate }
    val locked: Boolean get() = session.locked
    /** True while this tab's title, icon and picture must stay out of sight and its page is covered by the lock screen. */
    fun hides(tab: EngineTab): Boolean = session.hides(tab.isPrivate) && !profiles.isGuest
    /** Set by the composition root: this tab is in a call or sharing the screen. */
    var inCall: (EngineTab) -> Boolean = { false }
    /** True for a locked tab whose page goes on running under the lock screen, because it is in a call or sharing the screen. */
    fun keepsRunning(tab: EngineTab): Boolean = hides(tab) && inCall(tab)
    /** Set by the composition root: a screen share is going on. */
    var sharing: () -> Boolean = { false }
    /**
     * True while this tab's page must also be taken off the screen and paused. A locked tab in a call or sharing the screen is not:
     * the meeting goes on under the lock screen, which still covers it, and its title and picture stay hidden.
     */
    fun hidesPage(tab: EngineTab): Boolean = !profiles.isGuest && session.hidesPage(tab.isPrivate, inCall(tab))

    /** A call or a screen share began or ended: a locked tab whose call is over is paused and hidden like the rest. */
    fun liveChanged() {
        if (session.locked) { model.tabs.filter { hidesPage(it) && !it.isSleeping }.forEach { it.onPause() }; signals.layoutPanes() }
        sync()
    }
    val coverShown: Boolean get() = cover?.parent != null

    /** Mack was left (Activity.onStop). */
    fun onLeave() {
        val was = session.locked
        session.onLeave(on, profiles.isGuest, privateTabs())
        if (session.locked && !was) {
            closeOverlays()
            // A locked tab is not shown beside a normal one: the split ends, and the tab that stays is the one that was in use.
            model.split?.takeIf { hides(it) || model.current?.let(::hides) == true }?.let { model.split = null }
            model.tabs.filter { hidesPage(it) && !it.isSleeping }.forEach { it.onPause() }
            apply()
        }
    }

    /** New private tab while they are locked: the passcode first. True when [retry] was taken over. */
    fun gate(retry: () -> Unit): Boolean {
        sync()
        if (!session.asksBeforeNewPrivateTab || !on) return false
        unlock(retry); return true
    }

    /** Redraws everything that shows tabs. */
    private fun apply() { signals.layoutPanes(); signals.refreshStrip(); sync() }

    private var secure = false
    private var syncing = false

    /** Cheap and safe to call on every tab or layout change: keeps the lock screen and the window's secure flag in step with the tabs. */
    fun sync() {
        if (syncing) return
        syncing = true
        try {
            val n = privateTabs()
            val was = session.locked
            session.onTabs(n, dataLeft = tabs.privateDataLeft && !profiles.isGuest)
            if (was && !session.locked) signals.ui.post { signals.layoutPanes(); signals.refreshStrip() }
            val front = model.current?.isPrivate == true || model.split?.isPrivate == true
            // The user's own screen share is not blacked out while the private tabs are unlocked: they chose to show the screen, and are told once.
            val shared = sharing()
            val want = session.secureWindow(on, profiles.isGuest, front, gridOpen(), n, shared)
            if (session.warnsShare(on, profiles.isGuest, front, gridOpen(), n, shared)) signals.toast(PrivateLock.SHARE_WARNING)
            if (want != secure) {
                secure = want
                activity?.window?.let { if (want) it.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else it.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
            }
            val cur = model.current
            if (cur != null && hides(cur)) showCover() else hideCover()
        } finally { syncing = false }
    }

    // ---- the lock screen ----

    private var cover: View? = null
    private var coverDark: Boolean? = null
    private var rootA11y = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    private var rootFocus = ViewGroup.FOCUS_BEFORE_DESCENDANTS

    private fun showCover() {
        val a = activity ?: return
        if (cover?.parent != null && coverDark == theme.dark) return
        hideCover()
        val k = kit
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(k.dp(24), k.dp(24), k.dp(24), k.dp(24)) }
        box.addView(k.icon("lock", k.accent, 44).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO })
        box.addView(k.text(PrivateLock.LOCKED_TITLE, 22f, k.ink, true).apply { gravity = Gravity.CENTER; setPadding(0, k.dp(14), 0, 0); isAccessibilityHeading = true })
        box.addView(k.text(PrivateLock.LOCKED_BODY, 14f, k.mute).apply { gravity = Gravity.CENTER; setPadding(0, k.dp(8), 0, k.dp(20)) })
        val unlock = k.smallButton(PrivateLock.UNLOCK, primary = true) { unlock {} }
        fun wide(v: View, top: Int = 10) = box.addView(v, LinearLayout.LayoutParams(k.dp(280), k.dp(44)).apply { topMargin = k.dp(top) })
        wide(unlock, 0)
        wide(k.smallButton(PrivateLock.OTHER_TABS) { otherTabs() })
        wide(k.smallButton(PrivateLock.CLOSE_ALL, danger = true) { confirmCloseAll {} })
        box.addView(k.text(PrivateLock.CLOSE_ALL_NOTE, 12f, k.faint).apply { gravity = Gravity.CENTER; setPadding(0, k.dp(14), 0, 0) }, LinearLayout.LayoutParams(k.dp(280), ViewGroup.LayoutParams.WRAP_CONTENT))
        val v = ScrollView(context).apply {
            isFillViewport = true; setBackgroundColor(k.surfaceCanvas or 0xFF000000.toInt()) // opaque whatever the theme says
            isClickable = true; isFocusable = true; elevation = k.dp(24).toFloat()
            accessibilityPaneTitle = PrivateLock.LOCKED_TITLE
            addView(FrameLayout(context).apply { addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)) },
                ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            fitsSystemWindows = true
        }
        chromeRoot()?.let { r ->
            rootA11y = r.importantForAccessibility; r.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            (r as? ViewGroup)?.let { g -> rootFocus = g.descendantFocusability; g.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS; g.findFocus()?.clearFocus() }
            (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)?.hideSoftInputFromWindow(r.windowToken, 0)
        }
        a.addContentView(v, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        cover = v; coverDark = theme.dark
        unlock.requestFocus()
    }

    private fun hideCover() {
        val v = cover ?: return
        cover = null
        (v.parent as? ViewGroup)?.removeView(v)
        chromeRoot()?.let { r -> r.importantForAccessibility = rootA11y; (r as? ViewGroup)?.descendantFocusability = rootFocus }
    }

    /** Back on the lock screen: to the other tabs when there are any. False lets Android leave Mack. */
    fun onBack(): Boolean {
        if (model.tabs.none { !it.isPrivate }) return false
        otherTabs(); return true
    }

    private fun otherTabs() {
        val t = model.tabs.lastOrNull { !it.isPrivate }
        if (t != null) tabs.select(t) else tabs.openTab(null)
        sync()
    }

    private fun closeAllPrivate() {
        model.tabs.filter { it.isPrivate }.forEach { tabs.closeTab(it) } // the last one deletes the private data, as always
        if (tabs.privateDataLeft && privateTabs() == 0 && !profiles.isGuest) tabs.wipePrivateData() // none was open, yet their data was still there
        apply()
    }

    private fun confirmCloseAll(then: () -> Unit) {
        val n = privateTabs()
        StyledDialog.show(context, kit, "Close all private tabs?", "This closes ${if (n == 1) "1 private tab" else "$n private tabs"} and deletes their cookies and site data. It cannot be undone.",
            positive = "Close all", danger = true) { closeAllPrivate(); then() }
    }

    private fun unlocked() {
        session.onUnlocked()
        apply()
        model.tabs.filter { it.isPrivate && !it.isSleeping && (it === model.current || it === model.split) }.forEach { it.onResume() }
        model.current?.takeIf { it.isPrivate && !it.isSleeping }?.view?.requestFocus()
    }

    // ---- asking ----

    /** Fingerprint or face first when the user chose that, the passcode otherwise and whenever the sensor is not an answer. [then] runs once the tabs are unlocked. */
    fun unlock(then: () -> Unit) {
        if (!session.locked || !on) { then(); return }
        val done = { unlocked(); then() }
        if (biometric && biometricAvailable && askBiometric(done) { askPasscode("Unlock private tabs", PrivateLock.UNLOCK, closeAllNote = true) { done() } }) return
        askPasscode("Unlock private tabs", PrivateLock.UNLOCK, closeAllNote = true) { done() }
    }

    private fun askBiometric(ok: () -> Unit, passcode: () -> Unit): Boolean {
        val a = activity ?: return false
        return try {
            val prompt = BiometricPrompt.Builder(a).setTitle("Unlock private tabs").setSubtitle("Mack")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK).setConfirmationRequired(false)
                .setNegativeButton("Use passcode", a.mainExecutor) { _, _ -> passcode() }.build()
            prompt.authenticate(CancellationSignal(), a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { if (session.locked) ok() }
                override fun onAuthenticationError(code: Int, message: CharSequence?) {
                    // Dismissed by the user or by the system: stay on the lock screen. Anything else (too many tries, no sensor): the passcode.
                    if (code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED && code != BiometricPrompt.BIOMETRIC_ERROR_CANCELED) passcode()
                }
            })
            true
        } catch (_: Exception) { false }
    }

    private fun passField(hint: String): EditText = StyledDialog.field(context, kit, hint).apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        isLongClickable = false; setTextIsSelectable(false)
        filters = arrayOf(android.text.InputFilter.LengthFilter(PrivateLock.MAX_LENGTH + 1))
        contentDescription = hint
    }

    private fun chars(e: EditText): CharArray = e.text.let { t -> CharArray(t.length).also { t.getChars(0, t.length, it, 0) } }

    /** Keeps the dialog out of screenshots and screen recordings, and raises the keyboard on its first field. */
    private fun guard(d: Dialog, first: EditText) {
        d.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        first.requestFocus()
        first.postDelayed({ (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)?.showSoftInput(first, 0) }, 150)
    }

    private fun status(): TextView = kit.text("", 12.5f, kit.danger).apply { setPadding(kit.dp(2), kit.dp(8), kit.dp(2), 0); visibility = View.GONE; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    private fun say(t: TextView, text: String, error: Boolean = true) { t.text = text; t.setTextColor(if (error) kit.danger else kit.mute); t.visibility = View.VISIBLE }

    /** One field for the current passcode. [ok] runs on the main thread after it was right; wrong tries are counted and slowed down. */
    private fun askPasscode(title: String, positive: String, closeAllNote: Boolean = false, onCancel: (() -> Unit)? = null, ok: () -> Unit) {
        val field = passField("Passcode")
        val msg = status()
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(field); addView(msg) }
        if (closeAllNote) col.addView(kit.text(PrivateLock.CLOSE_ALL_NOTE, 12f, kit.faint).apply { setPadding(kit.dp(2), kit.dp(10), kit.dp(2), 0) })
        attempts.waitMs(now()).takeIf { it > 0 }?.let { say(msg, "Too many wrong tries. Try again in ${PrivateLock.waitText(it)}.") }
        var busy = false; var right = false
        var dialog: Dialog? = null
        val submit = submit@{
            if (busy) return@submit
            val wait = attempts.waitMs(now())
            if (wait > 0) { say(msg, "Too many wrong tries. Try again in ${PrivateLock.waitText(wait)}."); return@submit }
            val rec = record
            val pass = chars(field)
            if (pass.isEmpty()) return@submit
            busy = true; say(msg, "Checking\u2026", error = false)
            worker.execute {
                var stronger: String? = null
                val match = try {
                    // A right passcode on a record made with fewer rounds than today's: the record is made again with today's count.
                    PasscodeHash.verify(pass, rec).also { if (it && PasscodeHash.needsRehash(rec)) stronger = PasscodeHash.create(pass) }
                } catch (_: Exception) { false } finally { pass.fill('\u0000') }
                signals.ui.post {
                    busy = false
                    val now = now()
                    if (match && stronger != null && record == rec) record = stronger
                    attempts = if (match) PrivateLock.Attempts.NONE else attempts.failed(now)   // counted even when the dialog was closed meanwhile
                    field.text.clear()
                    if (dialog?.isShowing != true) return@post
                    if (match) { right = true; dialog?.dismiss(); ok() } else say(msg, PrivateLock.wrongText(attempts, now))
                }
            }
        }
        dialog = StyledDialog.show(context, kit, title, content = col, positive = positive, consent = true, autoClose = false) { submit() }
        field.setOnEditorActionListener { _, _, _ -> submit(); true }
        dialog.setOnDismissListener { field.text.clear(); if (!right) onCancel?.invoke() }
        guard(dialog, field)
    }

    /** Two fields for a new passcode, and the fingerprint choice when the device has one. */
    private fun askNew(title: String, done: (Boolean) -> Unit) {
        val a = passField("New passcode (${PrivateLock.MIN_LENGTH} characters or more)")
        val b = passField("The same passcode again")
        val msg = status()
        val bio = if (biometricAvailable) StyledDialog.check(context, kit, PrivateLock.BIOMETRIC).apply { isChecked = biometric } else null
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(a); addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(10) })
            addView(msg); bio?.let { addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(8) }) }
            addView(kit.text("A PIN or a password, your choice. Mack keeps only a salted hash of it, on this device. If you forget it, close all private tabs and set a new one: nothing else is locked by it.", 12f, kit.faint).apply { setPadding(kit.dp(2), kit.dp(10), kit.dp(2), 0) })
        }
        var busy = false; var saved = false
        var dialog: Dialog? = null
        val submit = submit@{
            if (busy) return@submit
            PrivateLock.problem(a.text, b.text)?.let { say(msg, it.text); return@submit }
            val pass = chars(a)
            busy = true; say(msg, "Saving\u2026", error = false)
            worker.execute {
                val rec = try { PasscodeHash.create(pass) } catch (_: Exception) { null } finally { pass.fill('\u0000') }
                signals.ui.post {
                    busy = false
                    if (rec == null) { say(msg, "Could not save the passcode on this device."); return@post }
                    record = rec; attempts = PrivateLock.Attempts.NONE
                    prefs.edit().putBoolean(PrefKeys.PRIVATE_LOCK_BIOMETRIC, bio?.isChecked == true).apply()
                    saved = true; a.text.clear(); b.text.clear(); dialog?.dismiss()
                    sync(); done(true)
                }
            }
        }
        dialog = StyledDialog.show(context, kit, title, content = col, positive = "Save", consent = true, autoClose = false) { submit() }
        b.setOnEditorActionListener { _, _, _ -> submit(); true }
        dialog.setOnDismissListener { a.text.clear(); b.text.clear(); if (!saved) done(false) }
        guard(dialog, a)
    }

    // ---- Settings ----

    override fun turnOn(done: () -> Unit) { if (on) done() else askNew("Set a passcode for private tabs") { ok -> if (ok) signals.toast("Private tabs lock when you leave Mack"); done() } }

    override fun turnOff(done: () -> Unit) {
        if (!on) { done(); return }
        askPasscode("Turn off the private-tab lock", "Turn off", onCancel = done) { clear(); done() }
    }

    override fun changePasscode(done: () -> Unit) {
        if (!on) { done(); return }
        askPasscode("Current passcode", "Continue", onCancel = done) { askNew("New passcode for private tabs") { done() } }
    }

    override fun setBiometric(on: Boolean, done: () -> Unit) {
        if (!this.on) { done(); return }
        if (!on) { prefs.edit().putBoolean(PrefKeys.PRIVATE_LOCK_BIOMETRIC, false).apply(); done(); return }
        // Adding a second way in is a change to the lock: the passcode first.
        askPasscode("Passcode, to allow fingerprint or face", "Allow", onCancel = done) { prefs.edit().putBoolean(PrefKeys.PRIVATE_LOCK_BIOMETRIC, true).apply(); done() }
    }

    override fun reset(done: () -> Unit) {
        val n = privateTabs()
        StyledDialog.show(context, kit, "Forgot the passcode?",
            "Mack cannot show it to you: it was never kept. You can remove the lock by closing ${if (n == 0) "all private tabs" else if (n == 1) "the 1 private tab that is open" else "the $n private tabs that are open"}. Their cookies and site data are deleted, and nothing else changes.",
            positive = if (n == 0) "Remove the lock" else "Close them and remove the lock", danger = true, onDecline = done) { closeAllPrivate(); clear(); done() }
    }

    private fun clear() {
        prefs.edit().remove(PrefKeys.PRIVATE_LOCK_HASH).remove(PrefKeys.PRIVATE_LOCK_BIOMETRIC).remove(PrefKeys.PRIVATE_LOCK_FAILS).remove(PrefKeys.PRIVATE_LOCK_RETRY_AT).remove(PrefKeys.PRIVATE_LOCK_BOOT).apply()
        session.onDisabled()
        apply()
    }
}
