package io.github.mackweb.browser.ui

import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Rect
import android.view.View
import androidx.core.content.edit
import io.github.mackweb.browser.engine.BrowserEngine
import io.github.mackweb.browser.engine.OrphanProfiles
import io.github.mackweb.browser.engine.ProfilePolicy
import io.github.mackweb.browser.engine.UrlPolicy
import io.github.mackweb.browser.shields.ShieldsRequestFilter

/** What a profile change needs from the chrome. Set once by the composition root. */
interface ProfileListener {
    fun profileChanged()
    fun refreshSettings()
    fun openSettings(section: SettingsPage.Section?)
    fun showPanel(id: String)
}

/**
 * Who is browsing: the active profile (or guest), its bookmarks and history store, its site permissions and Shields modes,
 * its sign-in, and the open tabs that belong to it. Switching profile saves the tabs, tears them down and brings the next profile's back.
 */
class ProfileSession(
    private val context: Context, private val prefs: SharedPreferences, private val engine: BrowserEngine, val profiles: ProfileRepository,
    private val sites: SiteStore, private val shields: ShieldsRequestFilter, private val tabsCtl: TabController, private val model: TabsModel,
    private val session: SessionStore, private val signals: UiSignals, private val theme: ChromeTheme,
    val accounts: AccountSessionManager, private val avatars: AvatarLoader,
) {
    lateinit var listener: ProfileListener
    var store = BrowserStore(context, profiles.suffix()).also { it.onLocalChange = { localChange() } }
        private set(v) { field = v; v.onLocalChange = { localChange() } }
    var auth: GoogleProfileAuth? = null
    private fun toast(t: String) = signals.toast(t)

    /** Bookmark sync with the signed-in Google account's private Drive folder. */
    private val drive = DriveSync { context as? android.app.Activity }

    /** True when the active profile is signed in with Google, the only account sync works with. */
    fun canSync() = !profiles.isGuest && profiles.active.account?.email?.isNotBlank() == true

    /** [done] gets the result message. Only the active profile's bookmarks are synced; guests never are. */
    /** The active profile's New Tab shortcut tiles; set by the composition root once the New Tab store exists. */
    var newTabData: io.github.mackweb.browser.engine.NewTabPrefs? = null

    fun syncBookmarks(done: (String) -> Unit = {}) {
        val email = profiles.active.account?.email
        if (!canSync() || email == null) { toast(context.getString(R.string.sign_in_to_sync_profile)); return }
        runSync(email, interactive = true) { _, msg -> toast(context.accountMessage(msg)); done(msg) }
    }

    // ---- sync by itself ----
    private val syncFailures = HashMap<String, Int>()
    private val syncAttempt = HashMap<String, Long>()
    /** Profiles whose sync is waiting for Google's permission question: only the Sync button or a sign-in may show it. */
    private val syncNeedsConsent = HashSet<String>()

    var autoSync: Boolean
        get() = prefs.getBoolean(PrefKeys.AUTO_SYNC, true)
        set(v) { prefs.edit { putBoolean(PrefKeys.AUTO_SYNC, v) }; if (v) autoSync(io.github.mackweb.browser.engine.AutoSyncPolicy.Reason.OPEN) }

    /** One sync of the active profile. A success, by the button or by itself, clears what was holding automatic sync back. */
    private fun runSync(email: String, interactive: Boolean, done: (Boolean, String) -> Unit) {
        val id = profiles.activeId; val st = store
        syncAttempt[id] = System.currentTimeMillis()
        drive.sync(email,
            local = { st.syncState().copy(shortcuts = newTabData?.shortcutSync(id) ?: io.github.mackweb.browser.engine.SyncSet.EMPTY) },
            apply = { s -> st.applySync(s); newTabData?.applyShortcutSync(id, s.shortcuts) },
            interactive = interactive,
        ) { ok, msg ->
            if (ok) { syncFailures.remove(id); syncNeedsConsent.remove(id); prefs.edit { putLong("drive_sync_$id", System.currentTimeMillis()) }; listener.profileChanged() }
            else if (msg == DriveSync.NEEDS_CONSENT) syncNeedsConsent += id
            else syncFailures[id] = (syncFailures[id] ?: 0) + 1
            listener.refreshSettings(); done(ok, msg)
        }
    }

    /** Sync without a tap ([io.github.mackweb.browser.engine.AutoSyncPolicy] says when). Quiet: no toast; the profile card's line tells how it went. */
    fun autoSync(reason: io.github.mackweb.browser.engine.AutoSyncPolicy.Reason) {
        val email = profiles.active.account?.email ?: return
        val id = profiles.activeId
        if (!io.github.mackweb.browser.engine.AutoSyncPolicy.shouldRun(System.currentTimeMillis(), lastSyncOf(id), syncAttempt[id] ?: 0L, syncFailures[id] ?: 0,
                canSync(), profiles.isGuest, drive.inFlight, autoSync, linkBusy(), id in syncNeedsConsent, reason)) return
        runSync(email, interactive = reason == io.github.mackweb.browser.engine.AutoSyncPolicy.Reason.SIGN_IN) { ok, msg -> if (!ok) android.util.Log.i("GoogleAuth", "automatic sync: ${if (msg == DriveSync.NEEDS_CONSENT) "needs permission" else "failed"}") }
    }

    private val changeSync = Runnable { autoSync(io.github.mackweb.browser.engine.AutoSyncPolicy.Reason.LOCAL_CHANGE) }
    /** Bookmarks changed on this device: one sync a few seconds after the last change. */
    private fun localChange() { signals.ui.removeCallbacks(changeSync); signals.ui.postDelayed(changeSync, io.github.mackweb.browser.engine.AutoSyncPolicy.DEBOUNCE_MS) }

    /** Another profile's tabs were brought back; a profile was deleted or signed out. Set by the composition root. */
    var onSwitched: () -> Unit = {}
    var onRemoved: (String) -> Unit = {}
    /** An engine profile's data is about to be deleted: whatever still writes for it stops first. */
    var onDataWipe: (String) -> Unit = {}

    /** Answers kept in memory for the last profile (camera, microphone) must not carry over. */
    var onProfileLeft: () -> Unit = {}

    /** Site permissions and Shields modes belong to the active profile. */
    fun scopeStores() { sites.load(profiles.suffix()); shields.sites.load(profiles.suffix()) }
    private fun wipeGuestScope() { sites.load("_guest"); sites.clearAll(); shields.sites.load("_guest"); shields.sites.clearAll() }

    /** Brings back the saved private tabs, locked and unloaded. Set by the composition root. */
    var restorePrivate: () -> Unit = {}
    /** Runs after the session is saved and before a profile's tabs close: the lock sets its private tabs aside, so they are not wiped. */
    var leavePrivate: () -> Unit = {}
    /** A profile was deleted or its data cleared: what the lock kept for it goes too. */
    var forgetPrivate: (String) -> Unit = {}
    /** A profile was deleted: what other parts of the chrome stored under its id goes. Set by the composition root. */
    var forgetStored: (String) -> Unit = {}

    /** Runs before the first tabs are restored: "Clear when Mack closes" for a close that had no chance to run it. */
    var clearOnStart: () -> Unit = {}

    /** Restores the active profile's tabs (or one home tab). */
    fun start(openIntent: () -> Boolean) {
        avatars.retryMissing()
        scopeStores()
        clearOnStart()
        restoreTabs()
        if (!openIntent() && model.current == null) tabsCtl.openTab(null) // nothing saved, or the shown group is empty
        if (model.current == null) model.tabs.lastOrNull()?.let(tabsCtl::select) // the tab limit refused one: a tab is in front all the same
        signals.ui.postDelayed({ autoSync(io.github.mackweb.browser.engine.AutoSyncPolicy.Reason.OPEN) }, 3000) // after the first page is on screen
        signals.ui.postDelayed({ removeOldLeftovers() }, 6000)
    }

    private fun restoreTabs() {
        session.restore { u, pdf, title -> tabsCtl.restoreSaved(u, title, pdf) }
        val index = session.savedIndex(model.tabs.size)
        val shown = session.savedGroup()?.takeIf { model.groups.get(it) != null }
        restorePrivate()
        val front = model.tabs.getOrNull(index.coerceAtMost(model.tabs.lastIndex))
        // The group shown last comes back with a tab of its own in front. An empty one is left without a tab here: [start] opens it.
        if (shown != null) {
            model.activeGroup = shown
            if (model.visible().isNotEmpty()) tabsCtl.showGroup(shown, front)
        } else front?.let(tabsCtl::select)
    }

    /** Leaves the current profile (its open tabs are saved first) and opens [id] with its own cookies, history, bookmarks and tabs. */
    fun switchProfile(id: String) {
        if (id == profiles.activeId && !profiles.isGuest) return
        if (profiles.all().none { it.id == id }) return
        val wasGuest = profiles.isGuest
        onProfileLeft()
        engine.releaseWarm() // a spare view built for the old profile must never serve the new one
        engine.flushCookies(); keepTabStates(); session.save(); leavePrivate(); tabsCtl.closeAll()
        if (wasGuest) { BrowserStore(context, "_guest").wipe(); engine.deletePrivateData(); wipeGuestScope() }
        profiles.activate(id); scopeStores()
        store = BrowserStore(context, profiles.suffix())
        restoreTabs(); if (model.current == null) tabsCtl.openTab(null)
        listener.profileChanged(); listener.refreshSettings()
        toast(context.getString(R.string.profile_named, profiles.active.name))
        onSwitched()
        autoSync(io.github.mackweb.browser.engine.AutoSyncPolicy.Reason.OPEN)
    }

    /** The tabs are about to be torn down: their Back history is written first, so it is there on the way back. */
    private fun keepTabStates() = model.tabs.forEach(tabsCtl.states::save)

    /** A throwaway session on the private engine profile. Entering and leaving both wipe it. False when it was refused. */
    fun browseAsGuest(): Boolean {
        if (profiles.isGuest) return true
        // Without separate engine profiles a Guest would have the saved cookies and sign-ins: refused, like a private tab.
        if (!engine.supportsProfiles) { toast(context.getString(R.string.guest_needs_webview)); return false }
        onProfileLeft()
        engine.releaseWarm()
        engine.flushCookies(); keepTabStates(); session.save(); leavePrivate(); tabsCtl.closeAll()
        engine.deletePrivateData()
        store = BrowserStore(context, "_guest").also { it.wipe() }
        profiles.activate(ProfileRepository.GUEST); wipeGuestScope()
        tabsCtl.openTab(null)
        listener.profileChanged()
        toast(context.getString(R.string.guest_session_toast))
        return true
    }

    /** The avatar photo of a signed-in profile, or null for the monogram. */
    fun activePhoto() = profiles.active.let { a -> profiles.avatarFile(a.id).takeIf { a.account != null && it.exists() && it.length() > 0 }?.let { android.graphics.BitmapFactory.decodeFile(it.path) } }

    private fun lastSyncOf(id: String) = prefs.getLong("drive_sync_$id", 0L)

    /** "Last synced 3 min ago", or "Never synced". */
    fun syncStatus(id: String): String {
        if (id in syncNeedsConsent) return context.getString(R.string.sync_paused)
        val last = lastSyncOf(id).let { t -> if (t <= 0L) context.getString(R.string.never_synced) else context.getString(R.string.last_synced, android.text.format.DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS)) }
        return if ((syncFailures[id] ?: 0) > 0) context.getString(R.string.will_retry, last) else last
    }

    // ---- Google identity ----

    val googleAvailable get() = auth?.available == true

    // ---- a Google web sign-in offers the profile sign-in ----
    /** Whether each profile had a Google web session when last looked in this run. Nothing known counts as none, so a session found on the first Google page of a run asks once too. */
    private val webSession = HashMap<String, Boolean>()
    private val offered = HashSet<String>()
    /** True while a question would be in the way: a screen share, a call, the setup guide. Set by the composition root. */
    var linkBusy: () -> Boolean = { false }

    /**
     * A page of Google's finished loading in [tab]. If a Google web session has appeared since the last look and this profile
     * has no account, offer to sign the profile in ([io.github.mackweb.browser.engine.ProfileLinkOffer]). Only the existence of
     * the session cookies is checked; nothing is read from the page, so the account is the one the user picks on Android's sheet.
     */
    fun noteGoogleWeb(tab: io.github.mackweb.browser.engine.EngineTab) {
        if (tab.isPrivate || profiles.isGuest) return
        if (!io.github.mackweb.browser.engine.ProfileLinkOffer.isGoogleHost(UrlPolicy.hostOf(tab.url))) return
        val id = profiles.activeId
        val had = webSession[id] ?: false
        val has = accounts.hasSession(id, WebProvider.GOOGLE)
        if (has && !had && linkBusy()) return // asked later, at the next Google page, when nothing is in the way
        webSession[id] = has
        val declined = prefs.getBoolean(PrefKeys.LINK_OFFER_DECLINED + id, false)
        if (!io.github.mackweb.browser.engine.ProfileLinkOffer.shouldOffer(had, has, tab.isPrivate, profiles.isGuest, profiles.active.account != null, googleAvailable, declined, id in offered)) return
        offered += id
        signals.showPillFor(context.said(io.github.mackweb.browser.engine.ProfileLinkOffer.TEXT), listOf(
            context.said(io.github.mackweb.browser.engine.ProfileLinkOffer.YES) to { if (profiles.all().any { it.id == id }) signIn(id) },
            context.said(io.github.mackweb.browser.engine.ProfileLinkOffer.NO) to { prefs.edit { putBoolean(PrefKeys.LINK_OFFER_DECLINED + id, true) } },
        ), 20_000)
    }

    /** The one sign-in. [target] null creates a profile for the account. Every outcome is visible: a toast for success and failure, silence only on cancel. */
    fun signIn(target: String?) {
        val a = auth
        if (a == null || !a.available) { toast(context.getString(R.string.sign_in_unavailable)); return }
        if (target == null) ProfilePolicy.createBlockedReason(engine.supportsProfiles)?.let { toast(context.said(it)); return }
        a.signIn(target) { r ->
            when (r) {
                is SignInOutcome.Success -> {
                    listener.profileChanged(); listener.refreshSettings(); toast(context.accountMessage(r.message)); if (target == null) switchProfile(r.profileId)
                    if (r.profileId == profiles.activeId) { autoSync(io.github.mackweb.browser.engine.AutoSyncPolicy.Reason.SIGN_IN); offerGoogleWeb(r.profileId) }
                }
                SignInOutcome.Cancelled -> Unit
                is SignInOutcome.Failure -> toast(context.accountMessage(r.message))
            }
        }
    }

    /** Signs the active (or given) profile in; from Guest a new profile is created for the account. */
    fun signInActive() = signIn(if (profiles.isGuest) null else profiles.activeId)

    /** Clears the account, photo and this profile's Google web session. No other profile is touched. */
    fun signOutProfile(id: String) {
        engine.releaseWarm()
        auth?.signOut(id) ?: profiles.clearAccount(id, "user signed out")
        onRemoved(id) // tab sync belongs to the account that signed out
        WebProvider.entries.forEach { accounts.disconnect(id, it) }
        listener.profileChanged(); listener.refreshSettings()
    }

    // ---- Google on the web (Meet, Gmail, Maps) in the profile's own cookie jar ----

    /**
     * The profile was just signed in. Google's sites are a separate sign-in that no browser but Chrome can do from the Android
     * account, so if this profile has no Google web session, Google's own sign-in page is opened for it at once: Android's
     * autofill offers the saved account there, and nothing has to be found or tapped first.
     */
    private fun offerGoogleWeb(profileId: String) {
        if (profiles.isGuest || profileId != profiles.activeId || accounts.hasSession(profileId, WebProvider.GOOGLE)) return
        webSession[profileId] = false; offered += profileId // the web sign-in that follows must not ask about the profile again
        connectWebFor(profileId)
        toast(context.getString(R.string.one_more_step))
    }

    fun connectWebFor(profileId: String) {
        if (profiles.all().none { it.id == profileId }) { toast(context.getString(R.string.profile_gone)); return }
        if (profileId != profiles.activeId || profiles.isGuest) switchProfile(profileId)
        accounts.markConnected(profileId, WebProvider.GOOGLE)
        tabsCtl.openTab(WebProvider.GOOGLE.loginUrl)
    }

    fun disconnectWeb(profileId: String) { accounts.disconnect(profileId, WebProvider.GOOGLE); listener.refreshSettings(); toast(context.getString(R.string.web_session_signed_out)) }

    // ---- profile lifecycle ----

    /** The Chrome-style "Add profile" sheet: a name, a colour, and either Google or no account. */
    fun showAddProfile() {
        ProfilePolicy.createBlockedReason(engine.supportsProfiles)?.let { toast(context.said(it)); return }
        val kit = theme.kit
        var color = ProfileRepository.COLORS[profiles.all().size % ProfileRepository.COLORS.size]
        val (nameField, name) = kit.field(context.getString(R.string.name), "", "Profile ${profiles.all().size + 1}")
        val body = android.widget.LinearLayout(context).apply { orientation = android.widget.LinearLayout.VERTICAL }
        body.addView(nameField)
        body.addView(ProfileDialogs.colorDots(context, kit, color) { color = it })
        val dialog = kit.sheet(context.getString(R.string.add_profile_title), body, ok = context.getString(R.string.continue_without_account), cancel = context.getString(R.string.cancel)) {
            val n = name.text.toString().trim().ifEmpty { "Profile ${profiles.all().size + 1}" }
            val p = profiles.add(n); profiles.setColor(p.id, color); switchProfile(p.id); true
        }
        if (googleAvailable) body.addView(kit.smallButton(context.getString(R.string.sign_in_google), primary = true) {
            dialog.dismiss()
            signIn(null)
        }, android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(14) })
        dialog.show()
    }

    /** Rename and colour of one profile (the pencil on the card, Edit in Settings). Empty names are refused with a message. */
    fun editProfile(id: String) {
        val p = profiles.get(id) ?: run { toast(context.getString(R.string.profile_gone)); return }
        val kit = theme.kit
        var color = p.color
        val (nameField, name) = kit.field(context.getString(R.string.name), p.name, context.getString(R.string.name))
        val body = android.widget.LinearLayout(context).apply { orientation = android.widget.LinearLayout.VERTICAL }
        body.addView(nameField)
        body.addView(ProfileDialogs.colorDots(context, kit, color) { color = it })
        kit.sheet(context.getString(R.string.edit_profile), body, ok = context.getString(R.string.save)) {
            if (!profiles.rename(id, name.text.toString())) { toast(context.getString(R.string.name_empty)); false }
            else { profiles.setColor(id, color); listener.profileChanged(); listener.refreshSettings(); true }
        }.show()
    }

    fun removeProfile(id: String) {
        engine.releaseWarm()
        val p = profiles.get(id) ?: return
        if (!profiles.canRemove(id)) { toast(if (id == ProfileRepository.DEFAULT) context.getString(R.string.cannot_delete_personal) else context.getString(R.string.cannot_delete_only)); return }
        val whatGoes = if (engine.supportsProfiles) context.getString(R.string.profile_delete_all)
            else context.getString(R.string.profile_delete_shared)
        StyledDialog.show(context, theme.kit, context.getString(R.string.delete_named_question, p.name), context.getString(R.string.then_cannot_undo, whatGoes), positive = context.getString(R.string.delete), danger = true) {
                if (profiles.activeId == id) switchProfile(ProfileRepository.DEFAULT)
                val suffix = profiles.suffix(id)
                onDataWipe(profiles.engineProfile(id))
                BrowserStore(context, suffix).wipe()
                SavedPageStore(context, suffix).wipe()
                tabsCtl.states.wipe(suffix)
                prefs.edit { CloseCleaner.SESSION_KEYS.forEach { remove(it + suffix) }; remove("drive_sync_$id"); remove(PrefKeys.LINK_OFFER_DECLINED + id) }
                context.deleteSharedPreferences("site_settings$suffix"); context.deleteSharedPreferences("shields$suffix")
                newTabData?.forget(id)
                CloseCleaner.forgetChoices(prefs, suffix)
                forgetPrivate(id)
                onRemoved(id)
                forgetStored(id)
                val gone = engine.deleteProfile(profiles.engineProfile(id))
                accounts.forget(id); profiles.remove(id); TodoReminderCenter.sync(context); listener.refreshSettings()
                FaviconStore.shared?.forgetVisited() // after the profile is gone: the icons of its bookmarks and history are no longer kept
                toast(when {
                    gone -> context.getString(R.string.profile_deleted)
                    !engine.supportsProfiles -> context.getString(R.string.profile_deleted_shared)
                    else -> context.getString(R.string.profile_deleted_later)
                })
            }
    }

    /**
     * Once: removes what profiles deleted by earlier versions left on the device (web data, tab titles, pictures, counts).
     * [OrphanProfiles] decides which, and keeps anything it has a doubt about. Not marked as done while the profile list cannot be
     * relied on, so it is tried again at a later start.
     */
    private fun removeOldLeftovers() {
        if (prefs.getBoolean(PrefKeys.ORPHANS_REMOVED, false)) return
        fun text(name: String) = java.io.File(context.filesDir, name).let { f -> if (!f.exists()) null else runCatching { f.readText() }.getOrDefault("") }
        val known = OrphanProfiles.knownIds(text("profiles.json"), text("profiles.json.bak")) ?: return
        fun keys(file: String) = context.getSharedPreferences(file, Context.MODE_PRIVATE).all.keys.toSet()
        val gone = OrphanProfiles.find(context.dataDir, context.filesDir, context.noBackupFilesDir, known + profiles.all().map { it.id },
            OrphanProfiles.Keys(prefs.all.keys.toSet(), keys("web_accounts"), keys("newtab"), keys(DeviceSyncQueue.PREFS)))
        for (id in gone) {
            val suffix = profiles.suffix(id)
            engine.deleteProfile(profiles.engineProfile(id)) // first: it is written down, so a process that dies half way still finishes it
            prefs.edit { CloseCleaner.SESSION_KEYS.forEach { remove(it + suffix) } }
            newTabData?.forget(id)
            forgetStored(id)
            profiles.avatarFile(id).delete()
            java.io.File(context.filesDir, "saved_pages$suffix").delete() // only ever an empty folder here
            listOf("site_settings", "shields", "saved_pages").forEach { context.deleteSharedPreferences("$it$suffix") }
            context.deleteSharedPreferences("browser_data$suffix") // last: it is what gets the id found again
        }
        prefs.edit { putBoolean(PrefKeys.ORPHANS_REMOVED, true) }
        if (gone.isNotEmpty()) android.util.Log.i("Profiles", "removed what ${gone.size} deleted profile(s) had left")
    }

    /** Bookmarks, history, saved pages and cookies of one profile; the profile, its name and its Google account stay. */
    fun clearProfileData(id: String) {
        val p = profiles.get(id) ?: return
        StyledDialog.show(context, theme.kit, context.getString(R.string.clear_profile_title, p.name), context.getString(R.string.clear_profile_message), positive = context.getString(R.string.clear), danger = true) {
                onDataWipe(profiles.engineProfile(id))
                BrowserStore(context, profiles.suffix(id)).wipe()
                FaviconStore.shared?.forgetVisited()
                SavedPageStore(context, profiles.suffix(id)).wipe()
                tabsCtl.states.wipe(profiles.suffix(id))
                if (id == profiles.activeId) tabsCtl.forgetBackHistory()
                engine.clearProfileData(profiles.engineProfile(id))
                accounts.forget(id)
                if (id == profiles.activeId) { tabsCtl.cachedFilesCleared(); tabsCtl.clearLockedPrivate() } else forgetPrivate(id)
                if (id == profiles.activeId) store = BrowserStore(context, profiles.suffix())
                listener.profileChanged(); listener.refreshSettings(); toast(context.getString(R.string.data_cleared_for, p.name))
            }
    }

    /** The profile card under [anchor]. [touch] and [toolbarTop] come from the chrome's current geometry. */
    /** A service tile: loads in the current tab when that is the Start Page, otherwise in a new tab. */
    private fun openService(url: String) {
        val cur = model.current
        if (cur != null && cur.url == UrlPolicy.BLANK) cur.loadUrl(url) else tabsCtl.openTab(url)
    }

    fun showCard(host: View, anchor: View, touch: Boolean, toolbarTop: Int) {
        val kit = theme.kit
        val vis = Rect(); host.getWindowVisibleDisplayFrame(vis)
        val loc = IntArray(2); anchor.getLocationOnScreen(loc)
        val anchorOnTop = loc[1] < host.height / 2
        val room = io.github.mackweb.browser.engine.ProfileCardSizing.maxHeight(vis.top, vis.bottom, loc[1], loc[1] + anchor.height, anchorOnTop, touch, kit.dp(12), kit.dp(56), kit.dp(220))
        ProfileCard(context, kit).show(host, anchor, profiles, googleAvailable, canSync(), syncStatus(profiles.activeId), touch && !anchorOnTop, (host.height - toolbarTop).coerceAtLeast(0), room, ProfileActions(
            onSwitch = { switchProfile(it) },
            onEdit = { editProfile(profiles.activeId) },
            onAdd = { showAddProfile() },
            onGuest = { browseAsGuest() },
            onManage = { listener.openSettings(SettingsPage.Section.PROFILES) }, // mackdex://settings#profiles
            onSignIn = { signInActive() },
            onSignOut = { signOutProfile(profiles.activeId); toast(context.getString(R.string.signed_out_local)) },
            onSync = { syncBookmarks() },
            onTile = { when { it.startsWith("url:") -> { openService(it.removePrefix("url:")); Unit } else -> when (it) { "autofill" -> listener.openSettings(SettingsPage.Section.PASSWORDS); "history" -> listener.showPanel("history"); "downloads" -> listener.showPanel("downloads"); else -> listener.openSettings(null) } } },
        ))
    }
}

/** Small pieces shared by the profile dialogs. */
object ProfileDialogs {
    /** A row of colour dots; the picked one gets a ring. [onPick] gets the colour. */
    fun colorDots(context: Context, kit: Kit, selected: Int, onPick: (Int) -> Unit): View {
        val row = android.widget.LinearLayout(context).apply { gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(0, kit.dp(6), 0, 0) }
        val dots = ArrayList<View>()
        fun paint(sel: Int) = dots.forEachIndexed { i, d -> d.background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(ProfileRepository.COLORS[i]); if (ProfileRepository.COLORS[i] == sel) setStroke(kit.dp(3), kit.ink) }.let { android.graphics.drawable.InsetDrawable(it, kit.dp(8)) } }
        var picked = selected
        ProfileRepository.COLORS.forEachIndexed { i, c ->
            val d = View(context).apply { isClickable = true; isFocusable = true; contentDescription = context.getString(R.string.colour_number, i + 1); setOnClickListener { picked = c; paint(c); onPick(c) }; announceAs(android.widget.RadioButton::class.java, checked = { picked == c }) }
            dots += d; row.addView(d, android.widget.LinearLayout.LayoutParams(kit.dp(48), kit.dp(48))) // drawn as 32 dp dots
        }
        paint(selected)
        return row
    }
}
