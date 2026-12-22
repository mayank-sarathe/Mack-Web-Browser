package io.github.mackdex.browser.ui

import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Rect
import android.view.View
import androidx.core.content.edit
import io.github.mackdex.browser.engine.BrowserEngine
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
) {
    lateinit var listener: ProfileListener
    var store = BrowserStore(context, profiles.suffix())
        private set
    var auth: AuthManager? = null
    private fun toast(t: String) = signals.toast(t)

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
        session.save(); tabsCtl.closeAll()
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
        session.save(); tabsCtl.closeAll()
        engine.deletePrivateData()
        store = BrowserStore(context, "_guest").also { it.wipe() }
        profiles.activate(ProfileBook.GUEST); wipeGuestScope()
        tabsCtl.openTab(null)
        listener.profileChanged()
        toast("Guest session. Nothing is saved.")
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
                auth?.signOut(id)
                val gone = engine.deleteProfile(profiles.engineProfile(id))
                profiles.remove(id); listener.refreshSettings(); toast(if (gone) "Profile removed" else "Profile removed (web data is cleared on next start)")
            }.show()
    }

    /** The avatar photo of a signed-in profile, or null for the monogram. */
    fun activePhoto() = profiles.active.let { a -> profiles.avatarFile(a.id).takeIf { a.account != null && it.exists() && it.length() > 0 }?.let { android.graphics.BitmapFactory.decodeFile(it.path) } }

    /** The profile card under [anchor]. [touch] and [toolbarTop] come from the chrome's current geometry. */
    fun showCard(host: View, anchor: View, touch: Boolean, toolbarTop: Int) {
        val kit = theme.kit
        val vis = Rect(); host.getWindowVisibleDisplayFrame(vis)
        val loc = IntArray(2); anchor.getLocationOnScreen(loc)
        val room = if (touch) loc[1] - vis.top - kit.dp(12) else vis.bottom - (loc[1] + anchor.height) - kit.dp(56)
        ProfileCard(context, kit).show(host, anchor, profiles, auth, touch, (host.height - toolbarTop).coerceAtLeast(0), room.coerceAtLeast(kit.dp(220)), ProfileActions(
            onSwitch = { switchProfile(it) },
            onNewLocal = { kit.prompt("New local profile", "") { n -> val p = profiles.add(n); switchProfile(p.id) } },
            onGuest = { browseAsGuest() },
            onManage = { listener.openSettings(SettingsPage.Section.PROFILES) },
            onSignIn = { prov, newProfile ->
                val target = if (newProfile || profiles.isGuest) null else profiles.activeId
                if (auth?.begin(prov, target) != true) toast("Could not open the ${prov.label} sign-in page") else toast("Finish signing in in your browser, then come back")
            },
            onSignOut = { val id = profiles.activeId; auth?.signOut(id); listener.profileChanged(); listener.refreshSettings(); toast("Signed out. This profile is local again") },
            onTile = { when (it) { "autofill" -> listener.openSettings(SettingsPage.Section.PASSWORDS); "history" -> listener.showPanel("history"); "downloads" -> listener.showPanel("downloads"); else -> listener.openSettings(null) } },
        ))
    }
}
