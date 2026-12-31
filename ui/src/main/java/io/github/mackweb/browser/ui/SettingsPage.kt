package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.ClearOnClose
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.mackweb.browser.engine.GuideText
import io.github.mackweb.browser.shields.ShieldsMode

class FilterRow(val title: String, val source: String, val rules: Int?, val license: String, val active: Boolean, val note: String)

/** Everything the settings page reads or changes. Implemented by the browser view. */
interface SettingsHost {
    /** Opens the private area, which lets the user in itself; null where there is none. Settings says nothing else about it. */
    val openPrivateTabs: (() -> Unit)? get() = null
    /** To-Do deadline reminders, on by default. */
    var deadlineReminders: Boolean
    /** False when Android only lets a reminder arrive roughly on time ("Alarms & reminders" is off for Mack). */
    val exactReminders: Boolean get() = true
    fun openExactReminderSettings() {}
    /** True on Xiaomi's system, where Autostart decides whether reminders survive the app being swiped away. */
    val autostartHint: Boolean get() = false
    fun openAppDetails() {}
    /** The single-column page moved to [fragment] (a section) or back to the list (null): the tab address follows. */
    fun sectionShown(fragment: String?) {}
    /** Opens the setup guide again, from its first choice. */
    fun openSetupGuide() {}
    /** Android's default-browser role: (this device has it, Mack holds it). */
    fun browserRole(): Pair<Boolean, Boolean> = false to false
    /** Android's own question; asked only from the button's tap. */
    fun requestBrowserRole(done: (Boolean) -> Unit) = done(false)
    val profiles: ProfileRepository
    val sites: SiteStore
    val search: SearchBook
    var shieldsDefault: ShieldsMode
    /** "Hide cookie banners" for every site: follows the default level (off in Standard) until switched. */
    var cookieBanners: Boolean
    /** "Fingerprinting protection" for every site, off by default. */
    var fingerprintProtection: Boolean
    /** "Allow sign-in & SSO scripts": the Google, Microsoft and Apple sign-in allowlist in the filter. */
    var ssoProtection: Boolean
    /** Measured WebAuthn (passkey) support of the installed WebView. */
    val webAuthnStatus: String
    val autofillStatus: String
    /** "Block third-party cookies", on by default. */
    var blockThirdPartyCookies: Boolean
    /** "Allow sign-in & SSO cookies": third-party cookies on sign-in and meeting origins even while they are blocked. */
    var ssoCookies: Boolean
    /** "Block screenshots in private tabs", on by default. */
    var blockPrivateScreenshots: Boolean
    /** The proxy row's second line, and the card behind it. */
    val proxySummary: String
    fun openProxySettings()
    /** "Fetch site icons from an icon service when a site has none": off means only the site itself is contacted. */
    var iconService: Boolean
    /** The mic in an address bar not typed in. Off by default. */
    var voiceSearch: Boolean
    /** Data Saver / Fast Browse: Save-Data header, lazy images, no autoplay. Default off. */
    var dataSaver: Boolean
    /** "Global Privacy Control on every request", off by default. */
    var gpcEverywhere: Boolean
    val gpcEverywhereSupported: Boolean
    /** "Play in background", default off. */
    var backgroundPlay: Boolean
    /** "Auto-update filter lists" (on by default). */
    var autoUpdateLists: Boolean
    /** One row per filter list: title, where the copy in use came from, rule count (null when not loaded) and whether it is active. */
    fun filterListRows(): List<FilterRow>
    /** "Last updated: ..." text for the filter lists. */
    fun filterLastUpdated(): String
    /** Runs a conditional download of every needed list off the UI thread; [done] gets a one-line result on the UI thread. */
    fun checkFilterUpdates(done: (String) -> Unit)
    /** "Send anonymous usage counts", on by default. */
    var usageCounts: Boolean get() = false; set(_) {}
    fun showUsageCounts() {}
    /** "Check for new versions", on by default. */
    var updateCheck: Boolean get() = false; set(_) {}
    /** The number of a newer version that is out, or null. */
    val updateAvailable: String? get() = null
    fun updateStatus(): String = ""
    /** Asks GitHub now; [done] gets a one-line result on the UI thread. */
    fun checkForUpdate(done: (String) -> Unit) {}
    /** Opens the newer version's release page in a tab. */
    fun openUpdate() {}
    /** Skip YouTube sponsor segments (SponsorBlock), default off. */
    var sponsorBlock: Boolean
    var sponsorCategories: Set<String>
    var themeChoice: ThemeChoice
    var language: AppLanguage
    var styleChoice: LayoutStyle
    var materialYou: Boolean
    var addressBar: io.github.mackweb.browser.engine.AddressBarPosition
    /** The saved tab layout: top strip, or a panel on the start or end edge. */
    var tabLayout: io.github.mackweb.browser.engine.TabBarPosition
    var tabPanelMode: io.github.mackweb.browser.engine.TabPanelMode
    var tabPanelHoverOpen: Boolean
    val tabPanelWidthDp: Int
    fun resetTabPanelWidth()
    /** Why this window does not show the saved tab layout right now ("Side tabs need a wider window..."), or null when it does. */
    val tabLayoutNote: String?
    /** Right-to-left layout: the side labels swap so "Left" is always the left of the screen. */
    val rtl: Boolean
    var dockClearance: io.github.mackweb.browser.engine.DockClearance
    var appBars: io.github.mackweb.browser.engine.AppBars
    var appButtonLeft: Boolean
    var miniEverywhere: Boolean
    var miniSoundAway: Boolean
    var hideSystemBars: Boolean
    var bookmarksBar: io.github.mackweb.browser.engine.BookmarksBarMode
    var desktopByDefault: Boolean
    /** "Force zoom": pinch to zoom even where a site blocks it, off by default. */
    var forceZoom: Boolean
    val canSplit: Boolean
    val splitOn: Boolean
    fun setSplit(on: Boolean)
    fun layoutReadout(): String
    fun blockedToday(): Int
    fun filterEngineName(): String
    fun engineName(): String
    fun appVersion(): String
    fun downloadCount(): Int
    /** 0 = Auto (8 connections), otherwise 1, 4, 8 or 16. */
    var downloadThreads: Int
    var downloadMax: Int
    var downloadWifiOnly: Boolean
    /** Settings > Downloads > Ask where to save files (the "Choose where to download" dialog). */
    var downloadAskWhere: Boolean
    /** Show a PDF a page links to in Mack instead of downloading it. */
    var openPdfs: Boolean
    /** Where downloads go when the dialog is off: "Downloads", "Downloads/Mack" or the name of a chosen folder. */
    fun downloadFolderLabel(): String
    /** True while the phone (Touch) chrome is applied; with a narrow window it makes Settings a single column. */
    val touchChrome: Boolean
    /** Same as the top-right Monitor/Phone button. */
    fun toggleLayout()

    fun switchProfile(id: String)
    fun showAddProfile()
    fun editProfile(id: String)
    fun setProfileColor(id: String, color: Int)
    fun removeProfile(id: String)
    fun clearProfileData(id: String)
    val googleAvailable: Boolean
    fun signInProfile(id: String)
    fun signOutProfile(id: String)
    fun googleWebActive(id: String): Boolean
    fun connectGoogleWeb(id: String)
    fun disconnectGoogleWeb(id: String)
    /** Bookmark sync works for the active profile when it is signed in with Google. */
    val canSyncBookmarks: Boolean
    fun syncStatus(id: String): String
    var autoSync: Boolean
    fun syncBookmarks(done: (String) -> Unit)
    fun browseAsGuest()
    /** Tab sync's rows for the active profile; null where it is not offered. */
    fun deviceSyncView(): View? = null

    fun openDownloads()
    fun openAutofillSettings()
    fun confirmClearData()
    fun clearHistory()
    /** "Clear when Mack closes", for the active profile. */
    var clearHistoryOnClose: Boolean
    var clearTabsOnClose: Boolean
    var clearCookiesOnClose: Boolean
    fun resetAppearance()
    fun resetSitePermissions()
    fun prompt(title: String, initial: String, ok: (String) -> Unit)
    fun openAbout()
    fun openTranslateSettings() {}
    fun close()
}

/**
 * Full-page settings: a left rail (icons only when the window is narrow, measured against the rail itself) and a searchable content column.
 * The section list, wording and the card shapes follow the active layout style through [Kit].
 */
class SettingsPage(private val context: Context, private var kit: Kit, private val host: SettingsHost) {
    enum class Section(@androidx.annotation.StringRes val label: Int, val icon: String) {
        PROFILES(R.string.section_profiles, "user"), SEARCH(R.string.section_search, "search"), PRIVACY(R.string.section_privacy, "shield"), APPEARANCE(R.string.section_appearance, "palette"),
        DOWNLOADS(R.string.downloads, "download"), PERMISSIONS(R.string.section_permissions, "lock"), PASSWORDS(R.string.section_passwords, "key"),
        RESET(R.string.section_reset, "reset"), ABOUT(R.string.section_about, "info")
    }

    private fun named(s: Section) = context.getString(s.label)

    private class Entry(val keywords: String, val build: () -> View)

    val root = FrameLayout(context).apply { visibility = View.GONE; setBackgroundColor(kit.surfaceCanvas); isClickable = true }
    private var section = Section.PROFILES
    private var query = ""
    private var rail: LinearLayout? = null
    private var content: LinearLayout? = null
    private var iconOnly = false
    private val nav = io.github.mackweb.browser.engine.SinglePaneNav()
    private var single = false
    private var header: LinearLayout? = null
    private fun wantsSingle() = io.github.mackweb.browser.engine.PhoneLayout.singleColumn(
        (if (root.width > 0) root.width else context.resources.displayMetrics.widthPixels) / context.resources.displayMetrics.density, host.touchChrome)

    /** Back inside the single-column flow goes from a category to the list; false when there is nothing to step back to. */
    fun onBack(): Boolean = isOpen && single && query.isEmpty() && nav.back().also { if (it) renderSingle() }
    val isOpen get() = root.visibility == View.VISIBLE

    init {
        root.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or2, _ ->
            val w = r - l
            if (isOpen && wantsSingle() != single) { build(); return@addOnLayoutChangeListener }
            if (single) return@addOnLayoutChangeListener
            val narrow = w < kit.dp(220) * 3.2f // the rail keeps its labels while the content column can still be 2.2x as wide
            if (isOpen && (narrow != iconOnly || (r - l) != (or2 - ol))) { iconOnly = narrow; renderRail() }
            if (isOpen) fitContent()
        }
    }

    fun restyle(k: Kit) { kit = k; root.setBackgroundColor(k.surfaceCanvas); if (isOpen) build() }

    fun open(s: Section? = null) {
        if (s != null) { section = s; nav.open(s.name) } else nav.reset()
        query = ""; updateResult = null; root.visibility = View.VISIBLE; build()
    }
    fun close() { root.visibility = View.GONE; host.close() }
    fun refresh() { if (isOpen) renderContent() }

    private fun build() {
        root.removeAllViews()
        single = wantsSingle()
        if (single) { buildSingle(); return }
        val row = LinearLayout(context)
        rail = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(10), kit.dp(14), kit.dp(10), kit.dp(10)); setBackgroundColor(kit.surfaceChrome) }
        content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        row.addView(rail, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        row.addView(View(context).apply { setBackgroundColor(kit.line) }, LinearLayout.LayoutParams(1, ViewGroup.LayoutParams.MATCH_PARENT))
        val right = FrameLayout(context)
        val sv = ScrollView(context).apply { isFillViewport = true; addView(FrameLayout(context).apply { addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL)) }) }
        right.addView(sv)
        row.addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        root.addView(row, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        iconOnly = root.width in 1 until (kit.dp(220) * 3.2f).toInt()
        renderRail(); renderContent()
    }

    // ---- single column (phone): a category list, then one category full width under a "back to Settings" header ----

    private fun buildSingle() {
        rail = null
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(kit.surfaceChrome); setPaddingRelative(kit.dp(6), 0, kit.dp(12), 0) }
        content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(56)))
        col.addView(View(context).apply { setBackgroundColor(kit.line) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
        col.addView(ScrollView(context).apply { isFillViewport = true; addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        renderSingle()
    }

    private fun renderSingle() {
        val h = header ?: return; val c = content ?: return
        val detail = nav.current?.let { n -> Section.entries.firstOrNull { it.name == n } }.takeIf { query.isEmpty() }
        if (detail != null) section = detail
        if (query.isEmpty()) host.sectionShown(nav.fragment)
        h.removeAllViews()
        val back = kit.icon(if (detail != null) "back" else "close", kit.ink, 22).apply {
            setPadding(kit.dp(13), kit.dp(13), kit.dp(13), kit.dp(13)); background = kit.ripple(null, kit.dp(24))
            contentDescription = if (detail != null) context.getString(R.string.back_to_settings) else context.getString(R.string.close_settings)
            setOnClickListener { if (detail != null) { nav.back(); renderSingle() } else close() }
        }
        h.addView(back, LinearLayout.LayoutParams(kit.dp(48), kit.dp(48)))
        h.addView(kit.text(if (detail != null) context.getString(R.string.settings_breadcrumb, named(detail)) else context.getString(R.string.settings), if (detail != null) 17f else 20f, kit.ink, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPaddingRelative(kit.dp(4), 0, 0, 0) })
        c.removeAllViews()
        c.setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(28))
        results = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        if (detail == null) {
            c.addView(kit.searchField(context.getString(R.string.search_settings)) { q -> query = q.trim(); renderSingleResults() }.also { sf -> (sf.getChildAt(1) as? android.widget.EditText)?.setText(query) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(48)).apply { bottomMargin = kit.dp(8) })
        }
        c.addView(results, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        renderSingleResults()
    }

    private fun renderSingleResults() {
        val box = results ?: return
        box.removeAllViews()
        val detail = nav.current != null && query.isEmpty()
        when {
            detail -> addCards(box, entries(section))
            query.isNotEmpty() -> renderResults()
            else -> {
                val card = kit.card()
                Section.entries.forEachIndexed { i, s ->
                    if (i > 0) card.addView(kit.hairline(56))
                    card.addView(LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(kit.dp(16), 0, kit.dp(12), 0); contentDescription = named(s); isClickable = true; background = kit.ripple(null)
                        addView(kit.icon(s.icon, kit.accent, 22), LinearLayout.LayoutParams(kit.dp(22), kit.dp(22)))
                        addView(kit.text(named(s), 16f, kit.ink).apply { setPaddingRelative(kit.dp(16), 0, 0, 0) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        addView(kit.icon("forward", kit.faint, 18), LinearLayout.LayoutParams(kit.dp(18), kit.dp(18)))
                        setOnClickListener { nav.open(s.name); renderSingle() }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(56)))
                }
                box.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
        }
    }

    private fun renderRail() {
        val r = rail ?: return
        r.removeAllViews()
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(4), 0, kit.dp(4), kit.dp(10)) }
        head.addView(kit.icon("close", kit.mute, 18).apply { setPadding(kit.dp(15), kit.dp(15), kit.dp(15), kit.dp(15)); background = kit.ripple(null, kit.dp(20)); contentDescription = context.getString(R.string.close_settings); setOnClickListener { close() }; announceAs() }, LinearLayout.LayoutParams(kit.dp(48), kit.dp(48)))
        if (!iconOnly) head.addView(kit.text(context.getString(R.string.settings), 20f, kit.ink, true).apply { setPaddingRelative(kit.dp(6), 0, 0, 0); isAccessibilityHeading = true })
        r.addView(head)
        for (s in Section.entries) {
            val on = s == section && query.isEmpty()
            val item = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(12), 0, kit.dp(12), 0); contentDescription = named(s)
                background = kit.ripple(if (on) kit.shape(kit.accentSoft, kit.radius) else null)
                setOnClickListener { section = s; query = ""; renderRail(); renderContent() }
                announceAs(selected = { on })
            }
            item.addView(kit.icon(s.icon, if (on) kit.accent else kit.mute, 20), LinearLayout.LayoutParams(kit.dp(20), kit.dp(20)))
            if (!iconOnly) item.addView(kit.text(named(s), 14f, if (on) kit.accent else kit.ink, on).apply { setPaddingRelative(kit.dp(12), 0, 0, 0) })
            r.addView(item, LinearLayout.LayoutParams(if (iconOnly) kit.dp(48) else kit.dp(220), kit.dp(48)).apply { bottomMargin = kit.dp(2) })
        }
        if (!iconOnly) r.layoutParams = (r.layoutParams as LinearLayout.LayoutParams)
    }

    private fun renderContent() {
        if (single) { renderSingle(); return }
        val c = content ?: return
        c.removeAllViews()
        c.setPadding(kit.dp(20), kit.dp(16), kit.dp(20), kit.dp(32))
        c.addView(kit.searchField(context.getString(R.string.search_settings)) { q -> query = q.trim(); renderResults() }.also { sf ->
            (sf.getChildAt(1) as? android.widget.EditText)?.setText(query)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(48)).apply { bottomMargin = kit.dp(4) })
        results = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        c.addView(results, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        renderResults()
        fitContent()
    }

    /** The column is at most 720 dp but never wider than the pane beside the rail, so a narrow window cannot clip it on both sides. */
    private fun fitContent() {
        val c = content ?: return
        val pane = (c.parent as? View)?.width ?: 0
        val lp = c.layoutParams as? FrameLayout.LayoutParams ?: return
        val w = if (pane > 0) minOf(kit.dp(720), pane) else ViewGroup.LayoutParams.MATCH_PARENT
        if (lp.width != w) { lp.width = w; c.layoutParams = lp }
    }

    private var results: LinearLayout? = null

    private fun renderResults() {
        val box = results ?: return
        box.removeAllViews()
        if (query.isEmpty()) { box.addView(heading(named(section))); addCards(box, entries(section)); renderRail(); return }
        var any = false
        for (s in Section.entries) {
            // The keywords are English. Words typed in another script are also looked for in what the entry shows.
            val shown = query.any { it.code > 127 }
            val hit = entries(s).filter { (it.keywords + " " + named(s)).contains(query, true) || (shown && wordsOf(it.build()).contains(query, true)) }
            if (hit.isNotEmpty()) { any = true; box.addView(kit.section(named(s))); addCards(box, hit) }
        }
        if (!any) box.addView(kit.empty("search", context.getString(R.string.nothing_matches, query), context.getString(R.string.settings_search_tip)))
        renderRail()
    }

    private fun wordsOf(v: View): String = when (v) {
        is android.widget.TextView -> v.text.toString()
        is ViewGroup -> (0 until v.childCount).joinToString(" ") { wordsOf(v.getChildAt(it)) }
        else -> ""
    }

    private fun heading(t: String) = kit.text(t, 22f, kit.ink, true).apply { setPadding(kit.dp(4), kit.dp(14), kit.dp(4), kit.dp(10)) }

    private fun addCards(box: LinearLayout, list: List<Entry>) {
        val card = kit.card()
        list.forEachIndexed { i, e -> if (i > 0) card.addView(kit.hairline(12)); card.addView(e.build()) }
        box.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    /** The switch, and under it only what can still make a reminder late or lost on this device. */
    private fun reminderSettings() = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(kit.toggleRow(context.getString(R.string.deadline_reminders), context.getString(R.string.deadline_reminders_note),
            host.deadlineReminders, { host.deadlineReminders = it; refresh() }, kit.icon("check", kit.mute)))
        fun hint(text: String, button: String, onClick: () -> Unit) = addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setPaddingRelative(kit.dp(48), 0, kit.dp(14), kit.dp(10))
            addView(kit.text(text, 12f, kit.mute).apply { setPadding(0, 0, 0, kit.dp(6)) })
            addView(kit.smallButton(button, onClick = onClick))
        })
        if (!host.deadlineReminders) return@apply
        if (!host.exactReminders) hint(context.getString(R.string.reminders_late), context.getString(R.string.allow_exact_time)) { host.openExactReminderSettings() }
        if (host.autostartHint) hint(context.getString(R.string.autostart_hint), context.getString(R.string.open_app_info)) { host.openAppDetails() }
    }

    private fun note(t: String) = kit.text(t, 12.5f, kit.mute).apply { setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(12)) }
    private fun block(title: String, body: View) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(14))
        addView(kit.text(title, 14f, kit.ink, true).apply { setPadding(0, 0, 0, kit.dp(8)) }); addView(body)
    }
    private fun engineBadge(e: io.github.mackweb.browser.engine.SearchEngine, size: Int = 28) = kit.engineIcon(e, size)

    private fun searchEntries(): List<Entry> {
        val sb = host.search
        val list = ArrayList<Entry>()
        sb.all().forEach { e ->
            list += Entry("search engine default ${e.name} ${e.keyword}") {
                val on = e.id == sb.defaultId
                val trailing = LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    if (!e.builtIn) {
                        addView(kit.smallButton(context.getString(R.string.edit)) { editEngine(e) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = kit.dp(6) })
                        addView(kit.smallButton(context.getString(R.string.delete), danger = true) { sb.delete(e.id); refresh() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = kit.dp(6) })
                    }
                    if (on) addView(kit.icon("check", kit.accent, 20))
                }
                kit.row(engineBadge(e), e.name, context.getString(R.string.engine_keyword_hint, e.keyword), trailing) { sb.defaultId = e.id; refresh() }
            }
        }
        list += Entry("add custom search engine keyword url") { kit.row(kit.icon("userAdd", kit.accent), context.getString(R.string.add_search_engine), context.getString(R.string.add_engine_note), null) { editEngine(null) } }
        list += Entry("search suggestions autocomplete privacy") {
            kit.toggleRow(context.getString(R.string.search_suggestions), context.getString(R.string.search_suggestions_note, sb.default.name), sb.suggestions, { sb.suggestions = it }, kit.icon("search", kit.mute))
        }
        list += Entry("voice search microphone mic speech speak") {
            kit.toggleRow(context.getString(R.string.voice_search), context.getString(R.string.voice_search_note), host.voiceSearch, { host.voiceSearch = it }, kit.icon("mic", kit.mute))
        }
        return list
    }

    private fun editEngine(e: io.github.mackweb.browser.engine.SearchEngine?) {
        val (n, nf) = kit.field(context.getString(R.string.name), e?.name.orEmpty(), context.getString(R.string.my_engine))
        val (k, kf) = kit.field(context.getString(R.string.keyword), e?.keyword.orEmpty(), "@yt")
        val (u, uf) = kit.field(context.getString(R.string.query_url), e?.template.orEmpty(), "https://example.com/search?q=%s")
        val err = kit.text("", 12f, kit.danger)
        val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(n); addView(k); addView(u); addView(err) }
        kit.sheet(if (e == null) context.getString(R.string.add_search_engine) else context.getString(R.string.edit_search_engine), body, context.getString(R.string.save)) {
            val m = host.search.save(e?.id, nf.text.toString(), kf.text.toString(), uf.text.toString())
            if (m != null) { err.text = context.said(m); false } else { refresh(); true }
        }.show()
    }

    /** The filter-list breakdown with its "Last updated" line and the manual check button. */
    private fun filterListsBlock(): View {
        val b = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        b.addView(kit.text(context.getString(R.string.filter_lists), 14f, kit.ink, true))
        b.addView(kit.text(host.filterEngineName(), 12f, kit.mute).apply { setPadding(0, kit.dp(2), 0, kit.dp(6)) })
        host.filterListRows().forEach { r ->
            val rules = r.rules?.let { context.getString(R.string.rules_count, "%,d".format(it)) } ?: "-"
            b.addView(kit.text("${if (r.active) "•" else "○"} ${r.title}  ·  ${r.source}  ·  $rules", 12f, if (r.active) kit.ink else kit.faint).apply { setPadding(0, kit.dp(2), 0, 0) })
        }
        val last = kit.text(host.filterLastUpdated(), 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, kit.dp(6)) }
        b.addView(last)
        b.addView(kit.smallButton(context.getString(R.string.check_filter_updates)) {
            last.text = context.getString(R.string.checking)
            host.checkFilterUpdates { msg -> last.text = msg; refresh() }
        })
        return b.apply { setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(14)) }
    }

    /** The result of the last "Check now" on this page. */
    private var updateResult: String? = null

    private fun updateBlock(): View {
        val b = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        b.addView(kit.text(context.getString(R.string.new_versions), 14f, kit.ink, true))
        val status = kit.text(updateResult ?: host.updateStatus(), 12f, kit.mute).apply { setPadding(0, kit.dp(4), 0, kit.dp(8)) }
        b.addView(status)
        val buttons = LinearLayout(context)
        fun add(v: View) { buttons.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = kit.dp(6) }) }
        add(kit.smallButton(context.getString(R.string.check_now)) {
            status.text = context.getString(R.string.checking)
            host.checkForUpdate { msg -> updateResult = msg; refresh() }
        })
        if (host.updateAvailable != null) add(kit.smallButton(context.getString(R.string.view_release), primary = true) { host.openUpdate() })
        b.addView(buttons)
        return b.apply { setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(14)) }
    }

    private fun sponsorCategories(): View {
        val b = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        b.addView(kit.text(context.getString(R.string.skip_segments), 14f, kit.ink, true))
        val labels = mapOf("sponsor" to context.getString(R.string.sb_sponsors), "intro" to context.getString(R.string.sb_intros), "outro" to context.getString(R.string.sb_outros), "selfpromo" to context.getString(R.string.sb_selfpromo))
        for (c in io.github.mackweb.browser.engine.SponsorBlock.CATEGORIES) {
            val on = c in host.sponsorCategories
            val cb = android.widget.CheckBox(context).apply { text = labels[c]; isChecked = on; setTextColor(kit.ink); isEnabled = c != "sponsor"
                setOnCheckedChangeListener { _, v -> host.sponsorCategories = if (v) host.sponsorCategories + c else host.sponsorCategories - c } }
            b.addView(cb)
        }
        return b.apply { setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(14)) }
    }

    private fun chevron() = kit.icon("chevron", kit.faint, 16)

    private fun entries(s: Section): List<Entry> = when (s) {
        Section.PROFILES -> profileEntries()
        Section.SEARCH -> searchEntries()
        Section.PRIVACY -> listOf(
            Entry("block trackers ads default shields standard strict off") {
                block(context.getString(R.string.block_trackers_ads), kit.segmented(ShieldsMode.entries.map { it.words(context) }, host.shieldsDefault.ordinal) { host.shieldsDefault = ShieldsMode.entries[it]; refresh() }.also { }) .also { b ->
                    b.addView(kit.text(when (host.shieldsDefault) {
                        ShieldsMode.STANDARD -> context.getString(R.string.shields_standard_note)
                        ShieldsMode.STRICT -> context.getString(R.string.shields_strict_note)
                        ShieldsMode.MAXIMUM -> context.getString(R.string.shields_maximum_note)
                        ShieldsMode.OFF -> context.getString(R.string.shields_off_note_settings)
                    }, 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                }
            },
            Entry("hide cookie banners consent notices popups gdpr") { kit.toggleRow(context.getString(R.string.hide_cookie_banners), context.getString(R.string.hide_cookie_banners_note), host.cookieBanners, { host.cookieBanners = it }, kit.icon("shield", kit.accent)) },
            Entry("fingerprinting protection canvas audio tracking privacy") { kit.toggleRow(context.getString(R.string.fingerprint_protection), context.getString(R.string.fingerprint_protection_note), host.fingerprintProtection, { host.fingerprintProtection = it }, kit.icon("shield", kit.accent)) },
            Entry("block third-party cookies cross-site tracking privacy") { kit.toggleRow(context.getString(R.string.block_third_party_cookies), context.getString(R.string.block_third_party_cookies_note), host.blockThirdPartyCookies, { host.blockThirdPartyCookies = it }, kit.icon("shield", kit.accent)) },
            Entry("sign-in sso cookies google microsoft apple login allow") { kit.toggleRow(context.getString(R.string.allow_sso_cookies), context.getString(R.string.allow_sso_cookies_note), host.ssoCookies, { host.ssoCookies = it }, kit.icon("key", kit.accent)) },
            Entry("sign-in sso scripts protection allowlist one tap google microsoft apple") { kit.toggleRow(context.getString(R.string.sign_in_protection), context.getString(R.string.sign_in_protection_note), host.ssoProtection, { host.ssoProtection = it }, kit.icon("shield", kit.accent)) },
            Entry("site icons favicon icon service duckduckgo bookmarks fetch") { kit.toggleRow(context.getString(R.string.icon_fallback), context.getString(R.string.icon_fallback_note), host.iconService, { host.iconService = it }, kit.icon("shield", kit.mute)) },
            Entry("block screenshots screen recording private tabs incognito recents") { kit.toggleRow(context.getString(R.string.block_private_screenshots), context.getString(R.string.block_private_screenshots_note), host.blockPrivateScreenshots, { host.blockPrivateScreenshots = it }, kit.icon("private", kit.accent)) },
            Entry("proxy http https socks network server") { kit.row(kit.icon("shield", kit.mute), context.getString(R.string.proxy), host.proxySummary, chevron()) { host.openProxySettings() } },
            *(host.openPrivateTabs?.let { open -> arrayOf(Entry("private tabs incognito") {
                val button = kit.smallButton(context.getString(R.string.open)) { open() }.apply {
                    minHeight = kit.dp(48); minimumHeight = kit.dp(48); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                }
                kit.row(kit.icon("private", kit.accent), context.said(io.github.mackweb.browser.engine.PrivateLock.AREA_TITLE), context.said(io.github.mackweb.browser.engine.PrivateLock.AREA_NOTE), button)
                    .apply { ((getChildAt(1) as? LinearLayout)?.getChildAt(1) as? android.widget.TextView)?.maxLines = 3 } // the line under the title is the whole explanation
            }) } ?: emptyArray()),
            Entry("data saver fast browse save-data lazy images autoplay video preload bandwidth") { kit.toggleRow(context.getString(R.string.data_saver), context.getString(R.string.data_saver_note), host.dataSaver, { host.dataSaver = it }, kit.icon("download", kit.mute)) },
            Entry("play in background audio video music sound notification") { kit.toggleRow(context.said(io.github.mackweb.browser.engine.BackgroundPlayback.TITLE), context.said(io.github.mackweb.browser.engine.BackgroundPlayback.NOTE), host.backgroundPlay, { host.backgroundPlay = it }, kit.icon("volume", kit.mute)) },
            Entry("blocked today counter statistics") { kit.row(kit.icon("trackers", kit.accent), context.getString(R.string.blocked_today, host.blockedToday()), context.getString(R.string.blocked_today_note)) },
            Entry("auto update filter lists easylist ublock uassets quick fixes download") {
                kit.toggleRow(context.getString(R.string.auto_update_filters), context.getString(R.string.auto_update_filters_note), host.autoUpdateLists, { host.autoUpdateLists = it }, kit.icon("shield", kit.accent))
            },
            Entry("filter lists easylist easyprivacy rules engine breakdown last updated check now") { filterListsBlock() },
            Entry("sponsorblock sponsor segments youtube skip") {
                kit.toggleRow(context.getString(R.string.sponsorblock), context.getString(R.string.sponsorblock_note), host.sponsorBlock, { host.sponsorBlock = it; refresh() }, kit.icon("check", kit.accent))
            },
            *(if (host.sponsorBlock) arrayOf(
                Entry("sponsorblock intro outro self promotion categories") { sponsorCategories() },
            ) else emptyArray()),
            Entry("anonymous usage counts analytics telemetry statistics privacy") {
                kit.toggleRow(context.getString(R.string.usage_counts), context.getString(R.string.usage_counts_note), host.usageCounts, { host.usageCounts = it }, kit.icon("trackers", kit.mute))
            },
            Entry("see exactly what is sent usage counts") { kit.row(kit.icon("info", kit.mute), context.said(UsageDetails.SEE), context.getString(R.string.usage_details_note), chevron()) { host.showUsageCounts() } },
            Entry("global privacy control gpc") { kit.row(kit.icon("check", kit.accent), context.getString(R.string.gpc), context.getString(R.string.gpc_note)) },
            Entry("global privacy control gpc every request sec-gpc images scripts") {
                if (!host.gpcEverywhereSupported) kit.row(kit.icon("shield", kit.mute), context.getString(R.string.gpc_everywhere), context.getString(R.string.gpc_everywhere_missing))
                else kit.toggleRow(context.getString(R.string.gpc_everywhere), context.getString(R.string.gpc_everywhere_note), host.gpcEverywhere, { host.gpcEverywhere = it }, kit.icon("shield", kit.accent))
                    .apply { ((getChildAt(1) as? LinearLayout)?.getChildAt(1) as? TextView)?.maxLines = 4 } // the line says when it takes effect
            },
            Entry("https upgrade secure") { kit.row(kit.icon("check", kit.accent), context.getString(R.string.upgrade_https), context.getString(R.string.upgrade_https_note)) },
            Entry("translate translation language models bergamot mozilla") { kit.row(kit.icon("translate", kit.mute), context.getString(R.string.translate_pages), context.getString(R.string.translate_pages_note), chevron()) { host.openTranslateSettings() } },
            Entry("tracking parameters clean links utm") { kit.row(kit.icon("check", kit.accent), context.getString(R.string.clean_links), context.getString(R.string.clean_links_note)) },
            Entry("safe browsing malware phishing") { kit.row(kit.icon("check", kit.accent), context.getString(R.string.safe_browsing), context.getString(R.string.safe_browsing_note)) },
        )
        Section.APPEARANCE -> listOf(
            Entry("start page classic material mack material you new tab clock to-do bookmarks home") {
                block(context.getString(R.string.start_page), kit.segmented(listOf(context.getString(R.string.start_classic), "Material Mack"), if (host.materialYou) 1 else 0) { host.materialYou = it == 1 }).also { b ->
                    b.addView(kit.text(context.getString(R.string.start_page_note), 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                }
            },
            Entry("theme light dark system night mode appearance") {
                block(context.getString(R.string.theme), kit.segmented(ThemeChoice.entries.map { it.words(context) }, host.themeChoice.ordinal) { host.themeChoice = ThemeChoice.entries[it] }).also { b ->
                    b.addView(kit.text(context.getString(R.string.theme_note), 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                }
            },
            Entry("language english hindi locale translation of mack") {
                block(context.getString(R.string.language), kit.segmented(AppLanguage.entries.map { context.getString(it.label) }, host.language.ordinal) { host.language = AppLanguage.entries[it] }).also { b ->
                    b.addView(kit.text(context.getString(R.string.language_note), 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                }
            },
            Entry("layout style macos windows chromeos bar_dock centered classic shelf theme") {
                block(context.getString(R.string.layout_style), kit.segmented(listOf(context.getString(R.string.style_auto), "macOS", "Win 11", "Win 10", "ChromeOS"), host.styleChoice.ordinal) { host.styleChoice = LayoutStyle.entries[it]; refresh() }).also { b ->
                    b.addView(kit.text(context.getString(R.string.layout_style_note), 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                }
            },
            Entry("tab layout tabs top strip side panel sidebar tabs vertical tabs left right expanded compact auto-hide autohide tab bar") {
                val positions = io.github.mackweb.browser.engine.TabBarPosition.entries; val modes = io.github.mackweb.browser.engine.TabPanelMode.entries
                val seg = kit.segmented(positions.map { it.words(context, host.rtl) }, host.tabLayout.ordinal) { host.tabLayout = positions[it]; refresh() }
                if (host.touchChrome) { seg.alpha = 0.4f; seg.isEnabled = false; disableTree(seg) }   // the phone layout has no tab bar: shown, but inert
                block(context.getString(R.string.tab_layout), seg).also { b ->
                    b.addView(kit.text(context.getString(R.string.tab_layout_note), 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                    // The browser never changes the saved choice; when this window cannot show it, it says so here.
                    (host.tabLayoutNote ?: if (host.touchChrome) io.github.mackweb.browser.engine.TabLayoutPolicy.Reason.PHONE_LAYOUT.words(context) else null)?.let { b.addView(kit.text(it, 12f, kit.warn).apply { setPadding(0, kit.dp(8), 0, 0) }) }
                    if (host.tabLayout.isSide && !host.touchChrome) {
                        b.addView(kit.text(context.getString(R.string.side_panel), 13f, kit.ink, true).apply { setPadding(0, kit.dp(14), 0, kit.dp(8)) })
                        b.addView(kit.segmented(modes.map { it.words(context) }, host.tabPanelMode.ordinal) { host.tabPanelMode = modes[it]; refresh() })
                        b.addView(kit.text(host.tabPanelMode.hintWords(context) + " " + context.getString(R.string.panel_shortcut_hint), 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                        b.addView(kit.toggleRow(context.getString(R.string.panel_hover), context.getString(R.string.panel_hover_note), host.tabPanelHoverOpen, { host.tabPanelHoverOpen = it }).apply { setPadding(0, kit.dp(8), 0, 0) })
                        b.addView(kit.row(null, context.getString(R.string.panel_width), context.getString(R.string.panel_width_note, host.tabPanelWidthDp), kit.smallButton(context.getString(R.string.reset_width)) { host.resetTabPanelWidth(); refresh() }).apply { setPadding(0, kit.dp(4), 0, 0) })
                    }
                    b.addView(kit.text(context.getString(R.string.tab_layout_also), 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                }
            },
            Entry("address bar position bottom top phone touch thumb") {
                val seg = kit.segmented(io.github.mackweb.browser.engine.AddressBarPosition.entries.map { it.words(context) }, host.addressBar.ordinal) { host.addressBar = io.github.mackweb.browser.engine.AddressBarPosition.entries[it] }
                if (!host.touchChrome) { seg.alpha = 0.4f; seg.isEnabled = false; disableTree(seg) }   // greyed out and inert in the desktop layout
                block(context.getString(R.string.address_bar_position), seg).also { b ->
                    b.addView(kit.text(context.getString(R.string.address_bar_position_note), 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                    if (!host.touchChrome) {
                        b.addView(kit.text(context.getString(R.string.address_bar_phone_only), 12f, kit.warn).apply { setPadding(0, kit.dp(8), 0, 0) })
                        b.addView(kit.smallButton(context.getString(R.string.switch_to_phone)) { host.toggleLayout(); refresh() })
                    }
                }
            },
            Entry("dock clearance mackdex bottom bar above dock phone navigation") {
                block(context.getString(R.string.dock_clearance), kit.segmented(io.github.mackweb.browser.engine.DockClearance.entries.map { it.words(context) }, host.dockClearance.ordinal) { host.dockClearance = io.github.mackweb.browser.engine.DockClearance.entries[it] }).also { b ->
                    b.addView(kit.text(context.getString(R.string.dock_clearance_note), 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                }
            },
            Entry("app mode bars auto hide video meeting youtube dailymotion meet teams address navigation") {
                block(context.getString(R.string.app_bars), kit.segmented(listOf(context.getString(R.string.app_bars_auto), context.getString(R.string.app_bars_visible), context.getString(R.string.app_bars_hidden)), host.appBars.ordinal) { host.appBars = io.github.mackweb.browser.engine.AppBars.entries[it] }).also { b ->
                    b.addView(kit.text(context.getString(R.string.app_bars_note), 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                    b.addView(kit.text(context.getString(R.string.app_button_side), 13f, kit.ink).apply { setPadding(0, kit.dp(12), 0, kit.dp(6)) })
                    b.addView(kit.segmented(listOf(context.getString(R.string.app_button_left), context.getString(R.string.app_button_right)), if (host.appButtonLeft) 0 else 1) { host.appButtonLeft = it == 0 })
                }
            },
            Entry("small floating video window miniplayer youtube dailymotion other tabs switch carry over") { kit.toggleRow(context.getString(R.string.mini_everywhere), context.getString(R.string.mini_everywhere_note), host.miniEverywhere, { host.miniEverywhere = it }, kit.icon("fullscreen", kit.mute)) },
            Entry("small floating video window miniplayer sound audio background other tabs hidden pause") { kit.toggleRow(context.getString(R.string.mini_sound_away), context.getString(R.string.mini_sound_away_note), host.miniSoundAway, { host.miniSoundAway = it }, kit.icon("volume", kit.mute)) },
            Entry("bookmarks bar favorites toolbar show hide new tab ctrl shift b") {
                block(context.getString(R.string.bookmarks_bar), kit.segmented(io.github.mackweb.browser.engine.BookmarksBarMode.entries.map { it.words(context) }, host.bookmarksBar.ordinal) { host.bookmarksBar = io.github.mackweb.browser.engine.BookmarksBarMode.entries[it] }).also { b ->
                    b.addView(kit.text(context.getString(R.string.bookmarks_bar_note), 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                }
            },
            Entry("to-do todo deadline reminders notifications tasks exact time late alarms autostart") { reminderSettings() },
            Entry("full screen hide system navigation buttons status bar immersive") { kit.toggleRow(context.getString(R.string.full_screen), context.getString(R.string.full_screen_note), host.hideSystemBars, { host.hideSystemBars = it }, kit.icon("fullscreen", kit.mute)) },
            Entry("split view") { kit.toggleRow(context.getString(R.string.split_view), if (host.canSplit) context.getString(R.string.split_view_note) else context.getString(R.string.needs_wider_window), host.splitOn, { host.setSplit(it) }, kit.icon("split", kit.mute)).apply { alpha = if (host.canSplit) 1f else .5f; isEnabled = host.canSplit } },
            Entry("desktop site user agent") { kit.toggleRow(context.getString(R.string.request_desktop_sites), context.getString(R.string.request_desktop_sites_note), host.desktopByDefault, { host.desktopByDefault = it }, kit.icon("layout", kit.mute)) },
            Entry("force zoom pinch magnify enlarge text accessibility") { kit.toggleRow(context.getString(R.string.force_zoom), context.getString(R.string.force_zoom_note), host.forceZoom, { host.forceZoom = it }, kit.icon("zoomIn", kit.mute)) },
            Entry("layout readout window size aspect pointer keyboard") {
                block(context.getString(R.string.layout_readout), kit.text(host.layoutReadout(), 11.5f, kit.ink).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true) })
            },
        )
        Section.DOWNLOADS -> listOf(
            Entry("download connections threads parallel segmented speed") {
                val opts = listOf(context.getString(R.string.threads_auto) to 0, "4\u00D7" to 4, "16\u00D7" to 16, context.getString(R.string.threads_single) to 1)
                block(context.getString(R.string.connections_per_download), kit.segmented(opts.map { it.first }, opts.indexOfFirst { it.second == host.downloadThreads }.coerceAtLeast(0)) { host.downloadThreads = opts[it].second }).also { b ->
                    b.addView(kit.text(context.getString(R.string.connections_note), 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                }
            },
            Entry("download at the same time concurrent queue") {
                block(context.getString(R.string.simultaneous_downloads), kit.segmented(listOf("1", "2", "3", "4"), host.downloadMax - 1) { host.downloadMax = it + 1 })
            },
            Entry("download wi-fi only wifi mobile data") { kit.toggleRow(context.getString(R.string.wifi_only), context.getString(R.string.wifi_only_note), host.downloadWifiOnly, { host.downloadWifiOnly = it }, kit.icon("download", kit.mute)) },
            Entry("ask where to save files choose download folder dialog") { kit.toggleRow(context.getString(R.string.ask_where_to_save), context.getString(R.string.ask_where_to_save_note), host.downloadAskWhere, { host.downloadAskWhere = it }, kit.icon("download", kit.mute)) },
            Entry("open pdf files viewer in mack") { kit.toggleRow(context.getString(R.string.open_pdfs), context.getString(R.string.open_pdfs_note), host.openPdfs, { host.openPdfs = it }, kit.icon("download", kit.mute)) },
            Entry("downloads folder location") { kit.row(kit.icon("download", kit.mute), context.getString(R.string.download_location), host.downloadFolderLabel() + " " + context.getString(R.string.on_this_device)) },
            Entry("downloads list open") { kit.row(kit.icon("download", kit.mute), context.getString(R.string.downloads), context.getString(R.string.items_count, host.downloadCount()), chevron()) { host.openDownloads() } },
        )
        Section.PERMISSIONS -> permissionEntries()
        Section.PASSWORDS -> listOf(
            Entry("autofill service password manager") { kit.row(kit.icon("key", kit.mute), context.getString(R.string.autofill_service), context.getString(R.string.autofill_service_note), chevron()) { host.openAutofillSettings() } },
            Entry("passkeys webauthn credential manager runtime") { kit.row(kit.icon("key", kit.accent), context.getString(R.string.passkeys), host.webAuthnStatus) },
            Entry("android autofill service status") { kit.row(kit.icon("key", kit.accent), context.getString(R.string.android_autofill), host.autofillStatus) },
            Entry("webview support passkeys credential manager autofill honest") { block(context.getString(R.string.what_works), kit.text(context.getString(R.string.what_works_note), 12.5f, kit.mute)) },
            Entry("passwords stored never") { note(context.getString(R.string.never_stores_passwords)) },
        )
        Section.RESET -> closeEntries() + listOf(
            Entry("clear browsing data cookies cache history") { kit.row(kit.icon("trash", kit.danger), context.getString(R.string.clear_browsing_data), context.getString(R.string.clear_data_note), kit.smallButton(context.getString(R.string.clear), danger = true) { host.confirmClearData() }) },
            Entry("history clear") { kit.row(kit.icon("history", kit.mute), context.getString(R.string.clear_history), context.getString(R.string.for_current_profile), kit.smallButton(context.getString(R.string.clear), danger = true) { host.clearHistory() }) },
            Entry("reset appearance layout vertical tabs side tabs tab layout style") { kit.row(kit.icon("layout", kit.mute), context.getString(R.string.reset_appearance), context.getString(R.string.reset_appearance_note), kit.smallButton(context.getString(R.string.reset)) { host.resetAppearance(); refresh() }) },
            Entry("reset site permissions camera microphone location popups") { kit.row(kit.icon("lock", kit.mute), context.getString(R.string.reset_permissions), context.getString(R.string.reset_permissions_note), kit.smallButton(context.getString(R.string.reset), danger = true) { host.resetSitePermissions(); refresh() }) },
        )
        Section.ABOUT -> listOfNotNull(
            Entry("setup guide tour welcome first run onboarding get started") { kit.row(kit.icon("play", kit.accent), context.said(GuideText.HELP_GUIDE), context.said(GuideText.HELP_GUIDE_SUB), chevron()) { host.openSetupGuide() } },
            // Only where Android has the role. The button is the one place that asks; it is gone once Mack holds the role.
            host.browserRole().takeIf { it.first }?.let { (_, held) -> Entry("default browser open links role") {
                kit.row(kit.icon("external", kit.mute), context.said(GuideText.SETTINGS_DEFAULT), if (held) context.said(GuideText.SETTINGS_DEFAULT_YES) else context.said(GuideText.SETTINGS_DEFAULT_NO),
                    if (held) null else kit.smallButton(context.said(GuideText.DEFAULT_BUTTON)) { host.requestBrowserRole { refresh() } })
            } },
            Entry("version") { kit.row(kit.icon("info", kit.accent), context.getString(R.string.mack_web_browser), context.getString(R.string.version_license, host.appVersion())) },
            Entry("check for new versions update notification release") { kit.toggleRow(context.getString(R.string.check_new_versions), context.getString(R.string.check_new_versions_note), host.updateCheck, { host.updateCheck = it }, kit.icon("reset", kit.mute)) },
            Entry("check now for updates new version latest release upgrade") { updateBlock() },
            Entry("about support heart donate star discord feedback contact credits developer") { kit.row(kit.icon("heart", kit.heart), context.getString(R.string.about_support), context.getString(R.string.about_support_note), chevron()) { host.openAbout() } },
            Entry("engine webview chromium") { kit.row(kit.icon("tools", kit.mute), context.getString(R.string.engine), host.engineName()) },
            Entry("filter lists adblock rust easylist") { kit.row(kit.icon("shield", kit.mute), context.getString(R.string.filter_engine), host.filterEngineName()) },
            Entry("webview limits x-requested-with header known") {
                block(context.getString(R.string.webview_limit), kit.text(context.getString(R.string.webview_limit_note), 12.5f, kit.mute))
            },
            Entry("licenses credits smart dock mozilla brave easylist") {
                block(context.getString(R.string.credits), kit.text(context.getString(R.string.credits_note), 12.5f, kit.mute))
            },
        )
    }

    /** Nothing of a guest session is kept, so it has nothing to switch on. */
    private fun closeEntries(): List<Entry> = if (host.profiles.isGuest) emptyList() else listOf(
        Entry("clear when mack closes on exit history automatically") { block(context.said(ClearOnClose.TITLE), kit.text(context.said(ClearOnClose.NOTE), 12.5f, kit.mute)) },
        Entry("clear when mack closes on exit history") { kit.toggleRow(context.said(ClearOnClose.HISTORY), context.said(ClearOnClose.HISTORY_NOTE), host.clearHistoryOnClose, { host.clearHistoryOnClose = it }, kit.icon("history", kit.mute)) },
        Entry("clear when mack closes on exit cookies site data sign out") { kit.toggleRow(context.said(ClearOnClose.COOKIES), context.said(ClearOnClose.COOKIES_NOTE), host.clearCookiesOnClose, { host.clearCookiesOnClose = it }, kit.icon("shield", kit.mute)) },
        Entry("clear when mack closes on exit open tabs") { kit.toggleRow(context.said(ClearOnClose.TABS), context.said(ClearOnClose.TABS_NOTE), host.clearTabsOnClose, { host.clearTabsOnClose = it }, kit.icon("tab", kit.mute)) },
    )

    private fun profileEntries(): List<Entry> {
        val out = ArrayList<Entry>()
        out += Entry("add new profile") {
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(4), 0, kit.dp(4), kit.dp(8)) }
            row.addView(kit.text(context.getString(R.string.profiles_note), 12.5f, kit.mute), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(kit.smallButton(context.getString(R.string.add_profile), primary = true) { host.showAddProfile() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = kit.dp(12) })
            row
        }
        for (p in host.profiles.all()) out += Entry("profile ${p.name} ${p.account?.email.orEmpty()} google sign in out rename color clear delete switch sync tabs devices history passphrase") {
            val active = host.profiles.activeId == p.id && !host.profiles.isGuest
            val acct = p.account
            val box = kit.card()
            box.addView(kit.row(kit.profileAvatar(p.name, p.color, host.profiles.avatarFile(p.id), 40, if (acct != null) p.color else 0), p.name,
                if (acct != null) context.getString(R.string.google_account_line, acct.email) else context.getString(R.string.local_profile),
                if (active) kit.badge(context.getString(R.string.active), kit.accent, kit.accentSoft) else null))
            // colour dots: tapping one changes the profile colour at once
            box.addView(LinearLayout(context).apply { setPadding(kit.dp(12), 0, kit.dp(12), kit.dp(10)); addView(ProfileDialogs.colorDots(context, kit, p.color) { c -> host.setProfileColor(p.id, c); refresh() }) })
            box.addView(kit.hairline(12))
            // Google account (the profile's identity)
            if (acct != null) box.addView(kit.row(kit.icon("user", kit.ok), context.getString(R.string.google_connected), acct.displayName.ifBlank { acct.email }, kit.smallButton(context.getString(R.string.sign_out), danger = true) { host.signOutProfile(p.id); refresh() }))
            else box.addView(kit.row(kit.icon("user", kit.mute), context.getString(R.string.not_signed_in), if (host.googleAvailable) context.getString(R.string.sign_in_note) else context.getString(R.string.sign_in_unavailable),
                kit.smallButton(context.getString(R.string.sign_in_google), primary = true) { host.signInProfile(p.id) }))
            if (active && host.canSyncBookmarks) box.addView(kit.row(kit.icon("reset", kit.ink), context.getString(R.string.sync_bookmarks), host.syncStatus(p.id), kit.smallButton(context.getString(R.string.sync_now), primary = true) { host.syncBookmarks { refresh() } }))
            if (active && host.canSyncBookmarks) box.addView(kit.toggleRow(context.getString(R.string.sync_auto), context.getString(R.string.sync_auto_note), host.autoSync, { host.autoSync = it }, kit.icon("reset", kit.mute)))
            if (active) host.deviceSyncView()?.let { box.addView(it) }
            // Google on the web (cookie jar of this profile only): subtle, optional
            val web = host.googleWebActive(p.id)
            box.addView(kit.row(kit.icon("meet", kit.faint, 20), if (web) context.getString(R.string.google_web_on) else context.getString(R.string.google_web_off), if (web) context.getString(R.string.stays_in_profile) else context.getString(R.string.google_web_optional),
                if (web) kit.smallButton(context.getString(R.string.disconnect), danger = true) { host.disconnectGoogleWeb(p.id); refresh() } else kit.smallButton(context.getString(R.string.sign_in)) { host.connectGoogleWeb(p.id) }))
            box.addView(kit.hairline(12))
            val acts = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(12), kit.dp(8), kit.dp(12), kit.dp(10)) }
            fun add(v: View) { acts.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = kit.dp(6) }) }
            if (!active) add(kit.smallButton(context.getString(R.string.switch_word), primary = true) { host.switchProfile(p.id); refresh() })
            add(kit.smallButton(context.getString(R.string.rename)) { host.editProfile(p.id) })
            add(kit.smallButton(context.getString(R.string.clear_data), danger = true) { host.clearProfileData(p.id) })
            add(kit.smallButton(context.getString(R.string.delete), danger = true) { host.removeProfile(p.id) }.apply { if (!host.profiles.canRemove(p.id)) alpha = .4f })
            box.addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(acts) })
            box
        }
        out += Entry("guest browse as guest ephemeral private") { kit.row(kit.icon("guest", kit.mute), context.getString(R.string.browse_as_guest), context.getString(R.string.browse_as_guest_note), chevron()) { host.browseAsGuest() } }
        return out
    }

    private fun permissionEntries(): List<Entry> {
        val out = ArrayList<Entry>()
        out += Entry("defaults ask camera microphone location popups") { note(context.getString(R.string.permissions_defaults_note)) }
        val hosts = host.sites.hosts()
        if (hosts.isEmpty()) out += Entry("no sites saved") { kit.empty("lock", context.getString(R.string.no_site_choices), context.getString(R.string.no_site_choices_note)) }
        for (h in hosts) out += Entry("site $h permissions") {
            val c = host.sites.choices(h)
            fun lab(k: String, name: String) = c[k]?.let { v -> context.getString(R.string.site_choice, name, Perm.entries.firstOrNull { it.name == v }?.words(context)?.lowercase() ?: v.lowercase()) }
            val desktop = c["desktop"]?.let { if (it == "ON") context.getString(R.string.desktop_site_lower) else context.getString(R.string.mobile_site_lower) }
            val summary = listOfNotNull(lab(SiteStore.CAMERA, context.getString(R.string.camera)), lab(SiteStore.MIC, context.getString(R.string.mic)), lab(SiteStore.LOCATION, context.getString(R.string.location)), lab(SiteStore.POPUPS, context.getString(R.string.popups)), lab(SiteStore.HTTP, "HTTP"), desktop, c[SiteStore.TRANSLATE]?.takeIf { it == Perm.BLOCK.name }?.let { context.getString(R.string.never_translate) }).joinToString(" · ")
            kit.row(kit.siteIcon(h, 30), h, summary, kit.smallButton(context.getString(R.string.reset)) { host.sites.clearHost(h); refresh() })
        }
        return out
    }
}

/** Makes a view and all its children ignore touches (used to grey out a setting that does not apply right now). */
private fun disableTree(v: android.view.View) {
    v.isEnabled = false; v.isClickable = false
    (v as? android.view.ViewGroup)?.let { g -> for (i in 0 until g.childCount) disableTree(g.getChildAt(i)) }
}
