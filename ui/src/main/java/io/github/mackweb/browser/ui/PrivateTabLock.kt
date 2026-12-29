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
import io.github.mackweb.browser.engine.PrivateSession
import io.github.mackweb.browser.engine.SavedPrivateSession
import io.github.mackweb.browser.engine.SavedPrivateTab

/**
 * "Lock private tabs" on the device: keeps the salted hash (never the passcode) in the browser's private preferences, takes
 * locked private tabs out of the tab list, saves them for after a restart, and asks for the passcode or a fingerprint. A tab in a
 * call or sharing the screen stays in the list and gets the lock screen over the window. The decisions are [PrivateLock]'s and
 * [PrivateSession]'s; this class only carries them out.
 */
class PrivateTabLock(
    private val context: Context, private val theme: ChromeTheme, private val prefs: SharedPreferences, private val model: TabsModel,
    private val tabs: TabController, private val profiles: ProfileRepository, private val signals: UiSignals,
) : PrivateArea {
    private val kit get() = theme.kit
    private val session = PrivateLock.Session()
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "mdx-private-lock").apply { isDaemon = true } }
    private val activity: Activity? get() = GoogleProfileAuth.activityOf(context)

    /** A tab the lock holds, out of the model. [tab] is null for one not loaded since the start. [recency]: lowest was used last. */
    private class Held(var record: SavedPrivateTab, var tab: EngineTab?, val recency: Int)
    private val held = ArrayList<Held>()
    private val stores = HashMap<String, PrivateSessionStore>()
    private fun storeFor(suffix: String) = stores.getOrPut(suffix) { PrivateSessionStore(context, suffix) }
    /** The saved list of the profile in use. */
    private val store get() = storeFor(profiles.suffix())
    /** The saved list is there but could not be read just now: it and its data stay, nothing overwrites it, and it is tried again. */
    private var unread = false
    private val generation = ++latest
    /** The saved list has been read: before that, saving would overwrite it with nothing. */
    private var ready = false
    /** Mack was left and has not come back: nothing private may be unlocked or uncovered. */
    private var away = false
    private var unlockDialog: Dialog? = null
    /** Every question the lock has open. None may outlive the moment Mack is left or locked: it would sit above the lock screen. */
    private val asks = ArrayList<Dialog>()
    /** Counts the times Mack was left or locked, so an answer given before is not acted on after. */
    private var departures = 0
    private fun <T : Dialog> tracked(d: T): T { asks += d; return d }
    private fun dismissAsks() { departures++; val open = asks.toList(); asks.clear(); open.forEach { if (it.isShowing) it.dismiss() } }
    /** "Private settings" and its choice lists. */
    private var panel: Dialog? = null
    /** The settings card of [panel] and the window size it was built for: rebuilt when the device is turned. */
    private var settings: Dialog? = null
    private var settingsSize: PrivateUi.Size? = null
    /** The passcode was given to enter the private area and it has not been left since. */
    private var inArea = false
    /** Set by the chrome: a tab was taken out of the list. */
    var onHidden: (EngineTab) -> Unit = {}
    /** Set by the composition root: the held tabs are back after an unlock. */
    var onReleased: () -> Unit = {}

    init {
        tabs.hiddenPrivate = { held.size + if (unread) 1 else 0 }
        tabs.privateWiped = { dropHeld(); store.delete() }
        tabs.clearLockedPrivate = { onDataCleared() }
        tabs.hiddenCrashed = ::crashed
        tabs.privateLockOn = { on && !profiles.isGuest }
        tabs.lockNow = ::lockNow
    }

    /** Set by the chrome: closes menus, panels, the tab grid and anything else that could be showing a private tab. */
    var closeOverlays: () -> Unit = {}
    /** Set by the chrome: the lock was set up or removed, so an open private area redraws its actions. */
    var areaChanged: () -> Unit = {}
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
    val lockWhen get() = PrivateLock.LockWhen.of(prefs.getString(PrefKeys.PRIVATE_LOCK_WHEN, null))
    val onClose get() = PrivateLock.OnClose.of(prefs.getString(PrefKeys.PRIVATE_LOCK_ON_CLOSE, null))
    val biometric: Boolean get() = on && prefs.getBoolean(PrefKeys.PRIVATE_LOCK_BIOMETRIC, false)
    val biometricAvailable: Boolean
        @android.annotation.SuppressLint("MissingPermission") // USE_BIOMETRIC is in the app manifest
        get() = try {
            context.getSystemService(BiometricManager::class.java)?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
        } catch (_: Exception) { false }

    // ---- state ----

    private fun privateTabs() = if (profiles.isGuest) 0 else model.tabs.count { it.isPrivate } + held.size + if (unread) 1 else 0
    override val locked: Boolean get() = session.locked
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

    /** Set by the composition root: this tab holds the camera or microphone, and ends the calls of the tabs it is given. */
    var onCall: (EngineTab) -> Boolean = { false }
    var endCalls: ((EngineTab) -> Boolean) -> Unit = {}
    /** Set by the composition root: the tab sharing the screen, and ends that share. */
    var sharingTab: () -> EngineTab? = { null }
    var stopSharing: () -> Unit = {}

    /** A call or a screen share began or ended: a locked tab whose call is over is hidden like the rest. */
    fun liveChanged() {
        if (session.locked) { hold(); signals.layoutPanes() }
        sync()
    }
    val coverShown: Boolean get() = cover?.parent != null

    /** When Mack went out of sight, by the time since the device started; negative while it is in sight. */
    private var leftAt = -1L

    private fun gone() {
        away = true
        unlockDialog?.dismiss(); unlockDialog = null
        dismissAsks()
        closePanel()
        if (leftAt < 0) leftAt = now()
    }

    /** Activity.onStop, unless it was a screen Mack opened itself. */
    fun onStop() { gone(); if (PrivateLock.locksOnLeaving(lockWhen)) lock() }

    fun onScreenOff() { gone(); if (PrivateLock.locksOnScreenOff(lockWhen)) lock() }

    /** Found to have been left only on the way back: a screen Mack opened was abandoned or stayed open too long. */
    fun onLeftLate() { if (PrivateLock.locksOnLateReturn(lockWhen)) lock() }

    /** Activity.onResume. */
    fun onReturn() {
        away = false
        if (unread) load()
        if (leftAt >= 0 && PrivateLock.locksOnReturn(lockWhen, now() - leftAt)) lock()
        leftAt = -1
        sync()
    }

    private fun lock() {
        val was = session.locked
        session.onLeave(on, profiles.isGuest, privateTabs())
        if (!session.locked) return
        closePanel()
        dismissAsks()
        if (!was) closeOverlays()
        // A locked tab is not shown beside a normal one: the split ends, and the tab that stays is the one that was in use.
        model.split?.takeIf { hides(it) || model.current?.let(::hides) == true }?.let { model.split = null }
        hold()
        apply()
    }

    override val canLockNow: Boolean get() = on && !session.locked && privateTabs() > 0
    override fun lockNow() { if (canLockNow) { lock(); signals.sessionChanged() } }

    // ---- tabs out of sight ----

    private fun recencyOf(tab: EngineTab) = tabs.recent.indexOf(tab.id).let { if (it < 0) Int.MAX_VALUE else it }

    private fun record(tab: EngineTab, position: Int): SavedPrivateTab {
        val group = model.groups.get(model.groups.groupOf(tab.id))
        return SavedPrivateTab(tab.url, tab.title, position, model.isPinned(tab), tab.isMuted, model.workspaces[tab.id], group?.name, group?.color ?: 0)
    }

    /** A tab of the shown group when there is one, so that locking does not change what is shown. */
    private fun recentNormal(): EngineTab? = (model.visible().filter { !it.isPrivate }.ifEmpty { model.tabs.filter { !it.isPrivate } })
        .let { normal -> PrivateSession.tabAfterLock(tabs.recent, normal.map { it.id }) }?.let { model.byId(it) }

    /** Takes every locked private tab that is not in a call or sharing out of the list, and brings a normal tab to the front. */
    private fun hold() {
        val hide = model.tabs.withIndex().filter { hidesPage(it.value) }
        if (hide.isEmpty()) return
        val entries = hide.map { (i, t) -> Held(record(t, i), t, recencyOf(t)) }
        val losesFront = model.current?.let(::hidesPage) == true
        for (e in entries) {
            val t = e.tab ?: continue
            if (!t.isSleeping) { t.onPause(); t.view.visibility = View.GONE }
            t.setMuted(true) // out of sight must also be out of earshot; its own setting comes back with it
            model.remove(t)
            onHidden(t)
            if (!t.silencesFully && !t.isSleeping) t.sleep() // no sure way to silence it: unload it. A call or share is never held.
        }
        held += entries
        if (losesFront) {
            model.current = null
            val next = recentNormal()
            if (next != null) tabs.select(next) else tabs.openTab(null)
            if (away) model.current?.onPause()
        }
        signals.sessionChanged()
    }

    /** Puts the held tabs back where they were. One not loaded since the start comes back asleep. */
    private fun release() {
        if (held.isEmpty()) return
        val list = held.sortedBy { it.record.position }
        held.clear()
        val workspace = model.activeWorkspace
        val shownGroup = model.activeGroup
        model.activeWorkspace = null; model.activeGroup = null // a kept tab goes back to its own group, not to the one shown
        val back = ArrayList<Pair<Int, Int>>()
        val open = model.tabs.map { it.id }
        val places = ArrayList<Pair<Int, Int>>()
        for (e in list) {
            val r = e.record
            val t = e.tab ?: tabs.sleepingPrivate(r.url, r.title)
            t.setMuted(r.muted); t.setDarkTheme(theme.dark); tabs.applyDefaults(t)
            model.add(t) // past the tab limit if need be: a kept tab is never dropped
            if (r.pinned) model.pin(t)
            r.workspace?.takeIf { it in Workspaces.NAMES }?.let { model.workspaces[t.id] = it }
            r.groupName?.let { name ->
                val g = model.groups.all().firstOrNull { it.name == name && it.color == r.groupColor }
                if (g != null) model.groups.assign(t.id, g.id) else model.groups.create(t.id, name).color = r.groupColor
            }
            back += e.recency to t.id
            places += t.id to r.position
        }
        model.reorder(PrivateSession.restoreOrder(open, places, model.tabs.filter { model.isPinned(it) }.map { it.id }.toSet()))
        model.activeWorkspace = workspace
        if (shownGroup != null) model.activeGroup = shownGroup
        back.sortedBy { it.first }.forEach { (_, id) -> tabs.recent.remove(id); tabs.recent.add(id) }
    }

    private fun dropHeld() {
        val gone = held.mapNotNull { it.tab }
        held.clear(); unread = false
        gone.forEach { (it.view.parent as? ViewGroup)?.removeView(it.view); it.destroy(); tabs.pageGone(it) }
    }

    /** A held tab's renderer died: it is kept as an address and loads again after unlock. */
    private fun crashed(tab: EngineTab) {
        val e = held.firstOrNull { it.tab === tab } ?: return
        e.record = e.record.copy(url = tab.url, title = tab.title); e.tab = null
        (tab.view.parent as? ViewGroup)?.removeView(tab.view)
        tab.destroy()
        tabs.pageGone(tab)
    }

    /** Low memory: held tabs give up their WebViews too. */
    fun sleepHidden(): Int = held.mapNotNull { it.tab }.filter { !it.isSleeping }.onEach { it.sleep() }.size

    /**
     * The activity is going. When Mack is being closed, what the user chose not to keep goes (a killed process gets the same at
     * its next start). When the activity is only being rebuilt (font size, language), the tabs are carried over in memory.
     */
    fun destroy() {
        ready = false
        tabs.disposed = true
        if (generation != latest) { dropHeld(); return } // a newer activity is already running: its data is not ours to delete
        if (activity?.isFinishing != false) {
            if (on && !profiles.isGuest && privateTabs() > 0) {
                if (!onClose.savesTabs) tabs.wipePrivateData() else if (!onClose.keepsSignIns) tabs.clearSignIns()
            }
            if (!onClose.keepsSignIns) parked.keys.forEach { tabs.clearSignIns(PrivateSessionStore.privateProfile(it)) }
            parked.clear()
        } else park()
        dropHeld()
    }

    // ---- profiles ----

    /** Keeps the private tabs of the profile in use in memory, as addresses. */
    private fun park() {
        if (!on || profiles.isGuest || unread || !tabs.supportsProfiles) return
        val all = snapshot()
        if (all.isNotEmpty()) parked[profiles.suffix()] = all
    }

    /**
     * Another profile (or Guest) is about to open. With the lock on, this one's private tabs are set aside with their sign-ins and
     * come back, locked, with the profile. Nothing is deleted here. With the lock off they close with the other tabs, as before.
     */
    fun leaveProfile() {
        ready = false
        if (!on || profiles.isGuest) return
        park()
        unlockDialog?.dismiss(); unlockDialog = null
        dropHeld()
        model.split = null
        model.tabs.filter { it.isPrivate }.forEach { onHidden(it); tabs.discard(it) }
        tabs.forgetPrivateData()
        session.onDisabled()
        hideCover()
    }

    /** A profile was deleted or cleared (not the one in use): its kept private tabs and their data go. */
    fun forgetProfile(id: String) = forget(profiles.suffix(id))

    private fun forget(suffix: String) {
        parked.remove(suffix)
        storeFor(suffix).delete()
        tabs.clearSignIns(PrivateSessionStore.privateProfile(suffix))
    }

    /** The other profiles that have private tabs or a saved list. */
    private fun others(): List<String> = (PrivateSessionStore.saved(context) + parked.keys).distinct() - profiles.suffix()

    // ---- the saved session ----

    /** The tab to come back to after a restart: never a private one while the lock is on. */
    fun frontForSession(): EngineTab? {
        val cur = model.current
        return if (cur?.isPrivate == true && on && !profiles.isGuest) recentNormal() else cur
    }

    /** Every private tab of the profile in use, open or held, in tab order, each with how recently it was used (lowest last). */
    private fun snapshot(): List<Pair<SavedPrivateTab, Int>> {
        val open = model.tabs.withIndex().filter { it.value.isPrivate }.map { (i, t) -> record(t, i) to recencyOf(t) }
        val kept = held.map { e -> e.tab.let { t -> if (t == null) e.record else e.record.copy(url = t.url, title = t.title) } to e.recency }
        return (open + kept).sortedBy { it.first.position }
    }

    /** Writes or deletes the saved private tabs to match what is open. Runs with every session save. */
    fun persist() {
        if (!ready || unread || profiles.isGuest) return
        val all = snapshot()
        when (PrivateSession.action(on, false, tabs.supportsProfiles, all.size, onClose)) {
            PrivateSession.Action.SAVE -> store.write(SavedPrivateSession(profiles.activeId, all.indices.minByOrNull { all[it].second } ?: 0, all.map { it.first }))
            PrivateSession.Action.DELETE -> store.delete()
        }
    }

    /** At start and after a profile switch: the profile's private tabs, locked and not loaded. */
    fun restore() {
        ready = true
        if (held.isNotEmpty() || profiles.isGuest) return
        val aside = parked.remove(profiles.suffix())
        if (aside != null && on) {
            aside.forEach { (r, recency) -> held += Held(r, null, recency) }
            tabs.markPrivateData()
            session.onRestored(held.size)
            return
        }
        load()
    }

    /** Reads the saved list. Only one that can never be read, or that may not be brought back, is deleted with its data. */
    private fun load() {
        if (!store.exists()) { unread = false; return }
        if (on && !onClose.savesTabs) { unread = false; store.delete(); tabs.wipePrivateData(); return } // "Delete": nothing is held, readable or not
        val read = store.load()
        if (read === PrivateSession.Load.Unavailable && on) {
            unread = true
            tabs.markPrivateData()
            session.onRestored(1)
            return
        }
        unread = false
        val saved = (read as? PrivateSession.Load.Loaded)?.session
        if (saved == null || !PrivateSession.restores(on, profiles.isGuest, tabs.supportsProfiles, saved.owner, profiles.activeId, onClose)) {
            store.delete(); tabs.wipePrivateData(); return
        }
        saved.tabs.forEachIndexed { i, r -> held += Held(r, null, if (i == saved.front) 0 else i + 1) }
        tabs.markPrivateData()
        session.onRestored(held.size)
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
    private var recentsShot = true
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
            // With the lock on, no Recents picture while unlocked private tabs exist: a tab strip would show their titles.
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                val recents = !(on && !session.locked && n > 0)
                if (recents != recentsShot && !(away && recents)) { recentsShot = recents; activity?.setRecentsScreenshotEnabled(recents) }
            }
            // The user's own screen share is not blacked out while the private tabs are unlocked: they chose to show the screen, and are told once.
            val shared = sharing()
            val blockShots = prefs.getBoolean(PrefKeys.PRIVATE_BLOCK_SHOTS, true)
            val want = session.secureWindow(on, profiles.isGuest, front, gridOpen(), n, shared, recentsByFlag = android.os.Build.VERSION.SDK_INT < 33, blockShots = blockShots)
            if (session.warnsShare(on, profiles.isGuest, front, gridOpen(), n, shared, blockShots)) signals.toast(context.getString(R.string.lock_share_warning))
            // Once away the flag only goes up: Android may still be picturing the window as it was left.
            if (want != secure && (want || !away)) {
                secure = want
                activity?.window?.let { if (want) it.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else it.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
            }
            val cur = model.current
            if (cur != null && hides(cur)) showCover() else hideCover()
            settings?.let { d -> if (d === panel && d.isShowing && PrivateUi(context, kit).size != settingsSize) signals.ui.post { if (d === panel && d.isShowing && !away) showPanel() } }
        } finally { syncing = false }
    }

    // ---- the lock screen ----

    private var cover: View? = null
    /** What the lock screen was built for: theme, window size, text size and whether a call is running under it. */
    private var coverFor: List<Any>? = null
    private var rootA11y = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    private var rootFocus = ViewGroup.FOCUS_BEFORE_DESCENDANTS

    private fun showCover() {
        val a = activity ?: return
        val k = kit
        val ui = PrivateUi(context, k)
        val running = model.current?.let(::keepsRunning) == true
        val live = PrivateLock.liveActions(model.tabs.any { hides(it) && onCall(it) }, sharingTab()?.let(::hides) == true)
        val wanted: List<Any> = listOf(theme.dark, ui.size, lookOf(context.resources.configuration), running, live) // drawn again for a new display size, font size or language
        if (cover?.parent != null && coverFor == wanted) return
        hideCover()
        val short = ui.size == PrivateUi.Size.SHORT
        fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        val about = column().apply {
            addView(ui.emblem("lock", if (short) 48 else 72))
            addView(k.text(context.getString(R.string.lock_locked_title), 22f, k.ink, true).apply { gravity = Gravity.CENTER; setPadding(0, k.dp(14), 0, 0); isAccessibilityHeading = true })
            addView(k.text(context.getString(R.string.lock_locked_body), 14f, k.mute).apply { gravity = Gravity.CENTER; setPadding(0, k.dp(8), 0, 0) })
            if (running) addView(k.text(context.getString(R.string.call_still_running), 14f, k.ink, true).apply { gravity = Gravity.CENTER; setPadding(0, k.dp(12), 0, 0) })
        }
        val actions = column()
        val unlock = ui.button(context.getString(R.string.unlock), "lock", PrivateUi.Tone.PRIMARY) { unlock {} }
        // No passcode: these only end a locked tab's call or share, and show nothing of it.
        val enders = live.map { label ->
            ui.button(context.liveAction(label), tone = PrivateUi.Tone.DANGER) { if (label == PrivateLock.END_CALL) endCalls(::hides) else stopSharing() }
        }
        (listOf(unlock) + enders + listOf(
            ui.button(context.getString(R.string.lock_other_tabs)) { otherTabs() },
            ui.button(context.getString(R.string.lock_close_all), tone = PrivateUi.Tone.DANGER) { confirmCloseAll {} },
            ui.button(context.getString(R.string.lock_forgot), tone = PrivateUi.Tone.TEXT) { reset {} },
        )).forEachIndexed { i, b -> actions.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { if (i > 0) topMargin = ui.gap }) }
        val box: View = if (short) LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, k.dp(12), 0, k.dp(12))
            addView(about, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = k.dp(24) })
            addView(actions, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        } else column().apply {
            addView(about, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = k.dp(20) })
            if (ui.size == PrivateUi.Size.COMPACT) setPadding(k.dp(12), k.dp(24), k.dp(12), k.dp(24))
            else { setPadding(k.dp(32), k.dp(32), k.dp(32), k.dp(32)); background = k.shape(k.surfaceCard, k.popRadius, k.line, k.dp(1)) }
        }
        val holder = ui.column(box, if (short) 720 else if (ui.size == PrivateUi.Size.COMPACT) 360 else 440)
        holder.setPaddingRelative(holder.paddingStart, ui.gap, holder.paddingEnd, ui.gap)
        val v = ScrollView(context).apply {
            isFillViewport = true; setBackgroundColor(k.surfaceCanvas or 0xFF000000.toInt()) // opaque whatever the theme says
            isClickable = true; isFocusable = true; elevation = k.dp(24).toFloat()
            accessibilityPaneTitle = context.getString(R.string.lock_locked_title)
            addView(holder, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            fitsSystemWindows = true
        }
        chromeRoot()?.let { r ->
            rootA11y = r.importantForAccessibility; r.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            (r as? ViewGroup)?.let { g -> rootFocus = g.descendantFocusability; g.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS; g.findFocus()?.clearFocus() }
            (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)?.hideSoftInputFromWindow(r.windowToken, 0)
        }
        a.addContentView(v, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        cover = v; coverFor = wanted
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
        val t = recentNormal()
        if (t != null) tabs.select(t) else tabs.openTab(null)
        sync()
    }

    private fun closeAllPrivate() {
        store.delete()
        parked.remove(profiles.suffix())
        if (profiles.isGuest) return
        dropHeld() // first, so that closing the last open one deletes the data
        model.tabs.filter { it.isPrivate }.forEach { tabs.closeTab(it) } // the last one deletes the private data, as always
        if (tabs.privateDataLeft && privateTabs() == 0 && !profiles.isGuest) tabs.wipePrivateData() // none was open, yet their data was still there
        apply()
    }

    private fun confirmCloseAll(then: () -> Unit) {
        val n = privateTabs()
        tracked(StyledDialog.show(context, kit, context.getString(R.string.close_all_private_title), if (unread) context.getString(R.string.close_private_unread) else context.resources.getQuantityString(R.plurals.close_private_message, n, n),
            positive = context.getString(R.string.close_all), danger = true) { closeAllPrivate(); then() })
    }

    override fun closeAll(then: () -> Unit) = confirmCloseAll(then)

    /** "Clear browsing data" (and clearing this profile) takes the saved private tabs with it. */
    fun onDataCleared() { if (on) closeAllPrivate(); sync() }
    fun clearNote(): String = if (on && privateTabs() > 0) " " + context.getString(R.string.clear_private_closed) else ""

    // ---- the private area ----


    /** [then] runs once the user may see the private tabs and how they are kept: at once, or after the passcode. */
    private fun authenticate(then: () -> Unit) {
        if (!PrivateLock.asksPasscode(on && !profiles.isGuest, session.locked, privateTabs(), inArea)) { then(); return }
        if (session.locked) { unlock(then); return }
        val done = { if (!away) then() } // nothing is locked away, but the area still opens only for the passcode
        if (biometric && biometricAvailable && askBiometric({ done() }) { askForUnlock(done) }) return
        askForUnlock(done)
    }

    override fun enter(show: () -> Unit) = authenticate { inArea = true; show() }
    override fun left() { inArea = false }

    /** The private-tab rows of the main menu, offered while a private page is in front. */
    fun menuRows(): List<PrivateMenuRow> {
        if (profiles.isGuest || model.current?.isPrivate != true || session.locked) return emptyList()
        if (!on) return listOf(PrivateMenuRow("lock", context.getString(R.string.lock_setting)) { turnOn {} })
        return listOfNotNull(
            if (canLockNow) PrivateMenuRow("lock", context.getString(R.string.lock_now_menu)) { lockNow() } else null,
            PrivateMenuRow("gear", context.getString(R.string.lock_settings_title)) { openSettings() },
        )
    }

    private fun closePanel() { inArea = false; panel?.dismiss(); panel = null }

    override fun openSettings() { if (!on) turnOn {} else authenticate { showPanel() } }

    private fun secured(d: Dialog) = d.also { it.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE); panel = it }

    private fun showPanel() {
        panel?.dismiss()
        val k = kit
        val ui = PrivateUi(context, k)
        var dialog: Dialog? = null
        // Every change closes the panel, asks what it has to, and opens it again with the new state.
        val opened = departures
        val again = { signals.ui.post { if (on && !away && opened == departures && !session.locked && panel?.isShowing != true) showPanel() }; Unit }
        fun act(run: () -> Unit) { dialog?.dismiss(); run() }
        fun caption(label: String) = k.section(label).apply { isAccessibilityHeading = true }
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(caption(context.getString(R.string.lock_section)))
        val lockRows = ArrayList<View>()
        lockRows += ui.settingRow("lock", context.getString(R.string.lock_when_title), lockWhen.words(context)) { act { chooseLockWhen(again) } }
        if (biometricAvailable) lockRows += k.toggleRow(context.getString(R.string.lock_biometric), null, biometric, { want -> act { setBiometric(want) { again() } } }, k.icon("key", k.mute, 22)).apply {
            minimumHeight = ui.dp(56)
            ((getChildAt(1) as? LinearLayout)?.getChildAt(0) as? TextView)?.maxLines = 3 // the label must not be cut at large text
            getChildAt(2)?.contentDescription = context.getString(R.string.lock_biometric)
        }
        lockRows += ui.settingRow("key", context.getString(R.string.change_passcode), null) { act { changePasscode { again() } } }
        col.addView(ui.group(lockRows))
        col.addView(caption(context.getString(R.string.privacy_section)))
        col.addView(ui.group(listOf(ui.settingRow("private", context.getString(R.string.lock_close_title), onClose.words(context)) { act { chooseOnClose(again) } })))
        col.addView(ui.group(listOf(ui.settingRow("close", context.getString(R.string.turn_lock_off), null, danger = true) { act { turnOff { again() } } })),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ui.dp(16) })
        col.addView(k.text(context.getString(R.string.lock_setting_note), 12.5f, k.mute).apply { setPadding(k.dp(4), k.dp(12), k.dp(4), 0) })
        val buttons = listOfNotNull(if (canLockNow) StyledDialog.Btn(context.getString(R.string.lock_now)) { lockNow() } else null, StyledDialog.Btn(context.getString(R.string.done_word), StyledDialog.Btn.Kind.PRIMARY))
        dialog = secured(ui.panel(context.getString(R.string.lock_settings_title), PrivateUi.Status.UNLOCKED, col, buttons))
        settings = dialog; settingsSize = ui.size
    }

    private fun chooseLockWhen(again: () -> Unit) {
        val k = kit
        val options = PrivateLock.LockWhen.entries
        var dialog: Dialog? = null
        val cards = PrivateUi(context, k).optionCards(options.map { it.words(context) to "" }, options.indexOf(lockWhen)) { i -> dialog?.dismiss(); setLockWhen(options[i]) { again() } }
        dialog = secured(StyledDialog.choices(context, k, context.getString(R.string.lock_when_title), context.getString(R.string.always_locked), cards, listOf(StyledDialog.Btn(context.getString(R.string.back)) { again() })))
    }

    private fun chooseOnClose(again: () -> Unit) {
        val k = kit
        val options = PrivateLock.OnClose.entries
        var dialog: Dialog? = null
        val cards = PrivateUi(context, k).optionCards(options.map { it.words(context) to it.noteWords(context) }, options.indexOf(onClose)) { i -> dialog?.dismiss(); setOnClose(options[i]) { again() } }
        dialog = secured(StyledDialog.choices(context, k, context.getString(R.string.lock_close_title), context.getString(R.string.lock_close_note), cards, listOf(StyledDialog.Btn(context.getString(R.string.back)) { again() })))
    }

    /** False when Mack was left while the answer was on its way: it stays locked. */
    private fun unlocked(): Boolean {
        if (away) return false
        session.onUnlocked()
        release()
        apply()
        signals.sessionChanged()
        model.tabs.filter { it.isPrivate && !it.isSleeping && (it === model.current || it === model.split) }.forEach { it.onResume() }
        onReleased()
        model.current?.takeIf { it.isPrivate && !it.isSleeping }?.view?.requestFocus()
        return true
    }

    // ---- asking ----

    /** Fingerprint or face first when the user chose that, the passcode otherwise and whenever the sensor is not an answer. [then] runs once the tabs are unlocked. */
    fun unlock(then: () -> Unit) {
        if (!session.locked || !on) { then(); return }
        if (unread) {
            load(); apply()
            if (unread) { signals.toast(context.getString(R.string.private_unreadable)); return }
            if (!session.locked) { then(); return }
        }
        val done = { if (unlocked()) then() }
        if (biometric && biometricAvailable && askBiometric(done) { askForUnlock(done) }) return
        askForUnlock(done)
    }

    private fun askForUnlock(done: () -> Unit) {
        unlockDialog = askPasscode(context.getString(R.string.unlock_private_title), context.getString(R.string.unlock), forgot = true) { done() }
    }

    /** [deliberate] asks for a tap after a face match, so a change never happens just by looking at the phone. False when no prompt could be shown. */
    @android.annotation.SuppressLint("MissingPermission") // USE_BIOMETRIC is in the app manifest
    private fun askBiometric(ok: () -> Unit, title: String = context.getString(R.string.unlock_private_title), note: String? = null, deliberate: Boolean = false, cancelled: () -> Unit = {}, negative: String = context.getString(R.string.use_passcode), passcode: () -> Unit): Boolean {
        val a = activity ?: return false
        return try {
            val prompt = BiometricPrompt.Builder(a).setTitle(title).setSubtitle("Mack").apply { if (note != null) setDescription(note) }
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK).setConfirmationRequired(deliberate)
                .setNegativeButton(negative, a.mainExecutor) { _, _ -> passcode() }.build()
            prompt.authenticate(CancellationSignal(), a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { ok() }
                override fun onAuthenticationError(code: Int, message: CharSequence?) {
                    // Dismissed by the user or by the system: stay on the lock screen. Anything else (too many tries, no sensor): the passcode.
                    if (code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED && code != BiometricPrompt.BIOMETRIC_ERROR_CANCELED) passcode() else cancelled()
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

    /** A passcode field with an eye: hidden until the user asks, and hidden again with the next dialog. */
    private fun withEye(field: EditText): View = FrameLayout(context).apply {
        val k = kit
        field.setPaddingRelative(field.paddingStart, field.paddingTop, k.dp(52), field.paddingBottom)
        val eye = k.icon("eye", k.mute, 20).apply {
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE; setPadding(k.dp(13), k.dp(10), k.dp(13), k.dp(10))
            background = k.ripple(null, k.dp(22)); isFocusable = true; isClickable = true; contentDescription = context.getString(R.string.show_passcode); announceAs()
        }
        var shown = false
        eye.setOnClickListener {
            shown = !shown
            val start = field.selectionStart; val end = field.selectionEnd
            field.transformationMethod = if (shown) android.text.method.HideReturnsTransformationMethod.getInstance() else android.text.method.PasswordTransformationMethod.getInstance()
            if (start >= 0 && end >= 0) field.setSelection(start, end)
            eye.setImageDrawable(Icons.get(if (shown) "eyeOff" else "eye", k.mute))
            eye.contentDescription = if (shown) context.getString(R.string.hide_passcode) else context.getString(R.string.show_passcode)
        }
        addView(field, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(eye, FrameLayout.LayoutParams(k.dp(48), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END or Gravity.CENTER_VERTICAL))
    }

    private fun chars(e: EditText): CharArray = e.text.let { t -> CharArray(t.length).also { t.getChars(0, t.length, it, 0) } }

    /** Keeps the dialog out of screenshots and screen recordings, and raises the keyboard on its first field. */
    private fun guard(d: Dialog, first: EditText) {
        d.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        first.requestFocus()
        first.postDelayed({ (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)?.showSoftInput(first, 0) }, 150)
    }

    private fun status(): TextView = kit.text("", 12.5f, kit.danger).apply { setPadding(kit.dp(2), kit.dp(8), kit.dp(2), 0); visibility = View.GONE; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    private fun say(t: TextView, text: String, error: Boolean = true) { t.text = text; t.setTextColor(if (error) kit.danger else kit.mute); t.visibility = View.VISIBLE; t.post { t.requestRectangleOnScreen(android.graphics.Rect(0, 0, t.width, t.height)) } }

    /** One field for the current passcode. [ok] runs on the main thread after it was right; wrong tries are counted and slowed down. */
    private fun askPasscode(title: String, positive: String, note: String? = null, forgot: Boolean = false, onCancel: (() -> Unit)? = null, ok: () -> Unit): Dialog {
        val field = passField(context.getString(R.string.passcode))
        val msg = status()
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(withEye(field)); addView(msg) }
        if (note != null) col.addView(kit.text(note, 12f, kit.faint).apply { setPadding(kit.dp(2), kit.dp(10), kit.dp(2), 0) })
        var forget: () -> Unit = {}
        if (forgot) col.addView(PrivateUi(context, kit).button(context.getString(R.string.lock_forgot), tone = PrivateUi.Tone.TEXT) { forget() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(8) })
        attempts.waitMs(now()).takeIf { it > 0 }?.let { say(msg, context.getString(R.string.too_many_tries, context.waitWords(it))) }
        var busy = false; var right = false
        var dialog: Dialog? = null
        val submit = submit@{
            if (busy) return@submit
            val wait = attempts.waitMs(now())
            if (wait > 0) { say(msg, context.getString(R.string.too_many_tries, context.waitWords(wait))); return@submit }
            val rec = record
            val pass = chars(field)
            if (pass.isEmpty()) return@submit
            busy = true; say(msg, context.getString(R.string.checking), error = false)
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
                    if (match) { right = true; dialog?.dismiss(); ok() } else say(msg, context.wrongPasscode(attempts, now))
                }
            }
        }
        val scroll = ScrollView(context).apply { addView(col) } // large text and a raised keyboard: the field scrolls, the buttons stay
        dialog = tracked(StyledDialog.show(context, kit, title, content = scroll, positive = positive, consent = true, autoClose = false) { submit() })
        forget = { dialog.dismiss(); reset {} }
        field.setOnEditorActionListener { _, _, _ -> submit(); true }
        dialog.setOnDismissListener { field.text.clear(); if (!right) onCancel?.invoke() }
        guard(dialog, field)
        return dialog
    }

    /** Two fields for a new passcode, and the fingerprint choice when the device has one. */
    private fun askNew(title: String, done: (Boolean) -> Unit) {
        val a = passField(context.getString(R.string.new_passcode_hint, PrivateLock.MIN_LENGTH))
        val b = passField(context.getString(R.string.passcode_again))
        val msg = status()
        // What stays on the phone: the user's own pick. Nothing is selected for them; only an earlier choice is shown again.
        var choice = if (on) PrivateLock.OnClose.chosen(prefs.getString(PrefKeys.PRIVATE_LOCK_ON_CLOSE, null)) else null
        var save: View? = null
        fun arm() { save?.let { it.isEnabled = choice != null; it.alpha = if (choice != null) 1f else .4f } }
        val options = PrivateLock.OnClose.entries
        val choices = PrivateUi(context, kit).optionCards(options.map { it.words(context) to it.noteWords(context) }, choice?.let { options.indexOf(it) } ?: -1) { choice = options[it]; arm() }
        val bio = if (biometricAvailable) StyledDialog.check(context, kit, context.getString(R.string.lock_biometric)).apply { isChecked = biometric } else null
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(withEye(a)); addView(withEye(b), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(10) })
            addView(kit.text(context.getString(R.string.lock_close_title), 14f, kit.ink, true).apply { setPaddingRelative(kit.dp(2), kit.dp(12), 0, kit.dp(2)); isAccessibilityHeading = true })
            addView(choices)
            addView(kit.text(context.getString(R.string.lock_close_note), 12f, kit.faint).apply { setPadding(kit.dp(2), kit.dp(4), kit.dp(2), 0) })
            addView(msg); bio?.let { addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(8) }) }
            addView(kit.text(context.getString(R.string.passcode_explain), 12f, kit.faint).apply { setPadding(kit.dp(2), kit.dp(10), kit.dp(2), 0) })
        }
        var busy = false; var saved = false
        var dialog: Dialog? = null
        val submit = submit@{
            if (busy) return@submit
            PrivateLock.problem(a.text, b.text)?.let { say(msg, it.words(context)); return@submit }
            val picked = choice ?: run { say(msg, context.getString(R.string.lock_choose_close)); return@submit }
            val pass = chars(a)
            // The choice as it stood when Save was pressed: saving takes about a second, and the box must not change under it.
            val wantBiometric = bio?.isChecked == true
            bio?.isEnabled = false
            busy = true; say(msg, context.getString(R.string.saving), error = false)
            worker.execute {
                val rec = try { PasscodeHash.create(pass) } catch (_: Exception) { null } finally { pass.fill('\u0000') }
                signals.ui.post {
                    busy = false
                    if (dialog?.isShowing != true || away) return@post
                    if (rec == null) { bio?.isEnabled = true; say(msg, context.getString(R.string.passcode_not_saved)); return@post }
                    record = rec; attempts = PrivateLock.Attempts.NONE
                    applyOnClose(picked)
                    prefs.edit().putBoolean(PrefKeys.PRIVATE_LOCK_BIOMETRIC, wantBiometric).apply()
                    signals.sessionChanged()
                    saved = true; a.text.clear(); b.text.clear(); dialog?.dismiss()
                    sync(); areaChanged(); done(true)
                }
            }
        }
        val scroll = ScrollView(context).apply { addView(col) }
        dialog = tracked(StyledDialog.show(context, kit, title, content = scroll, positive = context.getString(R.string.save), consent = true, autoClose = false, positiveView = { save = it; arm() }) { submit() })
        b.setOnEditorActionListener { _, _, _ -> submit(); true }
        dialog.setOnDismissListener { a.text.clear(); b.text.clear(); if (!saved) done(false) }
        guard(dialog, a)
    }

    // ---- Settings ----

    /**
     * The one check before anything about an existing lock is changed: fingerprint or face when the user turned that on, the passcode
     * otherwise and whenever the sensor is not an answer. [ok] runs only for the right answer while Mack is still in front; every other
     * way out runs [done] and changes nothing.
     */
    private fun confirm(title: String, positive: String, note: String? = null, done: () -> Unit, ok: () -> Unit) {
        val asked = departures
        val answered = { if (!away && on && asked == departures) ok() else done() }
        val passcode = { if (!away && asked == departures) askPasscode(title, positive, note = note, onCancel = done) { answered() } else done(); Unit }
        if (biometric && biometricAvailable && askBiometric(answered, title, note, deliberate = true, cancelled = done, passcode = passcode)) return
        passcode()
    }

    override fun turnOn(done: () -> Unit) { if (on) done() else askNew(context.getString(R.string.set_passcode_title)) { ok -> if (ok) signals.toast(context.getString(R.string.lock_enabled_toast)); done() } }

    fun turnOff(done: () -> Unit) {
        if (!on) { done(); return }
        confirm(context.getString(R.string.turn_off_lock_title), context.getString(R.string.turn_off), note = context.getString(R.string.lock_turn_off_note), done = done) { closeAllPrivate(); clear(); done() }
    }

    fun changePasscode(done: () -> Unit) {
        if (!on) { done(); return }
        confirm(context.getString(R.string.change_passcode_title), context.getString(R.string.continue_word), done = done) { askNew(context.getString(R.string.new_passcode_title)) { done() } }
    }

    fun setBiometric(on: Boolean, done: () -> Unit) {
        if (!this.on) { done(); return }
        if (on == biometric) { done(); return }
        if (!on) { confirm(context.getString(R.string.turn_off_biometric), context.getString(R.string.turn_off), done = done) { prefs.edit().putBoolean(PrefKeys.PRIVATE_LOCK_BIOMETRIC, false).apply(); done() }; return }
        // Adding a second way in: the passcode only, as a fingerprint cannot allow itself.
        askPasscode(context.getString(R.string.passcode_for_biometric), context.getString(R.string.allow), onCancel = done) { prefs.edit().putBoolean(PrefKeys.PRIVATE_LOCK_BIOMETRIC, true).apply(); done() }
    }

    fun setLockWhen(w: PrivateLock.LockWhen, done: () -> Unit) {
        if (!on || w == lockWhen) { done(); return }
        confirm(context.getString(R.string.change_lock_when), context.getString(R.string.change), done = done) { prefs.edit().putString(PrefKeys.PRIVATE_LOCK_WHEN, w.name).apply(); done() }
    }

    fun setOnClose(choice: PrivateLock.OnClose, done: () -> Unit) {
        if (!on || choice.name == prefs.getString(PrefKeys.PRIVATE_LOCK_ON_CLOSE, null)) { done(); return }
        val note = choice.noteWords(context) + if (choice.stricterThan(onClose)) " " + context.getString(R.string.signed_out_now) else ""
        confirm(context.getString(R.string.change_on_close), context.getString(R.string.change), note = note, done = done) { applyOnClose(choice); done() }
    }

    /** A stricter choice removes what is no longer wanted at once: the sign-ins, and with "delete" the saved list. */
    private fun applyOnClose(choice: PrivateLock.OnClose) {
        val old = onClose
        // commit: the next start reads this before anything else, even when Mack is killed right away
        prefs.edit().putString(PrefKeys.PRIVATE_LOCK_ON_CLOSE, choice.name).commit()
        if (choice.stricterThan(old)) {
            if (!profiles.isGuest) tabs.clearSignIns()
            others().forEach { suffix ->
                tabs.clearSignIns(PrivateSessionStore.privateProfile(suffix))
                if (!choice.savesTabs) storeFor(suffix).delete()
            }
        }
        persist() // removes what was saved, or saves what is open
    }

    fun reset(done: () -> Unit) {
        val n = privateTabs()
        tracked(StyledDialog.show(context, kit, context.getString(R.string.forgot_passcode_title),
            context.getString(if (others().isEmpty()) R.string.forgot_message else R.string.forgot_message_all, if (n > 0) " " + context.getString(R.string.forgot_open_count, n) else "") +
                if (biometric && biometricAvailable) " " + context.getString(R.string.forgot_biometric) else "",
            positive = context.getString(R.string.delete_and_remove_lock), danger = true, onDecline = done) { removeForgotten(done) })
    }

    /**
     * The lock removed without its passcode, after the warning. With fingerprint or face turned on, that is asked first, and there is no way
     * round it: cancel, a failed match or a locked sensor changes nothing. Without it (never turned on, or none left on the phone) the
     * warning is enough, so a forgotten passcode never keeps the lock for good.
     */
    private fun removeForgotten(done: () -> Unit) {
        val remove = { closeAllPrivate(); clear(); done() }
        if (!biometric || !biometricAvailable) { remove(); return }
        val asked = departures
        val refused = { signals.toast(context.getString(R.string.biometric_needed)); done() }
        val shown = askBiometric({ if (!away && on && asked == departures) remove() else done() }, context.getString(R.string.remove_lock_title),
            context.getString(R.string.remove_lock_note), deliberate = true, cancelled = done, negative = context.getString(R.string.cancel), passcode = refused)
        if (!shown) refused()
    }

    private fun clear() {
        prefs.edit().remove(PrefKeys.PRIVATE_LOCK_HASH).remove(PrefKeys.PRIVATE_LOCK_BIOMETRIC).remove(PrefKeys.PRIVATE_LOCK_FAILS).remove(PrefKeys.PRIVATE_LOCK_RETRY_AT).remove(PrefKeys.PRIVATE_LOCK_BOOT)
            .remove(PrefKeys.PRIVATE_LOCK_WHEN).remove(PrefKeys.PRIVATE_LOCK_ON_CLOSE).apply()
        session.onDisabled()
        store.delete()
        others().forEach(::forget)
        parked.clear()
        apply()
        areaChanged()
    }

    companion object {
        /** Private tabs set aside, by profile suffix. In memory, for this run of the app: it outlives a rebuilt activity. */
        private val parked = HashMap<String, List<Pair<SavedPrivateTab, Int>>>()
        /** Counts the activities' locks, so an old one that goes late deletes nothing. */
        private var latest = 0
        fun carried(): List<String> = parked.keys.toList()
    }
}
