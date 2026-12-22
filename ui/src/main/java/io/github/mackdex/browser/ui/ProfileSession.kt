package io.github.mackdex.browser.ui

import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Rect
import android.view.View
import androidx.core.content.edit
import io.github.mackdex.browser.engine.BrowserEngine
import io.github.mackdex.browser.engine.ProfilePolicy
import io.github.mackdex.browser.shields.ShieldsRequestFilter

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
    private val context: Context, private val prefs: SharedPreferences, private val engine: BrowserEngine, val profiles: ProfileBook,
    private val sites: SiteStore, private val shields: ShieldsRequestFilter, private val tabsCtl: TabController, private val model: TabsModel,
    private val session: SessionStore, private val signals: UiSignals, private val theme: ChromeTheme,
    val accounts: AccountSessionManager,
) {
    lateinit var listener: ProfileListener
    var store = BrowserStore(context, profiles.suffix())
        private set
    var auth: AuthManager? = null
    /** Reads the signed-in name, email and photo from the provider's account page and puts them on the active profile. */
    val scraper = AccountScraper(profiles, accounts, { auth?.available(Provider.GOOGLE) == true }) { listener.profileChanged(); listener.refreshSettings() }
    private fun toast(t: String) = signals.toast(t)

    /** Bookmark sync with the signed-in Google account's private Drive folder. */
    private val drive = DriveSync { context as? android.app.Activity }

    /** True when the active profile is signed in with Google, the only account sync works with. */
    fun canSync() = !profiles.isGuest && profiles.active.account.let { it != null && it.provider == Provider.GOOGLE.label && it.email.isNotBlank() }

    /** [done] gets the result message. Only the active profile's bookmarks are synced; guests never are. */
    /** The active profile's New Tab shortcut tiles; set by the composition root once the New Tab store exists. */
    var newTabData: io.github.mackdex.browser.engine.NewTabPrefs? = null

    fun syncBookmarks(done: (String) -> Unit = {}) {
        val email = profiles.active.account?.email
        if (!canSync() || email == null) { toast("Sign in with Google on this profile to sync"); return }
        val id = profiles.activeId; val st = store
        drive.sync(email,
            local = { st.syncState().copy(shortcuts = newTabData?.shortcutSync(id) ?: io.github.mackdex.browser.engine.SyncSet.EMPTY) },
            apply = { s -> st.applySync(s); newTabData?.applyShortcutSync(id, s.shortcuts) },
        ) { ok, msg -> if (ok) listener.profileChanged(); toast(msg); done(msg) }
    }

    /** Site permissions and Shields modes belong to the active profile. */
    fun scopeStores() { sites.load(profiles.suffix()); shields.sites.load(profiles.suffix()) }
    private fun wipeGuestScope() { sites.load("_guest"); sites.clearAll(); shields.sites.load("_guest"); shields.sites.clearAll() }

    /** Restores the active profile's tabs (or one home tab). */
    fun start(openIntent: () -> Boolean) {
        scopeStores()
        restoreTabs()
        if (!openIntent() && model.tabs.isEmpty()) tabsCtl.openTab(null)
    }

    private fun restoreTabs() {
        session.restore { u -> tabsCtl.openTab(u, select = false) }
        if (model.tabs.isNotEmpty()) tabsCtl.select(model.tabs[session.savedIndex(model.tabs.size)])
    }

    /** Leaves the current profile (its open tabs are saved first) and opens [id] with its own cookies, history, bookmarks and tabs. */
    fun switchProfile(id: String) {
        if (id == profiles.activeId && !profiles.isGuest) return
        if (profiles.all().none { it.id == id }) return
        val wasGuest = profiles.isGuest
        engine.flushCookies(); session.save(); tabsCtl.closeAll()
        if (wasGuest) { BrowserStore(context, "_guest").wipe(); engine.deletePrivateData(); wipeGuestScope() }
        profiles.activate(id); scopeStores()
        store = BrowserStore(context, profiles.suffix())
        restoreTabs(); if (model.tabs.isEmpty()) tabsCtl.openTab(null)
        listener.profileChanged(); listener.refreshSettings()
        toast("Profile: ${profiles.active.name}")
    }

    /** A throwaway session on the private engine profile. Entering and leaving both wipe it. */
    fun browseAsGuest() {
        if (profiles.isGuest) return
        engine.flushCookies(); session.save(); tabsCtl.closeAll()
        engine.deletePrivateData()
        store = BrowserStore(context, "_guest").also { it.wipe() }
        profiles.activate(ProfileBook.GUEST); wipeGuestScope()
        tabsCtl.openTab(null)
        listener.profileChanged()
        toast("Guest session. Nothing is saved.")
    }

    /** The one identity sign-in: Google through the Android account sheet when configured, else the provider's browser flow. [newProfile] creates a profile for the account. */
    fun signIn(prov: Provider, newProfile: Boolean) {
        val target = if (newProfile || profiles.isGuest) null else profiles.activeId
        val blocked = if (target == null) ProfilePolicy.createBlockedReason(engine.supportsProfiles) else null
        if (blocked != null) toast(blocked)
        else if (prov == Provider.GOOGLE && auth?.available(prov) == true) {
            auth?.beginNativeGoogle(target) { id, msg -> if (id != null) { listener.profileChanged(); listener.refreshSettings() }; toast(msg.ifBlank { "Signed in" }) }
        } else if (auth?.begin(prov, target) != true) toast("Could not open the ${prov.label} sign-in page") else toast("Finish signing in in your browser, then come back")
    }

    /** Signs one profile out: its account, photo, refresh token and web-session markers and cookies. No other profile is touched. */
    fun signOutProfile(id: String) {
        auth?.signOut(id)
        profiles.setAccount(id, null); profiles.avatarFile(id).delete()
        WebProvider.entries.forEach { accounts.disconnect(id, it) }
    }

    fun removeProfile(id: String) {
        if (id == ProfileBook.DEFAULT) return
        val p = profiles.all().firstOrNull { it.id == id } ?: return
        AlertDialog.Builder(context).setTitle("Remove ${p.name}?")
            .setMessage("Its bookmarks, history, cookies and logins on this device are deleted. This cannot be undone.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Remove") { _, _ ->
                if (profiles.activeId == id) switchProfile(ProfileBook.DEFAULT)
                val suffix = profiles.suffix(id)
                BrowserStore(context, suffix).wipe()
                prefs.edit { remove(PrefKeys.SESSION + suffix); remove(PrefKeys.GROUPS + suffix); remove(PrefKeys.INDEX + suffix) }
                context.deleteSharedPreferences("site_settings$suffix"); context.deleteSharedPreferences("shields$suffix")
                auth?.signOut(id); newTabData?.forget(id)
                val gone = engine.deleteProfile(profiles.engineProfile(id))
                accounts.forget(id); profiles.remove(id); listener.refreshSettings(); toast(if (gone) "Profile removed" else "Profile removed (web data is cleared on next start)")
            }.show()
    }

    /** Opens the provider's real sign-in page in a tab of the active profile. The session then lives in that profile's cookie jar. */
    fun connectWebFor(profileId: String, p: WebProvider) { if (profileId != profiles.activeId || profiles.isGuest) switchProfile(profileId); connectWeb(p) }

    fun connectWeb(p: WebProvider) {
        if (profiles.isGuest) { toast("Guest sessions keep nothing. Create or pick a profile to connect ${p.label}."); return }
        accounts.markConnected(profiles.activeId, p)
        tabsCtl.openTab(p.loginUrl)
    }

    /** After a new profile is created: offer to connect an account right away. Everything can be skipped. */
    fun offerConnect() {
        val kit = theme.kit
        val col = android.widget.LinearLayout(context).apply { orientation = android.widget.LinearLayout.VERTICAL; setPadding(kit.dp(16), kit.dp(4), kit.dp(16), 0) }
        col.addView(kit.text("Sign in once and Meet, Teams, Docs and Drive open already signed in for ${profiles.active.name}. Android keeps this browser\u2019s sessions apart from Gmail and other apps, and each profile has its own.", 13f, kit.mute))
        val dialog = kit.sheet("Connect an account", col, ok = "Skip", cancel = null) { true }
        val googleNative = auth?.available(Provider.GOOGLE) == true
        WebProvider.entries.forEach { p -> col.addView(kit.smallButton(if (p == WebProvider.GOOGLE && googleNative) "Sign in with Google" else "Connect ${p.label} Account", primary = true) { dialog.dismiss(); if (p == WebProvider.GOOGLE && googleNative) signIn(Provider.GOOGLE, false) else connectWeb(p) },
            android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(40)).apply { topMargin = kit.dp(8) }) }
        dialog.show()
    }

    /** Creates a profile, switches to it and offers to connect an account. */
    fun addProfile(name: String) {
        ProfilePolicy.createBlockedReason(engine.supportsProfiles)?.let { toast(it); return }
        val p = profiles.add(name); switchProfile(p.id); offerConnect()
    }

    /** The avatar photo of a signed-in profile, or null for the monogram. */
    fun activePhoto() = profiles.active.let { a -> profiles.avatarFile(a.id).takeIf { a.account != null && it.exists() && it.length() > 0 }?.let { android.graphics.BitmapFactory.decodeFile(it.path) } }

    /** The profile card under [anchor]. [touch] and [toolbarTop] come from the chrome's current geometry. */
    fun showCard(host: View, anchor: View, touch: Boolean, toolbarTop: Int) {
        val kit = theme.kit
        val vis = Rect(); host.getWindowVisibleDisplayFrame(vis)
        val loc = IntArray(2); anchor.getLocationOnScreen(loc)
        val room = if (touch) loc[1] - vis.top - kit.dp(12) else vis.bottom - (loc[1] + anchor.height) - kit.dp(56)
        ProfileCard(context, kit).show(host, anchor, profiles, auth, accounts, touch, (host.height - toolbarTop).coerceAtLeast(0), room.coerceAtLeast(kit.dp(220)), ProfileActions(
            onSwitch = { switchProfile(it) },
            onNewLocal = { kit.prompt("New local profile", "") { n -> addProfile(n) } },
            onGuest = { browseAsGuest() },
            onManage = { listener.openSettings(SettingsPage.Section.PROFILES) }, // mackdex://settings#profiles
            onSignIn = { prov, newProfile -> signIn(prov, newProfile) },
            onSignOut = { val id = profiles.activeId; signOutProfile(id); listener.profileChanged(); listener.refreshSettings(); toast("Signed out. This profile is local again") },
            onConnectWeb = { connectWeb(it) },
            onDisconnectWeb = { p -> accounts.disconnect(profiles.activeId, p); listener.profileChanged(); toast("${p.label} signed out of this profile only") },
            onTile = { when (it) { "autofill" -> listener.openSettings(SettingsPage.Section.PASSWORDS); "history" -> listener.showPanel("history"); "downloads" -> listener.showPanel("downloads"); else -> listener.openSettings(null) } },
        ))
    }
}
