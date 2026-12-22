package io.github.mackdex.browser.ui

import android.Manifest
import android.app.DownloadManager
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Environment
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.URLUtil
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.edit
import androidx.core.view.isVisible
import io.github.mackdex.browser.engine.HistoryLogic
import io.github.mackdex.browser.engine.TabGroupLogic
import io.github.mackdex.browser.engine.BookmarkIO
import io.github.mackdex.browser.engine.BrowserEngine
import io.github.mackdex.browser.engine.EngineTab
import io.github.mackdex.browser.engine.LoadError
import io.github.mackdex.browser.engine.MediaKind
import io.github.mackdex.browser.engine.PageBridge
import io.github.mackdex.browser.engine.TabListener
import io.github.mackdex.browser.engine.TabRequest
import io.github.mackdex.browser.engine.UrlPolicy
import io.github.mackdex.browser.screenshare.FrameClient
import io.github.mackdex.browser.engine.Profiles
import io.github.mackdex.browser.screenshare.ScreenShareController
import io.github.mackdex.browser.shields.ShieldsMode
import io.github.mackdex.browser.shields.ShieldsRequestFilter
import io.github.mackdex.browser.userscripts.UserscriptStore
import android.net.Uri as AndroidUri
import android.widget.CheckBox
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.AdapterView
import android.widget.Switch
import android.os.Handler
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.drawable.LayerDrawable
import android.view.PixelCopy
import android.util.LruCache
import android.animation.ValueAnimator
import android.view.ViewOutlineProvider
import android.graphics.Outline
import android.content.ContextWrapper
import android.app.Activity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.util.Log
import kotlin.math.abs
import android.view.ViewGroup
import android.widget.GridLayout
import android.hardware.input.InputManager
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import org.json.JSONObject

/**
 * Desktop-style browser chrome: tab strip, toolbar with omnibox, find bar, sharing banner, page area and a side panel.
 * Plain views on purpose (small APK, no Compose runtime).
 */
class BrowserView(
    context: Context,
    private val engine: BrowserEngine,
    private val host: BrowserHost,
    private val shields: ShieldsRequestFilter,
    private val scripts: UserscriptStore,
) : LinearLayout(context), TabListener, ScreenShareController.Presenter {
    private val prefs = context.getSharedPreferences("browser", Context.MODE_PRIVATE)
    private val profiles = ProfileBook(context)
    private var store = BrowserStore(context, profiles.suffix())
    private val shareController = ScreenShareController(context, this)
    private val sites = SiteStore(context)
    private val search = SearchBook(context)
    private val secure = SecureStore(context)
    private var auth: AuthManager? = null

    /** Sign-in settings come from the app (read from oauth.properties at build time). */
    fun setOAuth(cfg: OAuthConfig) { auth = AuthManager(context, cfg, secure, profiles).also { profiles.avatarChanged = { refreshProfileButton() } } }

    /** Site permissions and Shields modes belong to the active profile. */
    private fun scopeStores() { sites.load(profiles.suffix()); shields.sites.load(profiles.suffix()) }
    private fun wipeGuestScope() { sites.load("_guest"); sites.clearAll(); shields.sites.load("_guest"); shields.sites.clearAll() }
    private val ui = Handler(Looper.getMainLooper())
    private var customView: View? = null
    private lateinit var toolbarView: View
    private val customHost = FrameLayout(context).apply { setBackgroundColor(Color.BLACK); isVisible = false }
    private val homeHtml: String = resources.openRawResource(R.raw.home).bufferedReader().use { it.readText() }
    private val tabs = mutableListOf<EngineTab>()
    private var current: EngineTab? = null
    private var desktopMode = prefs.getBoolean(PREF_DESKTOP, true)
    private var zoom = prefs.getInt(PREF_ZOOM, 100)
    private var userEditing = false     // true once the user types in the omnibox; page updates then leave the text alone
    private var settingText = false
    private val loadingRequested = mutableSetOf<Int>() // tabs given a URL that has not reported it yet
    private val mediaChoices = HashMap<String, HashMap<MediaKind, Boolean>>() // per origin, this session only
    // layout state: decided from live window geometry and input devices (see LayoutResolver), never from a fixed width
    private var fromMackDex = false
    private var mackdexStyle = LayoutStyle.AUTO
    private var modeChoice = ModeChoice.entries.firstOrNull { it.name == prefs.getString(PREF_MODE, null) } ?: ModeChoice.AUTO
    private var styleChoice = LayoutStyle.parse(prefs.getString(PREF_STYLE, null))
    private var style = ChromeStyle.of(styleChoice)
    private var kit = Kit(context, style)
    private var kitStyle: LayoutStyle? = null
    private var chromeFs = false
    private val profileCard by lazy { ProfileCard(context, kit) }
    private var layout: LayoutState? = null
    private var appliedMode: ChromeMode? = null
    private var verticalTabs = prefs.getBoolean(PREF_VTABS, false)
    private var splitTab: EngineTab? = null
    private var currentOnRight = false
    private val hiddenSlots = HashSet<String>()
    private val tabGroup = HashMap<Int, String>()
    private var activeGroup: String? = null
    private val tgroups = TabGroups()
    private var lastToolbarWidth = -1
    private var lastSidebarMode = PanelMode.BOOKMARKS
    private var omniBg: ChromeStyle.OmniBackground? = null
    private var omniFocused = false
    private var vtabCollapsed = prefs.getBoolean(PREF_VTAB_COLLAPSED, false)
    private var splitRatio = 0.5f
    /** Downscaled snapshots of tabs, taken while they are on screen. Evicted on memory pressure and when a tab closes. */
    private val thumbs = object : LruCache<Int, Bitmap>(6 * 1024 * 1024) { override fun sizeOf(key: Int, value: Bitmap) = value.byteCount }
    private class Slot(val id: String, val view: View, val wanted: () -> Boolean)
    private lateinit var slots: List<Slot>

    // ---- views ----
    private val tabStrip = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.BOTTOM }
    private val tabScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(tabStrip) }
    private val vtabs = LinearLayout(context).apply { orientation = VERTICAL }
    private val vtabScroll = ScrollView(context).apply { addView(vtabs); isVisible = false }
    private val tabsButton = TextView(context).apply {
        gravity = Gravity.CENTER; textSize = 12f; setTypeface(typeface, android.graphics.Typeface.BOLD); contentDescription = "Tabs"
        layoutParams = LayoutParams(dp(40), dp(40)); setOnClickListener { toggleSwitcher() }
    }
    private val sidebarButton = toolButton(R.drawable.ic_sidebar, "Sidebar") { toggleSidebar() }
    private val switcherBody = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(10), dp(10), dp(10), dp(10)) }
    private val switcher = ScrollView(context).apply { setBackgroundColor(Color.parseColor("#FFF1F3F8")); isVisible = false; addView(switcherBody); elevation = dp(6).toFloat() }
    private val splitDivider = View(context).apply {
        val line = GradientDrawable().apply { setColor(Color.parseColor("#FFD3D8E4")) }
        val grab = GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setColor(Color.parseColor("#FF9AA3B8")) }
        background = LayerDrawable(arrayOf(line, grab)).also { ld ->
            ld.setLayerGravity(0, Gravity.CENTER_HORIZONTAL); ld.setLayerWidth(0, 1)
            ld.setLayerGravity(1, Gravity.CENTER); ld.setLayerWidth(1, dp(4)); ld.setLayerHeight(1, dp(40))
        }
        isVisible = false
    }
    private val paneMarker = View(context).apply { isVisible = false }
    private val pullHint = TextView(context).apply {
        text = "Release to refresh"; gravity = Gravity.CENTER; textSize = 12f; setTextColor(Color.WHITE); setBackgroundColor(Color.parseColor("#CC1F2430")); isVisible = false
    }
    private val bodyRow = LinearLayout(context).apply { orientation = HORIZONTAL }
    private lateinit var omniWrap: LinearLayout
    private lateinit var toolbar: LinearLayout
    private val back = toolButton(R.drawable.ic_back, "Back") { navigate { it.goBack() } }
    private val forward = toolButton(R.drawable.ic_forward, "Forward") { navigate { it.goForward() } }
    private val reload = toolButton(R.drawable.ic_refresh, "Reload") { current?.let { if (it.progress in 1..99) it.stop() else it.reload() } }
    private val homeButton = toolButton(R.drawable.ic_home, "Home") { goHome() }
    private val security = ImageView(context).apply { setPadding(dp(10), 0, dp(4), 0) }
    private val omnibox = EditText(context).apply {
        setSingleLine(); background = null; hint = "Search or enter address"; textSize = 15f
        inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI
        imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setSelectAllOnFocus(true); setTextColor(Color.parseColor("#FF1F2430")); setHintTextColor(Color.parseColor("#FF8A91A3"))
        setOnEditorActionListener { _, action, event ->
            if (action == EditorInfo.IME_ACTION_GO || event?.keyCode == KeyEvent.KEYCODE_ENTER) { submitOmnibox(); true } else false
        }
    }
    private var chipEngine: io.github.mackdex.browser.engine.SearchEngine? = null
    private val engineChip = TextView(context).apply {
        visibility = GONE; textSize = 12f; setTextColor(Color.WHITE); setTypeface(typeface, android.graphics.Typeface.BOLD); gravity = Gravity.CENTER
        setPadding(dp(10), 0, dp(8), 0); contentDescription = "Search engine for this search. Tap to remove."
    }
    private val engineButton = TextView(context).apply {
        gravity = Gravity.CENTER; textSize = 11f; setTextColor(Color.WHITE); setTypeface(typeface, android.graphics.Typeface.BOLD); visibility = GONE
        contentDescription = "Search engine"; setOnClickListener { showEnginePicker(it) }
    }
    private var suggestPop: android.widget.PopupWindow? = null
    private val shieldBadge = TextView(context).apply { textSize = 9f; setTextColor(Color.WHITE); setBackgroundColor(Color.parseColor("#FF3D7BFF")); setPadding(dp(3), 0, dp(3), 0); isVisible = false }
    private val shieldButton = toolButton(R.drawable.ic_shield, "Shields") { showShieldsDialog() }
    private val star = toolButton(R.drawable.ic_star_outline, "Bookmark this page") { toggleBookmark() }
    private val desktopChip = toolButton(R.drawable.ic_desktop, "Desktop site") { setDesktopMode(!desktopMode); toast(if (desktopMode) "Desktop site on" else "Desktop site off") }
    private val menu = toolButton(R.drawable.ic_more, "Menu") { showMenu(it) }
    private val progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100; isVisible = false; progressTintList = ColorStateList.valueOf(Color.parseColor("#FF3D7BFF"))
    }
    private val findInput = EditText(context).apply {
        setSingleLine(); hint = "Find in page"; textSize = 14f; imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setOnEditorActionListener { _, _, _ -> current?.findNext(true); true }
    }
    private val findCount = TextView(context).apply { textSize = 13f; setPadding(dp(8), 0, dp(8), 0) }
    private val findBar = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Color.parseColor("#FFF1F3F8")); setPadding(dp(8), dp(2), dp(8), dp(2)); isVisible = false
    }
    private val bannerText = TextView(context).apply { setTextColor(Color.WHITE); textSize = 14f; setTypeface(typeface, android.graphics.Typeface.BOLD) }
    private val banner = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Color.parseColor("#FFC62828")); setPadding(dp(14), dp(4), dp(8), dp(4)); isVisible = false
    }
    private val pages = PagesLayout(context).apply { setBackgroundColor(Color.WHITE) }
    private val panel = LinearLayout(context).apply {
        orientation = VERTICAL; setBackgroundColor(Color.WHITE); isVisible = false; elevation = dp(8).toFloat()
    }
    private val panelBody = LinearLayout(context).apply { orientation = VERTICAL }
    private var panelMode = PanelMode.BOOKMARKS
    private enum class PanelMode { MEETINGS, BOOKMARKS, HISTORY, DOWNLOADS, SCRIPTS, LAYOUT }
    private var panelQuery = ""
    private val panelTabs = LinearLayout(context)
    private val panelSearch = FrameLayout(context)
    private val panelScroll = ScrollView(context)
    private val profileAvatar = TextView(context).apply { gravity = Gravity.CENTER; textSize = 13f; setTypeface(typeface, android.graphics.Typeface.BOLD); setTextColor(Color.WHITE) }
    private val profileSlot = FrameLayout(context).apply {
        contentDescription = "Profile"; isClickable = true; isFocusable = true
        addView(profileAvatar, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
        layoutParams = LayoutParams(dp(40), dp(40)); background = pressFeedback(); setOnClickListener { showProfileCard(it) }
    }
    private val coordHost: CoordHost = object : CoordHost {
        override val currentTab: EngineTab? get() = current
        override fun hasLocationPermission() = host.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        override fun requestLocationPermission(done: (Boolean) -> Unit) = host.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), done)
        override fun openUrl(url: String) { openTab(url) }
    }
    private val coordTool = CoordTool(context, kit, coordHost)
    private val coordDot = View(context).apply { visibility = GONE }
    private val coordButton = FrameLayout(context).apply {
        layoutParams = LayoutParams(dp(40), dp(40)); contentDescription = "Copy coordinates"; isFocusable = true; background = pressFeedback()
        addView(ImageView(context).apply { setImageDrawable(Icons.get("pin", Color.parseColor("#FF3A4256"))) }, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        addView(coordDot, FrameLayout.LayoutParams(dp(8), dp(8), Gravity.TOP or Gravity.END).apply { topMargin = dp(7); rightMargin = dp(8) })
        setOnClickListener { coordTool.quickCopy() }
        setOnLongClickListener { coordTool.showPopover(this@BrowserView, it); true }
        setOnContextClickListener { coordTool.showPopover(this@BrowserView, it); true }
    }
    private val exitFullscreen = TextView(context).apply {
        text = "Exit full screen  (Esc)"; textSize = 12.5f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; setPadding(dp(14), dp(8), dp(14), dp(8))
        background = GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(Color.parseColor("#CC1F2430")) }; isVisible = false
        setOnClickListener { setChromeFullscreen(false) }
    }
    private val devHost: DevHost = object : DevHost {
        override val currentTab: EngineTab? get() = current
        override var remoteDebugging: Boolean
            get() = engine.remoteDebugging
            set(v) { engine.remoteDebugging = v }
        override fun close() { tabs.forEach { it.setRequestLogging(false) }; current?.view?.requestFocus() }
        override fun tabCounts() = Triple(tabs.size, tabs.count { !it.isSleeping }, thumbs.size().toLong())
        override fun sleepInactive(): Int { var n = 0; tabs.toList().forEach { t -> if (t !== current && t !== splitTab && t !== shareController.sharingTab && !t.isSleeping) { t.sleep(); n++ } }; refreshStrip(); return n }
        override fun trimCache() { thumbs.evictAll(); System.gc() }
        override fun shieldsLabel(host: String) = shields.sites.modeFor(host).label
        override fun permissionsLabel(host: String): String {
            val p = listOf("Camera" to SiteStore.CAMERA to Perm.ASK, "Microphone" to SiteStore.MIC to Perm.ASK, "Location" to SiteStore.LOCATION to Perm.BLOCK, "Popups" to SiteStore.POPUPS to Perm.BLOCK)
            return p.joinToString(" · ") { (a, d) -> "${a.first} ${sites.perm(host, a.second, d, current?.isPrivate == true).name.lowercase()}" }
        }
        override fun docked(inset: Int, side: Int) { if (inset >= 0) { dockInset = inset; dockSide = side }; applyPagesFrame() }
        override fun toggleDeviceMode() { deviceMode.toggle() }
    }
    private var dockInset = 0
    private var dockSide = 0
    private val devTools: DevTools = DevTools(context, kit, devHost)
    private val onboarding: Onboarding = Onboarding(context, kit, object : OnboardingHost {
        override var desktopDefault: Boolean
            get() = desktopMode
            set(v) { setDesktopMode(v) }
        override var shieldsDefault: ShieldsMode
            get() = shields.sites.defaultMode
            set(v) { shields.sites.defaultMode = v }
        override fun openMeetings() { showPanel(PanelMode.MEETINGS) }
        override fun finished() { prefs.edit { putBoolean(PREF_ONBOARDED, true) } }
    })
    private val deviceMode: DeviceMode = DeviceMode(context, kit, { devTools.ctx }, { current }, { applyPagesFrame() })
    private val taskHost: TaskHost = object : TaskHost {
        override fun tabs() = this@BrowserView.tabs.toList()
        override val currentTab: EngineTab? get() = current
        override fun blocked(tab: EngineTab) = shields.blockedCount(tab.id)
        override fun sleep(tab: EngineTab) {
            if (tab === current || tab === splitTab || tab === shareController.sharingTab) { toast("This tab is in use"); return }
            tab.sleep(); refreshStrip()
        }
        override fun end(tab: EngineTab) = closeTab(tab)
        override fun select(tab: EngineTab) = this@BrowserView.select(tab)
        override fun thumbnailBytes() = thumbs.size()
        override fun profileName(tab: EngineTab) = profiles.all().firstOrNull { profiles.engineProfile(it.id) == tab.profile }?.name ?: "Profile"
        override fun close() { current?.view?.requestFocus() }
    }
    private val taskManager: TaskManager = TaskManager(context, kit, taskHost)
    private val settingsHost: SettingsHost = object : SettingsHost {
        override val profiles get() = this@BrowserView.profiles
        override val sites get() = this@BrowserView.sites
        override var shieldsDefault: ShieldsMode
            get() = shields.sites.defaultMode
            set(v) { shields.sites.defaultMode = v }
        override var modeChoice: ModeChoice
            get() = this@BrowserView.modeChoice
            set(v) { this@BrowserView.modeChoice = v; prefs.edit { putString(PREF_MODE, v.name) }; applyLayout() }
        override var styleChoice: LayoutStyle
            get() = this@BrowserView.styleChoice
            set(v) { this@BrowserView.styleChoice = v; prefs.edit { putString(PREF_STYLE, v.name) }; applyLayout() }
        override var verticalTabs: Boolean
            get() = this@BrowserView.verticalTabs
            set(v) { this@BrowserView.verticalTabs = v; prefs.edit { putBoolean(PREF_VTABS, v) }; applyLayout() }
        override var desktopByDefault: Boolean
            get() = desktopMode
            set(v) { setDesktopMode(v) }
        override val canSplit get() = layout?.canSplit == true
        override val splitOn get() = splitTab != null
        override fun setSplit(on: Boolean) { if (on != (splitTab != null)) toggleSplit() }
        override fun layoutReadout() = this@BrowserView.layoutReadout()
        override fun blockedToday() = shields.blockedToday()
        override fun filterEngineName() = shields.engineName
        override fun engineName() = engine.name
        override fun appVersion() = try { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() } catch (_: Exception) { "" }
        override fun downloadCount() = store.downloads().size
        override fun switchProfile(id: String) = this@BrowserView.switchProfile(id)
        override fun addProfile(name: String) { val p = profiles.add(name); this@BrowserView.switchProfile(p.id) }
        override fun renameProfile(id: String, name: String) { profiles.rename(id, name); refreshProfileButton() }
        override fun removeProfile(id: String) = this@BrowserView.removeProfile(id)
        override fun browseAsGuest() { this@BrowserView.browseAsGuest(); settings.close() }
        override fun openDownloads() { showPanel(PanelMode.DOWNLOADS) }
        override fun openAutofillSettings() {
            try { context.startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, Uri.parse("package:${context.packageName}"))) }
            catch (_: Exception) { try { context.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) } catch (_: Exception) { toast("Open Android Settings, then Passwords & autofill") } }
        }
        override fun confirmClearData() = this@BrowserView.confirmClearData()
        override fun clearHistory() { store.clearHistory(); toast("History cleared") }
        override fun resetAppearance() {
            modeChoice = ModeChoice.AUTO; styleChoice = LayoutStyle.AUTO; verticalTabs = false
            toast("Appearance reset")
        }
        override fun resetSitePermissions() { sites.clearAll(); mediaChoices.clear(); toast("Site permissions reset") }
        override fun prompt(title: String, initial: String, ok: (String) -> Unit) = this@BrowserView.prompt(title, initial, ok)
        override val search get() = this@BrowserView.search
        override fun close() { current?.view?.requestFocus() }
    }
    private val settings: SettingsPage = SettingsPage(context, kit, settingsHost)

    init {
        orientation = VERTICAL
        security.setOnClickListener { showSitePanel() }
        setBackgroundColor(Color.parseColor("#FFE4E7EF"))
        omnibox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (settingText) return
                userEditing = true
                io.github.mackdex.browser.engine.SearchEngines.chipTrigger(s?.toString().orEmpty(), search.all())?.let { e ->
                    settingText = true; s?.clear(); settingText = false; setChip(e); return
                }
                scheduleSuggestions(s?.toString().orEmpty())
            }
        })
        omnibox.setOnKeyListener { _, code, ev -> if (code == KeyEvent.KEYCODE_DEL && ev.action == KeyEvent.ACTION_DOWN && chipEngine != null && omnibox.text.isNullOrEmpty()) { setChip(null); true } else false }
        search.onChange = { refreshEngineUi() }
        omnibox.setOnFocusChangeListener { _, focused -> if (!focused) { userEditing = false; suggestPop?.dismiss() }; omniFocused = focused; engineButton.isVisible = focused; refreshEngineUi(); if (::omniWrap.isInitialized) applyOmniBackground() }

        omniWrap = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; background = resources.getDrawable(R.drawable.bg_omnibox, null)
            addView(security, LayoutParams(dp(34), dp(40)))
            addView(engineChip, LayoutParams(LayoutParams.WRAP_CONTENT, dp(26)).apply { marginEnd = dp(6) })
            addView(omnibox, LayoutParams(0, dp(40), 1f))
            addView(engineButton, LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(4) })
            addView(star, LayoutParams(dp(36), dp(36)))
        }
        toolbar = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Color.WHITE); setPadding(dp(8), dp(4), dp(8), dp(4))
            addView(back); addView(forward); addView(reload); addView(homeButton)
            addView(omniWrap, LayoutParams(0, dp(40), 1f).apply { marginStart = dp(6); marginEnd = dp(6) })
            addView(coordButton)
            addView(FrameLayout(context).apply {
                addView(shieldButton, FrameLayout.LayoutParams(dp(40), dp(40)))
                addView(shieldBadge, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.TOP).apply { topMargin = dp(2) })
            }, LayoutParams(dp(40), dp(40)))
            addView(desktopChip); addView(tabsButton); addView(sidebarButton); addView(profileSlot); addView(menu)
        }
        toolbarView = toolbar
        slots = listOf(
            Slot("tabs", tabsButton) { appliedMode == ChromeMode.TOUCH },
            Slot("reload", reload) { true }, Slot("back", back) { true },
            Slot("shield", shieldButton.parent as View) { true }, Slot("star", star) { true }, Slot("coords", coordButton) { true },
            Slot("sidebar", sidebarButton) { appliedMode == ChromeMode.DESKTOP },
            Slot("forward", forward) { true }, Slot("home", homeButton) { true }, Slot("desktop", desktopChip) { true },
            Slot("profile", profileSlot) { true },
        )
        toolbar.addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ -> if (r - l != lastToolbarWidth) { lastToolbarWidth = r - l; post { applyLayout() } } }
        pages.onPaneTouch = { x -> onPaneTouch(x) }
        splitDivider.setOnTouchListener { v, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) v.parent.requestDisallowInterceptTouchEvent(true)
            if (ev.actionMasked == MotionEvent.ACTION_MOVE || ev.actionMasked == MotionEvent.ACTION_DOWN) {
                val l = IntArray(2); pages.getLocationOnScreen(l)
                if (pages.width > 0) { splitRatio = ((ev.rawX - l[0]) / pages.width).coerceIn(0.3f, 0.7f); layoutPanes() }
            }
            true
        }
        pages.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> post { layoutPanes() } }

        findBar.addView(findInput, LayoutParams(0, dp(40), 1f))
        findBar.addView(findCount)
        findBar.addView(toolButton(R.drawable.ic_up, "Previous match") { current?.findNext(false) })
        findBar.addView(toolButton(R.drawable.ic_down, "Next match") { current?.findNext(true) })
        findBar.addView(toolButton(R.drawable.ic_close, "Close find") { closeFind() })
        findInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) { current?.find(s.toString()); if (s.isNullOrEmpty()) findCount.text = "" }
            override fun afterTextChanged(s: Editable?) {}
        })

        banner.addView(bannerText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        banner.addView(Button(context).apply {
            text = "Stop sharing"; isAllCaps = false; setTextColor(Color.parseColor("#FFC62828")); setBackgroundColor(Color.WHITE)
            setOnClickListener { shareController.stop() }
        }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(36)))

        val body = FrameLayout(context)
        body.addView(pages, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        body.addView(splitDivider, FrameLayout.LayoutParams(dp(2), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL))
        body.addView(paneMarker, FrameLayout.LayoutParams(0, dp(3), Gravity.TOP))
        body.addView(pullHint, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(28), Gravity.TOP))
        body.addView(switcher, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        body.addView(panel, FrameLayout.LayoutParams(dp(360), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.END))
        body.addView(settings.root, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        body.addView(deviceMode.bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(46), Gravity.TOP))
        body.addView(devTools.root, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(260), Gravity.BOTTOM))
        body.addView(onboarding.root, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        body.addView(taskManager.root, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        body.addView(coordTool.pill, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(14) })
        body.addView(exitFullscreen, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(12) })
        body.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob ->
            if (b - t != ob - ot) post { devTools.onResize(); applyPagesFrame() }
        }
        body.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) post { devTools.onResize(); applyPagesFrame() } }
        body.addView(customHost, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        bodyRow.addView(vtabScroll, LayoutParams(0, LayoutParams.MATCH_PARENT))
        bodyRow.addView(body, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        buildPanelChrome()
        refreshProfileButton()
        applyStyleViews()
    }

    // ---- public API ----

    /** Restore the last session, or open a home tab. Call once. */
    fun start(launchIntent: Intent?) {
        scopeStores()
        restoreSession()
        if (!handleIntent(launchIntent) && tabs.isEmpty()) openTab(null)
        if (!prefs.getBoolean(PREF_ONBOARDED, false)) ui.postDelayed({ onboarding.show() }, 700)
        ui.postDelayed({ pruneThumbs() }, 3000)
    }

    private fun sk(base: String) = base + profiles.suffix()

    private fun restoreSession() {
        val urls = prefs.getString(sk(PREF_SESSION), "").orEmpty().split("\n")
        val gs = prefs.getString(sk(PREF_GROUPS), "").orEmpty().split("\n")
        tgroups.load(prefs.getString(sk(PREF_TGROUPS), "[]"))
        val tg = prefs.getString(sk(PREF_TGROUP_OF), "").orEmpty().split("\n")
        urls.forEachIndexed { i, u ->
            if (UrlPolicy.isNavigable(u) && u != UrlPolicy.BLANK) openTab(u, select = false)?.let { t ->
                gs.getOrNull(i)?.takeIf { it in GROUPS }?.let { g -> tabGroup[t.id] = g }
                tg.getOrNull(i)?.toIntOrNull()?.let { tgroups.assign(t.id, it) }
            }
        }
        if (tabs.isNotEmpty()) select(tabs[prefs.getInt(sk(PREF_INDEX), 0).coerceIn(0, tabs.lastIndex)])
    }

    private fun saveSession() {
        if (profiles.isGuest) return // a guest session leaves nothing behind
        prefs.edit {
            putString(sk(PREF_SESSION), tabs.filter { !it.isPrivate }.map { it.url }.filter { UrlPolicy.isNavigable(it) && it != UrlPolicy.BLANK }.joinToString("\n"))
            putString(sk(PREF_GROUPS), tabs.filter { !it.isPrivate && UrlPolicy.isNavigable(it.url) && it.url != UrlPolicy.BLANK }.joinToString("\n") { tabGroup[it.id].orEmpty() })
            putString(sk(PREF_TGROUPS), tgroups.toJson())
            putString(sk(PREF_TGROUP_OF), tabs.filter { !it.isPrivate && UrlPolicy.isNavigable(it.url) && it.url != UrlPolicy.BLANK }.joinToString("\n") { tgroups.groupOf(it.id)?.toString().orEmpty() })
            putInt(sk(PREF_INDEX), tabs.filter { !it.isPrivate }.indexOf(current).coerceAtLeast(0))
        }
    }

    /** ACTION_VIEW with an http(s) URL opens a tab. Anything else is ignored. */
    fun handleIntent(intent: Intent?): Boolean {
        val a = auth
        if (a != null && a.isRedirect(intent?.data)) {
            a.handleRedirect(intent!!.data!!) { id, msg -> toast(msg); if (id != null) { refreshProfileButton(); settings.refresh(); if (profiles.activeId != id && !profiles.isGuest && profiles.all().any { it.id == id }) switchProfile(id) } }
            return true
        }
        val uri = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString ?: return false
        if (!UrlPolicy.isNavigable(uri) || uri == UrlPolicy.BLANK) return false
        openTab(uri)
        return true
    }

    /** Opens a tab (the home page when [url] is null), or returns null with a toast at the [MAX_TABS] limit. */
    fun openTab(url: String?, select: Boolean = true, private: Boolean = false): EngineTab? {
        if (tabs.size >= MAX_TABS) { toast("Tab limit reached ($MAX_TABS)"); return null }
        val tab = engine.createTab(TabRequest(profile = if (private || profiles.isGuest) Profiles.PRIVATE else profiles.engineProfile(), desktopMode = desktopMode, zoomPercent = zoom), this)
        tab.view.visibility = GONE
        if (devTools.isOpen) tab.setRequestLogging(true)
        pages.addView(tab.view)
        tabs += tab
        activeGroup?.let { tabGroup[tab.id] = it }
        if (url != null) { loadingRequested += tab.id; tab.loadUrl(url) } else tab.loadHomePage(homeHtml)
        if (select) select(tab) else refreshStrip()
        return tab
    }

    fun closeTab(tab: EngineTab) {
        val i = tabs.indexOf(tab).takeIf { it >= 0 } ?: return
        shareController.onTabGone(tab)
        devTools.forget(tab)
        tabs.removeAt(i); loadingRequested -= tab.id; scriptsRan.remove(tab.id); tabGroup.remove(tab.id); tgroups.forget(tab.id); dropThumb(tab, tabs)
        if (splitTab === tab) { splitTab = null; layoutPanes() }
        if (!tab.isSleeping) pages.removeView(tab.view)
        tab.destroy()
        if (tab.isPrivate && tabs.none { it.isPrivate }) engine.deletePrivateData().also { ui.postDelayed({ if (tabs.none { it.isPrivate }) engine.deletePrivateData() }, 1500) }
        if (tabs.isEmpty()) { current = null; openTab(null) }
        else if (current === tab) select(tabs[minOf(i, tabs.lastIndex)]) else refreshStrip()
    }

    private fun closeOverlays(): Boolean {
        if (customView != null) { leaveFullscreen(callEngine = true); return true }
        if (chromeFs) { setChromeFullscreen(false); return true }
        if (onboarding.isOpen) { prefs.edit { putBoolean(PREF_ONBOARDED, true) }; onboarding.hide(); return true }
        if (taskManager.isOpen) { taskManager.close(); return true }
        if (settings.isOpen) { settings.close(); return true }
        if (devTools.isOpen) { devTools.close(); applyPagesFrame(); return true }
        if (deviceMode.isOn) { deviceMode.off(); return true }
        if (switcher.isVisible) { switcher.isVisible = false; return true }
        if (panel.isVisible) { panel.isVisible = false; return true }
        if (findBar.isVisible) { closeFind(); return true }
        return false
    }

    /** Returns true if the back press was consumed (panel, find bar, page history or tab close). */
    fun handleBack(): Boolean {
        if (closeOverlays()) return true
        val tab = current ?: return false
        if (tab.canGoBack) { navigate { it.goBack() }; return true }
        if (tabs.size > 1) { closeTab(tab); return true }
        return false
    }

    fun handleKey(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val tab = current
        if (event.keyCode == KeyEvent.KEYCODE_ESCAPE) { if (event.isShiftPressed) { toggleTaskManager(); return true }; return closeOverlays() }
        if (event.keyCode == KeyEvent.KEYCODE_F5) { tab?.reload(); return true }
        if (event.isCtrlPressed) return when (event.keyCode) {
            KeyEvent.KEYCODE_T -> { openTab(null); true }
            KeyEvent.KEYCODE_N -> { if (event.isShiftPressed) { openTab(null, private = true); true } else false }
            KeyEvent.KEYCODE_K -> { showShieldsDialog(); true }
            KeyEvent.KEYCODE_A -> { if (event.isShiftPressed) { toggleSwitcher(); true } else false }
            KeyEvent.KEYCODE_B -> { toggleSidebar(); true }
            KeyEvent.KEYCODE_BACKSLASH -> { toggleSplit(); true }
            KeyEvent.KEYCODE_W -> { tab?.let { closeTab(it) }; true }
            KeyEvent.KEYCODE_R -> { tab?.reload(); true }
            KeyEvent.KEYCODE_F -> { openFind(); true }
            KeyEvent.KEYCODE_D -> { toggleBookmark(); true }
            KeyEvent.KEYCODE_H -> { showPanel(PanelMode.HISTORY); true }
            KeyEvent.KEYCODE_L -> if (event.isShiftPressed) { coordTool.quickCopy(); true } else { omnibox.requestFocus(); true }
            KeyEvent.KEYCODE_I -> { if (event.isShiftPressed) { toggleDevTools(); true } else false }
            KeyEvent.KEYCODE_C -> { if (event.isShiftPressed) { tabs.forEach { it.setRequestLogging(true) }; devTools.startPicker(); true } else false }
            KeyEvent.KEYCODE_M -> { if (event.isShiftPressed) { deviceMode.toggle(); true } else false }
            KeyEvent.KEYCODE_COMMA -> { openSettings(null); true }
            KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL -> { if (event.isShiftPressed) { confirmClearData(); true } else false }
            KeyEvent.KEYCODE_J -> { showPanel(PanelMode.DOWNLOADS); true }
            KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_NUMPAD_ADD -> { stepZoom(+1); true }
            KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> { stepZoom(-1); true }
            KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> { setZoom(100); true }
            KeyEvent.KEYCODE_TAB -> { cycleTab(if (event.isShiftPressed) -1 else 1); true }
            else -> false
        }
        if (event.isAltPressed && event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) { navigate { it.goBack() }; return true }
        if (event.isAltPressed && event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) { navigate { it.goForward() }; return true }
        if (event.isAltPressed && event.keyCode == KeyEvent.KEYCODE_HOME) { goHome(); return true }
        return false
    }

    fun onPause() {
        ui.removeCallbacks(ticker)
        current?.let { captureThumb(it) }
        current?.onPause()
        saveSession()
    }

    fun onResume() { current?.onResume(); ui.removeCallbacks(ticker); ui.postDelayed(ticker, 1500) }

    /** Keeps the shield badge live while requests (not page loads) are blocked. */
    private val ticker = object : Runnable { override fun run() { current?.let { t -> val n = shields.blockedCount(t.id); if (n.toString() != shieldBadge.text.toString() || shieldBadge.isVisible != (n > 0)) refreshToolbar() }; ui.postDelayed(this, 1500) } }

    fun destroy() { shareController.stop(); tabs.toList().forEach { it.destroy() }; tabs.clear() }

    // ---- selection and chrome state ----

    private fun select(tab: EngineTab) {
        ensureAwake(tab)
        val old = current
        if (splitTab === tab) { splitTab = old; currentOnRight = !currentOnRight }
        old?.takeIf { it !== tab && it !== splitTab }?.let { it.onPause(); it.clearFind() }
        current = tab
        val g = tabGroup[tab.id]
        if (activeGroup != null && g != activeGroup) activeGroup = g
        tgroups.groupOf(tab.id)?.let { tgroups.expand(it) }
        layoutPanes()
        tab.onResume()
        if (findBar.isVisible) closeFind()
        if (switcher.isVisible) switcher.isVisible = false
        refreshStrip(); refreshToolbar(force = true)
        // An empty tab that is not loading anything gets the address bar; otherwise the page gets the keyboard.
        if (tab.url == UrlPolicy.BLANK && tab.progress == 0 && !loadingRequested.contains(tab.id)) omnibox.requestFocus()
        else { omnibox.clearFocus(); tab.view.requestFocus() }
    }

    private fun cycleTab(step: Int) {
        if (tabs.size < 2) return
        select(tabs[(tabs.indexOf(current) + step + tabs.size) % tabs.size])
    }

    private fun refreshToolbar(force: Boolean = false) {
        val tab = current ?: return
        back.isEnabled = tab.canGoBack; back.alpha = if (tab.canGoBack) 1f else .35f
        forward.isEnabled = tab.canGoForward; forward.alpha = if (tab.canGoForward) 1f else .35f
        reload.setImageResource(if (tab.progress in 1..99) R.drawable.ic_close else R.drawable.ic_refresh)
        omniBg?.setProgress(tab.progress)
        coordDot.isVisible = coordTool.detected(tab.url)
        if (coordDot.isVisible) coordDot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(kit.accent) }
        val blank = tab.url == UrlPolicy.BLANK
        val secure = UrlPolicy.isSecure(tab.url) && !tab.isErrorPage
        security.isVisible = !blank
        security.setImageResource(if (secure) R.drawable.ic_lock else R.drawable.ic_lock_open)
        security.contentDescription = if (secure) "Secure connection (HTTPS)" else "Not secure or unavailable"
        security.setColorFilter(Color.parseColor(if (secure) "#FF1E8E3E" else "#FFC26A00"))
        star.setImageResource(if (store.isBookmarked(tab.url)) R.drawable.ic_star else R.drawable.ic_star_outline)
        star.isEnabled = !blank && !tab.isErrorPage; star.alpha = if (star.isEnabled) 1f else .35f
        desktopChip.alpha = if (desktopMode) 1f else .45f
        desktopChip.background = if (desktopMode) android.graphics.drawable.LayerDrawable(arrayOf(GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor((style.accent and 0x00FFFFFF) or 0x22000000) }, pressFeedback())) else pressFeedback()
        val n = shields.blockedCount(tab.id)
        shieldBadge.isVisible = n > 0 && !tab.isErrorPage
        shieldBadge.text = if (n > 99) "99+" else n.toString()
        val hostNow = hostOf(tab.url)
        shieldButton.alpha = if (hostNow != null && shields.sites.modeFor(hostNow) == ShieldsMode.OFF) .35f else 1f
        applyStripColour(tab.isPrivate)
        if (force || !userEditing) { if (chipEngine != null) setChip(null); settingText = true; omnibox.setText(if (blank) "" else tab.url); settingText = false; userEditing = false }
    }

    private fun visibleTabs(): List<EngineTab> = if (activeGroup == null) tabs else tabs.filter { tabGroup[it.id] == activeGroup }

    private fun refreshStrip() {
        val vis = visibleTabs()
        tabsButton.text = tabs.size.toString()
        tabsButton.background = GradientDrawable().apply { cornerRadius = dp(6).toFloat(); setStroke(dp(2), Color.parseColor("#FF444B5E")); setColor(Color.TRANSPARENT) }.let { g -> android.graphics.drawable.InsetDrawable(g, dp(9)) }
        tabStrip.removeAllViews(); vtabs.removeAllViews()
        if (verticalTabs && appliedMode == ChromeMode.DESKTOP) {
            val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            if (!vtabCollapsed) head.addView(groupChip(), LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(4) })
            head.addView(TextView(context).apply {
                text = if (vtabCollapsed) "\u203A" else "\u2039"; textSize = 22f; gravity = Gravity.CENTER; contentDescription = "Collapse tabs"
                setTextColor(Color.parseColor("#FF444B5E")); background = pressFeedback()
                setOnClickListener { toggleVtabCollapse() }
            }, LayoutParams(dp(40), dp(36)))
            vtabs.addView(head, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            for (it in arrangeTabs(vis)) vtabs.addView(if (it.isHeader) groupHeader(it, vertical = true) else tabChip(tabById(it.tabId!!)!!, vertical = true))
            vtabs.addView(toolButton(R.drawable.ic_add, "New tab") { openTab(null) }, LayoutParams(dp(40), dp(40)))
            return
        }
        tabStrip.addView(groupChip(), LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(4) })
        val avail = (tabScroll.width.takeIf { it > 0 } ?: width) - dp(40) - dp(96)
        val tabW = (avail / vis.size.coerceAtLeast(1)).coerceIn(dp(80), dp(220)) // never narrower than a label chip plus its close target
        for (it in arrangeTabs(vis)) tabStrip.addView(if (it.isHeader) groupHeader(it, vertical = false) else tabChip(tabById(it.tabId!!)!!, false, tabW))
        tabStrip.addView(toolButton(R.drawable.ic_add, "New tab") { openTab(null) }, LayoutParams(dp(40), dp(40)))
        current?.let { c -> tabScroll.post { (0 until tabStrip.childCount).map { tabStrip.getChildAt(it) }.firstOrNull { v -> v.tag === c }?.let { v -> tabScroll.smoothScrollTo(maxOf(0, v.left - dp(40)), 0) } } }
    }

    private fun groupChip(): View = TextView(context).apply {
        text = (activeGroup ?: "All tabs") + " \u25BE"; textSize = 12f; gravity = Gravity.CENTER; setPadding(dp(10), 0, dp(10), 0)
        setTextColor(Color.parseColor(GROUP_COLORS[activeGroup] ?: "#FF444B5E")); contentDescription = "Tab group"
        background = style.omnibox(this)
        setOnClickListener { v ->
            PopupMenu(context, v).apply {
                menu.add(0, 0, 0, "All tabs"); GROUPS.forEachIndexed { i, g -> menu.add(0, i + 1, i + 1, g) }
                setOnMenuItemClickListener { m ->
                    activeGroup = if (m.itemId == 0) null else GROUPS[m.itemId - 1]
                    val vis = visibleTabs()
                    if (current != null && current !in vis && vis.isNotEmpty()) select(vis.first()) else refreshStrip()
                    true
                }
            }.show()
        }
    }

    private fun iconColor(host: String): Int = intArrayOf(0xFF2F6BFF.toInt(), 0xFF8B5CF6.toInt(), 0xFFE0561F.toInt(), 0xFF0E9AA7.toInt(), 0xFFC2417A.toInt(), 0xFF5B8A1D.toInt())[(host.hashCode() and 0x7fffffff) % 6]

    /** The page's icon, or a coloured letter badge until it reports one. */
    private fun faviconView(tab: EngineTab, sizeDp: Int): View {
        val icon = tab.favicon
        val size = dp(sizeDp)
        if (icon != null) return ImageView(context).apply {
            setImageBitmap(icon); scaleType = ImageView.ScaleType.FIT_CENTER
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, v.width * 0.22f) } }
            clipToOutline = true
            layoutParams = LayoutParams(size, size)
        }
        val host = hostOf(tab.url) ?: ""
        return TextView(context).apply {
            text = if (tab.url == UrlPolicy.BLANK) "\u2726" else host.removePrefix("www.").take(1).uppercase().ifEmpty { "?" }
            gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = sizeDp * 0.45f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = GradientDrawable().apply { cornerRadius = size * 0.28f; setColor(if (tab.url == UrlPolicy.BLANK) Color.parseColor("#FF6B7AA8") else iconColor(host)) }
            layoutParams = LayoutParams(size, size)
        }
    }

    private fun activityWindow(): android.view.Window? {
        var c: Context? = context
        while (c is ContextWrapper) { if (c is Activity) return c.window; c = c.baseContext }
        return null
    }

    // ---- persistent thumbnails: cacheDir/thumbs/<sha1(url)>.webp, so restored background tabs keep their last real picture ----
    private val thumbDir = java.io.File(context.cacheDir, "thumbs")
    private val diskIo = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "mdx-thumbs").apply { priority = Thread.MIN_PRIORITY } }

    private fun thumbFile(url: String): java.io.File? {
        if (!url.startsWith("http")) return null
        val h = java.security.MessageDigest.getInstance("SHA-1").digest(url.substringBefore('#').toByteArray()).joinToString("") { "%02x".format(it) }.take(20)
        return java.io.File(thumbDir, "$h.webp")
    }

    private fun saveThumb(tab: EngineTab, bmp: Bitmap) {
        if (tab.isPrivate) return // private tabs leave nothing on disk
        val f = thumbFile(tab.url) ?: return
        diskIo.execute {
            try {
                thumbDir.mkdirs()
                @Suppress("DEPRECATION")
                java.io.FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.WEBP, 60, it) }
            } catch (_: Exception) { f.delete() }
        }
    }

    /** Memory first, then disk. Safe to call on the main thread: files are a few KB. */
    private fun thumbFor(tab: EngineTab): Bitmap? {
        thumbs.get(tab.id)?.let { return it }
        if (tab.isPrivate) return null
        val f = thumbFile(tab.url)?.takeIf { it.isFile } ?: return null
        return try { android.graphics.BitmapFactory.decodeFile(f.path)?.also { thumbs.put(tab.id, it) } } catch (_: Exception) { null }
    }

    private fun dropThumb(tab: EngineTab, remaining: List<EngineTab>) {
        thumbs.remove(tab.id)
        val f = thumbFile(tab.url) ?: return
        if (remaining.none { it !== tab && !it.isPrivate && thumbFile(it.url)?.name == f.name }) diskIo.execute { f.delete() }
    }

    /** Deletes thumbnails that belong to no open tab. */
    fun pruneThumbs() {
        val keep = tabs.filter { !it.isPrivate }.mapNotNull { thumbFile(it.url)?.name }.toSet()
        diskIo.execute { thumbDir.listFiles()?.forEach { if (it.name !in keep) it.delete() } }
    }

    /** Copies what the tab shows on screen into a small bitmap. Only works while the tab is visible. */
    private fun captureThumb(tab: EngineTab, then: (() -> Unit)? = null) {
        val v = tab.view
        val win = activityWindow()
        if (win == null || tab.isSleeping || v.width == 0 || v.height == 0 || !v.isShown) { then?.invoke(); return }
        val loc = IntArray(2); v.getLocationInWindow(loc)
        val tw = 360; val th = (tw * v.height.toFloat() / v.width).toInt().coerceIn(120, 640)
        val bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(win, Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height), bmp, { r ->
                if (r == PixelCopy.SUCCESS) { thumbs.put(tab.id, bmp); saveThumb(tab, bmp) }
                then?.invoke()
            }, ui)
        } catch (e: IllegalArgumentException) { then?.invoke() }
    }

    /** Memory pressure: drop thumbnails first, then put background tabs to sleep. */
    fun onTrimMemory(level: Int) {
        if (level >= 10) thumbs.trimToSize(thumbs.size() / 2)
        if (level == 15 || level >= 40) { thumbs.evictAll(); sleepBackgroundTabs() } // disk copies stay; they are re-read when the switcher opens
    }

    override fun onFaviconChanged(tab: EngineTab) { ui.removeCallbacks(stripRefresh); ui.postDelayed(stripRefresh, 150) }
    private val stripRefresh = Runnable { refreshStrip() }

    private fun tabLabel(tab: EngineTab): String =
        (if (tab.isPrivate) "\uD83D\uDD76 " else "") + (if (tab.isSleeping) "\uD83D\uDCA4 " else "") +
            tab.title.ifBlank { if (tab.url == UrlPolicy.BLANK) "New tab" else tab.url }

    private fun tabChip(tab: EngineTab, vertical: Boolean, widthPx: Int = 0): View {
        val selected = tab === current || tab === splitTab
        val label = TextView(context).apply {
            text = tabLabel(tab)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textSize = 13f
            setTextColor(Color.parseColor(if (tab.isPrivate && !selected) "#FFC8CCDA" else if (selected) "#FF1F2430" else "#FF55596B"))
        }
        val dot = View(context).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor(GROUP_COLORS[tabGroup[tab.id]] ?: "#00000000")) }
            isVisible = tabGroup[tab.id] != null
        }
        val close = ImageButton(context).apply {
            setImageResource(R.drawable.ic_close); background = null; contentDescription = "Close tab"
            setPadding(dp(6), dp(6), dp(6), dp(6)); scaleType = ImageView.ScaleType.FIT_CENTER
            setOnClickListener { closeTab(tab) }
        }
        val grp = tgroups.get(tgroups.groupOf(tab.id))
        return object : LinearLayout(context) {
            private val bar = Paint().apply { color = grp?.let { tgroups.color(it) } ?: 0 }
            override fun dispatchDraw(c: Canvas) { super.dispatchDraw(c); if (grp != null) { if (vertical) c.drawRect(0f, dp(4).toFloat(), dp(3).toFloat(), height - dp(4).toFloat(), bar) else c.drawRect(dp(6).toFloat(), height - dp(3).toFloat(), width - dp(6).toFloat(), height.toFloat(), bar) } }
        }.apply {
            tag = tab; setWillNotDraw(false)
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(if (vertical && vtabCollapsed) 14 else 12), 0, dp(2), 0)
            background = style.tab(this, tab === current)
            if (tab === current) elevation = 0f
            addView(faviconView(tab, 18), LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
            if (!(vertical && vtabCollapsed)) {
                addView(label, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                addView(dot, LayoutParams(dp(7), dp(7)).apply { marginStart = dp(6) })
                addView(close, LayoutParams(dp(28), dp(28)).apply { marginStart = dp(4) })
            } else addView(dot, LayoutParams(dp(7), dp(7)))
            setOnClickListener { select(tab) }
            setOnLongClickListener { tabMenu(tab, this); true }
            layoutParams = if (vertical) LayoutParams(LayoutParams.MATCH_PARENT, dp(36)).apply { bottomMargin = dp(style.tabGapDp) }
                else LayoutParams(widthPx, dp(34)).apply { marginEnd = dp(style.tabGapDp) }
        }
    }

    private fun tabById(id: Int) = tabs.firstOrNull { it.id == id }

    private fun arrangeTabs(vis: List<EngineTab>) = TabGroupLogic.arrange(vis.map { it.id }, { tgroups.groupOf(it) }, { tgroups.get(it)?.collapsed == true }, current?.id)

    /** The coloured name pill that starts a group. Tap collapses or expands; long-press edits. */
    private fun groupHeader(item: TabGroupLogic.Item, vertical: Boolean): View {
        val g = tgroups.get(item.groupId) ?: return View(context)
        val col = tgroups.color(g)
        return TextView(context).apply {
            text = if (g.collapsed) "${g.name} · ${item.count}" else g.name
            textSize = 12f; gravity = Gravity.CENTER_VERTICAL; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE); setPadding(dp(10), 0, dp(10), 0)
            background = GradientDrawable().apply { cornerRadius = dp(9).toFloat(); setColor(if (g.collapsed) col else (col and 0x00FFFFFF) or (0xDD shl 24)) }
            contentDescription = "Tab group ${g.name}, ${if (g.collapsed) "collapsed" else "expanded"}"
            setOnClickListener { tgroups.toggle(g.id); if (g.collapsed && current?.let { tgroups.groupOf(it.id) } == g.id) { /* the tab in use stays visible */ }; refreshStrip() }
            setOnLongClickListener { groupMenu(g, this); true }
            layoutParams = if (vertical) LayoutParams(LayoutParams.MATCH_PARENT, dp(26)).apply { bottomMargin = dp(style.tabGapDp + 2); topMargin = dp(4) } else LayoutParams(LayoutParams.WRAP_CONTENT, dp(26)).apply { marginEnd = dp(3); gravity = Gravity.CENTER_VERTICAL; bottomMargin = dp(4) }
        }
    }

    private fun tabMenu(tab: EngineTab, anchor: View) {
        PopupMenu(context, anchor).apply {
            val cur = tgroups.groupOf(tab.id)
            menu.add(0, 1, 1, "Add to new group")
            tgroups.all().filter { it.id != cur }.forEachIndexed { i, g -> menu.add(0, 100 + g.id, 10 + i, "Add to ${g.name}") }
            if (cur != null) menu.add(0, 2, 5, "Remove from group")
            menu.add(0, 3, 50, "Move to workspace…")
            setOnMenuItemClickListener { m ->
                when {
                    m.itemId == 1 -> { val g = tgroups.create(tab.id); refreshStrip(); renameGroup(g) }
                    m.itemId == 2 -> { tgroups.ungroup(tab.id); refreshStrip() }
                    m.itemId == 3 -> chooseGroup(tab)
                    m.itemId >= 100 -> { tgroups.assign(tab.id, m.itemId - 100); refreshStrip() }
                }
                true
            }
        }.show()
    }

    private fun groupMenu(g: TabGroups.Group, anchor: View) {
        PopupMenu(context, anchor).apply {
            menu.add(0, 1, 1, "Rename group…"); menu.add(0, 2, 2, "Change colour…"); menu.add(0, 3, 3, "Ungroup"); menu.add(0, 4, 4, "Close group")
            setOnMenuItemClickListener { m ->
                when (m.itemId) {
                    1 -> renameGroup(g)
                    2 -> colourGroup(g)
                    3 -> { tgroups.disband(g.id); refreshStrip() }
                    4 -> { val ids = tgroups.membersOf(g.id); tgroups.disband(g.id); tabs.filter { it.id in ids }.forEach { closeTab(it) }; if (tabs.isEmpty()) openTab(null) else refreshStrip() }
                }
                true
            }
        }.show()
    }

    private fun renameGroup(g: TabGroups.Group) {
        val (box, edit) = kit.field("Group name", g.name, "Name")
        kit.sheet("Rename group", box, "Save") { tgroups.rename(g.id, edit.text.toString()); refreshStrip(); true }.show()
    }

    private fun colourGroup(g: TabGroups.Group) {
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(6)) }
        lateinit var dlg: android.app.Dialog
        TabGroupLogic.PALETTE.forEachIndexed { i, hex ->
            row.addView(View(context).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#FF" + hex.removePrefix("#"))); if (i == g.color) setStroke(dp(3), kit.ink) }
                contentDescription = "Colour ${i + 1}"; setOnClickListener { tgroups.recolor(g.id, i); refreshStrip(); dlg.dismiss() }
            }, LayoutParams(dp(30), dp(30)).apply { marginStart = dp(4); marginEnd = dp(4) })
        }
        dlg = kit.sheet("Group colour", row, "Close", null) { true }; dlg.show()
    }

    private fun chooseGroup(tab: EngineTab) {
        val names = listOf("None") + GROUPS
        AlertDialog.Builder(context).setTitle("Move tab to workspace").setItems(names.toTypedArray()) { _, i ->
            if (i == 0) tabGroup.remove(tab.id) else tabGroup[tab.id] = names[i]
            refreshStrip()
            if (panel.isVisible && panelMode == PanelMode.LAYOUT) renderPanel()
        }.show()
    }

    // ---- omnibox, navigation ----

    private fun submitOmnibox() {
        val tab = current ?: openTab(null) ?: return
        val raw = omnibox.text.toString()
        val url = chipEngine?.let { e -> raw.trim().takeIf { it.isNotEmpty() }?.let { e.urlFor(it) } } ?: UrlPolicy.resolveInput(raw, search.default, search.all())
        setChip(null); suggestPop?.dismiss()
        tab.loadUrl(url)
        userEditing = false
        omnibox.clearFocus()
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(omnibox.windowToken, 0)
        tab.view.requestFocus()
    }

    private fun setChip(e: io.github.mackdex.browser.engine.SearchEngine?) {
        chipEngine = e
        engineChip.isVisible = e != null
        if (e != null) { engineChip.text = "Search ${e.name}"; engineChip.background = kit.shape(e.color, dp(13)); omnibox.hint = "Search ${e.name}" } else omnibox.hint = "Search or enter address"
        engineChip.setOnClickListener { setChip(null) }
    }

    private fun refreshEngineUi() {
        val d = search.default
        engineButton.text = d.name.take(1).uppercase(); engineButton.background = kit.shape(d.color, dp(13)); engineButton.contentDescription = "Search engine: ${d.name}"
        current?.takeIf { it.url == UrlPolicy.BLANK }?.postToPage(HOME_BRIDGE, JSONObject().put("type", "engine").put("engine", engineJson()).toString())
    }

    private fun engineJson(): JSONObject = search.default.let { JSONObject().put("name", it.name).put("color", String.format("#%06x", it.color and 0xFFFFFF)) }

    private fun showEnginePicker(anchor: View) {
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(6), dp(6), dp(6)) }
        lateinit var pw: android.widget.PopupWindow
        search.all().forEach { e ->
            val on = e.id == search.defaultId
            col.addView(kit.row(TextView(context).apply { text = e.name.take(1).uppercase(); gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = 12f; setTypeface(typeface, android.graphics.Typeface.BOLD); background = kit.shape(e.color, dp(9)); layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)) },
                e.name, e.keyword, if (on) kit.icon("check", kit.accent, 18) else null) { search.defaultId = e.id; pw.dismiss() })
        }
        col.addView(kit.hairline())
        col.addView(kit.row(kit.icon("settings", kit.mute, 20), "Search engine settings", null, null) { pw.dismiss(); openSettings(SettingsPage.Section.SEARCH) })
        val card = CappedScroll(context).apply { addView(col); maxHeightPx = (height * .8f).toInt(); background = kit.popover(); clipToOutline = true; outlineProvider = android.view.ViewOutlineProvider.BACKGROUND }
        pw = android.widget.PopupWindow(card, minOf(dp(300), (width * .92f).toInt()), ViewGroup.LayoutParams.WRAP_CONTENT, true)
        pw.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)); pw.elevation = dp(14).toFloat(); pw.isOutsideTouchable = true
        if (anchor === pages) pw.showAtLocation(this, Gravity.CENTER_HORIZONTAL or Gravity.TOP, 0, dp(200)) else pw.showAsDropDown(anchor, 0, dp(6), Gravity.END)
        kit.animateIn(card)
    }

    private var suggestJob: Runnable? = null
    private fun scheduleSuggestions(text: String) {
        suggestJob?.let { ui.removeCallbacks(it) }
        if (!search.suggestions || chipEngine == null && text.length < 2 || text.isBlank() || text.contains("://") || text.startsWith("@") && !text.contains(' ')) { suggestPop?.dismiss(); return }
        val job = Runnable {
            Thread {
                val list = search.fetchSuggestions(text.trim())
                ui.post { if (omnibox.hasFocus() && omnibox.text.toString() == text) showSuggestions(list) }
            }.start()
        }
        suggestJob = job; ui.postDelayed(job, 250)
    }

    private fun showSuggestions(list: List<String>) {
        suggestPop?.dismiss()
        if (list.isEmpty()) return
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(6), dp(6), dp(6)) }
        lateinit var pw: android.widget.PopupWindow
        list.forEach { q -> col.addView(kit.row(kit.icon("search", kit.mute, 18), q, null, null) { pw.dismiss(); omnibox.setText(q); submitOmnibox() }) }
        col.background = kit.popover()
        pw = android.widget.PopupWindow(col, omniWrap.width, ViewGroup.LayoutParams.WRAP_CONTENT, false)
        pw.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)); pw.elevation = dp(10).toFloat()
        suggestPop = pw
        pw.showAsDropDown(omniWrap, 0, dp(4))
    }

    private fun goHome() { current?.loadHomePage(homeHtml) }

    private fun toggleBookmark() {
        val tab = current ?: return
        if (tab.url == UrlPolicy.BLANK || tab.isErrorPage) return
        toast(if (store.toggleBookmark(tab.title, tab.url)) "Bookmarked" else "Bookmark removed")
        refreshToolbar()
        if (panel.isVisible) renderPanel()
    }

    private fun setDesktopMode(enabled: Boolean) {
        desktopMode = enabled
        prefs.edit { putBoolean(PREF_DESKTOP, enabled) }
        tabs.forEach { it.setDesktopMode(enabled) }
        current?.reload()
        refreshToolbar()
    }

    // ---- zoom ----

    private fun stepZoom(dir: Int) {
        val i = ZOOM_STEPS.indexOfFirst { it >= zoom }.let { if (it < 0) ZOOM_STEPS.lastIndex else it }
        val next = if (dir > 0) ZOOM_STEPS.getOrElse(if (ZOOM_STEPS[i] > zoom) i else i + 1) { ZOOM_STEPS.last() }
        else ZOOM_STEPS.getOrElse(if (ZOOM_STEPS[i] < zoom) i else i - 1) { ZOOM_STEPS.first() }
        setZoom(next)
    }

    private fun setZoom(percent: Int) {
        zoom = percent.coerceIn(50, 200)
        prefs.edit { putInt(PREF_ZOOM, zoom) }
        tabs.forEach { it.setZoomPercent(zoom) }
        toast("Zoom $zoom%")
    }

    // ---- find in page ----

    private fun openFind() {
        findBar.isVisible = true
        findInput.requestFocus()
        findInput.selectAll()
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(findInput, 0)
    }

    private fun closeFind() {
        findBar.isVisible = false
        findCount.text = ""
        current?.clearFind()
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(findInput.windowToken, 0)
        current?.view?.requestFocus()
    }

    // ---- profiles ----

    private fun closeAllTabs() {
        splitTab = null; settings.close(); devTools.close(); taskManager.close(); closeOverlays()
        tabs.toList().forEach { t ->
            shareController.onTabGone(t); devTools.forget(t)
            tabGroup.remove(t.id); loadingRequested -= t.id; scriptsRan.remove(t.id); dropThumb(t, tabs - t)
            if (!t.isSleeping) pages.removeView(t.view)
            t.destroy()
        }
        tabs.clear(); current = null; activeGroup = null; tgroups.clear()
    }

    /** Leaves the current profile (its open tabs are saved first) and opens [id] with its own cookies, history, bookmarks and tabs. */
    private fun switchProfile(id: String) {
        if (id == profiles.activeId && !profiles.isGuest) return
        if (profiles.all().none { it.id == id }) return
        val wasGuest = profiles.isGuest
        saveSession(); closeAllTabs()
        if (wasGuest) { BrowserStore(context, "_guest").wipe(); engine.deletePrivateData(); wipeGuestScope() }
        profiles.activate(id); scopeStores()
        store = BrowserStore(context, profiles.suffix())
        restoreSession(); if (tabs.isEmpty()) openTab(null)
        refreshProfileButton(); if (panel.isVisible) renderPanel(); settings.refresh()
        toast("Profile: ${profiles.active.name}")
    }

    /** A throwaway session on the private engine profile. Entering and leaving both wipe it. */
    private fun browseAsGuest() {
        if (profiles.isGuest) return
        saveSession(); closeAllTabs()
        engine.deletePrivateData()
        store = BrowserStore(context, "_guest").also { it.wipe() }
        profiles.activate(ProfileBook.GUEST); wipeGuestScope()
        openTab(null)
        refreshProfileButton(); if (panel.isVisible) renderPanel()
        toast("Guest session. Nothing is saved.")
    }

    private fun removeProfile(id: String) {
        if (id == ProfileBook.DEFAULT) return
        val p = profiles.all().firstOrNull { it.id == id } ?: return
        AlertDialog.Builder(context).setTitle("Remove ${p.name}?")
            .setMessage("Its bookmarks, history, cookies and logins on this device are deleted. This cannot be undone.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Remove") { _, _ ->
                if (profiles.activeId == id) switchProfile(ProfileBook.DEFAULT)
                val suffix = profiles.suffix(id)
                BrowserStore(context, suffix).wipe()
                prefs.edit { remove(PREF_SESSION + suffix); remove(PREF_GROUPS + suffix); remove(PREF_INDEX + suffix) }
                context.deleteSharedPreferences("site_settings$suffix"); context.deleteSharedPreferences("shields$suffix")
                auth?.signOut(id)
                val gone = engine.deleteProfile(profiles.engineProfile(id))
                profiles.remove(id); settings.refresh(); toast(if (gone) "Profile removed" else "Profile removed (web data is cleared on next start)")
            }.show()
    }

    private fun refreshProfileButton() {
        val a = profiles.active
        val photo = profiles.avatarFile(a.id).takeIf { a.account != null && it.exists() && it.length() > 0 }?.let { android.graphics.BitmapFactory.decodeFile(it.path) }
        if (photo != null) {
            profileAvatar.text = ""
            profileAvatar.background = androidx.core.graphics.drawable.RoundedBitmapDrawableFactory.create(resources, photo).apply { isCircular = true }
        } else {
            profileAvatar.text = a.name.trim().take(1).uppercase().ifEmpty { "?" }
            profileAvatar.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(a.color) }
        }
        profileSlot.contentDescription = "Profile: ${a.name}"
    }

    private fun showProfileCard(anchor: View) {
        val vis = Rect(); getWindowVisibleDisplayFrame(vis)
        val loc = IntArray(2); anchor.getLocationOnScreen(loc)
        val touch = appliedMode == ChromeMode.TOUCH
        val room = if (touch) loc[1] - vis.top - kit.dp(12) else vis.bottom - (loc[1] + anchor.height) - kit.dp(56)
        profileCard.show(this, anchor, profiles, auth, touch, (height - toolbar.top).coerceAtLeast(0), room.coerceAtLeast(kit.dp(220)), ProfileActions(
            onSwitch = { switchProfile(it) },
            onNewLocal = { prompt("New local profile", "") { n -> val p = profiles.add(n); switchProfile(p.id) } },
            onGuest = { browseAsGuest() },
            onManage = { openSettings(SettingsPage.Section.PROFILES) },
            onSignIn = { prov, newProfile ->
                val target = if (newProfile || profiles.isGuest) null else profiles.activeId
                if (auth?.begin(prov, target) != true) toast("Could not open the ${prov.label} sign-in page") else toast("Finish signing in in your browser, then come back")
            },
            onSignOut = { val id = profiles.activeId; auth?.signOut(id); refreshProfileButton(); settings.refresh(); toast("Signed out. This profile is local again") },
            onTile = { when (it) { "autofill" -> openSettings(SettingsPage.Section.PASSWORDS); "history" -> showPanel(PanelMode.HISTORY); "downloads" -> showPanel(PanelMode.DOWNLOADS); else -> openSettings(null) } },
        ))
    }

    private fun prompt(title: String, initial: String, ok: (String) -> Unit) {
        val (f, input) = kit.field("Name", initial, "Name")
        kit.sheet(title, f, "OK") { ok(input.text.toString()); true }.show()
    }

    // ---- settings, developer tools, task manager, full screen ----

    private fun openSettings(section: SettingsPage.Section?) {
        panel.isVisible = false; switcher.isVisible = false; taskManager.close()
        settings.open(section)
    }

    private fun toggleDevTools() {
        if (devTools.isOpen) { devTools.close(); return }
        tabs.forEach { it.setRequestLogging(true) }
        devTools.open()
        applyPagesFrame()
    }

    private fun toggleTaskManager() { if (taskManager.isOpen) taskManager.close() else { panel.isVisible = false; taskManager.open() } }

    /** Hides the tab strip and toolbar and the system bars. Esc or the pill brings them back. */
    private fun setChromeFullscreen(on: Boolean) {
        chromeFs = on
        toolbar.isVisible = !on; exitFullscreen.isVisible = on
        host.setFullscreen(on)
        applyLayout()
    }

    // ---- menu ----

    /** Back and forward answer at once, then once more after the page reports its new history (the engine posts it). */
    private fun navigate(go: (EngineTab) -> Unit) {
        val tab = current ?: return
        go(tab); refreshToolbar()
        ui.postDelayed({ refreshToolbar() }, 150); ui.postDelayed({ refreshToolbar() }, 700)
    }

    private fun showMenu(anchor: View) {
        val m = MenuPopover(context, kit)
        val p = profiles.active
        // The toolbar avatar is the way in to profiles; the menu only repeats it when the toolbar has no room for that button.
        if ("profile" in hiddenSlots) m.header(kit.avatar(p.name, p.color, 32), p.name, if (profiles.isGuest) "Guest session" else "Local profile") { showProfileCard(anchor) }
        val tab = current
        if (hiddenSlots.any { it in setOf("back", "forward", "home", "star", "reload") }) m.iconRow(listOf(
            Triple("back", "Back", Pair(tab?.canGoBack == true, { navigate { it.goBack() } })),
            Triple("forward", "Forward", Pair(tab?.canGoForward == true, { navigate { it.goForward() } })),
            Triple("reset", "Reload", Pair(tab != null, { tab?.reload() ; Unit })),
            Triple("home", "Home", Pair(true, { goHome() })),
            Triple("star", "Bookmark", Pair(tab != null && tab.url != UrlPolicy.BLANK && !tab.isErrorPage, { toggleBookmark() })),
        ))
        m.item("tab", "New tab", "Ctrl+T") { openTab(null) }
        m.item("private", "New private tab", "Ctrl+Shift+N") { openTab(null, private = true) }
        m.divider()
        m.zoomRow(zoom, { dir -> stepZoom(dir); zoom }, { setZoom(100); zoom }) { setChromeFullscreen(true) }
        m.divider()
        m.item("star", "Bookmarks", "Ctrl+B") { showPanel(PanelMode.BOOKMARKS) }
        m.item("history", "History", "Ctrl+H") { showPanel(PanelMode.HISTORY) }
        m.item("download", "Downloads", "Ctrl+J") { showPanel(PanelMode.DOWNLOADS) }
        m.item("code", "Scripts") { showPanel(PanelMode.SCRIPTS) }
        m.item("key", "Passwords & autofill") { openSettings(SettingsPage.Section.PASSWORDS) }
        m.divider()
        m.item("split", "Split view", "Ctrl+\\", enabled = layout?.canSplit == true, checked = splitTab != null) { toggleSplit() }
        m.item("find", "Find in page", "Ctrl+F") { openFind() }
        m.item("pin", "Copy coordinates", "Ctrl+Shift+L") { coordTool.quickCopy() }
        m.item("trash", "Clear browsing data", "Ctrl+Shift+Del") { confirmClearData() }
        m.divider()
        m.group("tools", "More tools") { mm ->
            mm.inner(this, "devtools", "Developer tools", "Ctrl+Shift+I") { toggleDevTools() }
            mm.inner(this, "tasks", "Task manager", "Shift+Esc") { toggleTaskManager() }
            mm.inner(this, "reader", "Reader mode") { readerMode() }
            mm.inner(this, "layout", "Desktop site", checked = desktopMode) { setDesktopMode(!desktopMode) }
            mm.inner(this, "palette", "Layout & appearance") { openSettings(SettingsPage.Section.APPEARANCE) }
            mm.inner(this, "shield", "Shields for this site", "Ctrl+K") { showShieldsDialog() }
            mm.inner(this, "lock", "Site settings") { showSitePanel() }
            mm.inner(this, "tab", "Workspace for this tab") { current?.let { chooseGroup(it) } }
            mm.inner(this, "external", "Open in another browser") { openExternally() }
            mm.inner(this, "close", "Close tab", "Ctrl+W") { current?.let { closeTab(it) } }
        }
        m.pinned("settings", "Settings", "Ctrl+,") { openSettings(null) }
        m.pinned("help", "Help & shortcuts") { showHelp() }
        val vis = Rect(); getWindowVisibleDisplayFrame(vis)
        val at = IntArray(2); anchor.getLocationOnScreen(at)
        val touch = appliedMode == ChromeMode.TOUCH
        val room = if (touch) at[1] - vis.top - dp(12) else vis.bottom - (at[1] + anchor.height) - dp(48) // leaves room for a floating dock
        m.show(this, anchor, touch, room.coerceAtLeast(dp(240)), (height - toolbar.top).coerceAtLeast(0))
    }

    private fun showHelp() {
        val rows = listOf("Ctrl+T" to "New tab", "Ctrl+Shift+N" to "New private tab", "Ctrl+W" to "Close tab", "Ctrl+Tab" to "Next tab", "Ctrl+L" to "Address bar",
            "Ctrl+F" to "Find in page", "Ctrl+D" to "Bookmark page", "Ctrl+B" to "Sidebar", "Ctrl+H" to "History", "Ctrl+J" to "Downloads", "Ctrl+K" to "Shields",
            "Ctrl+\\" to "Split view", "Ctrl+Shift+A" to "Tab switcher", "Ctrl+Plus / Minus / 0" to "Zoom", "Ctrl+Shift+I" to "Developer tools", "Shift+Esc" to "Task manager",
            "Ctrl+," to "Settings", "Alt+Left / Right" to "Back / Forward", "Alt+Home" to "Home", "F5, Ctrl+R" to "Reload", "Esc" to "Close panel or full screen")
        val col = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(4)) }
        rows.forEach { (k, v) -> col.addView(LinearLayout(context).apply { setPadding(0, dp(5), 0, dp(5))
            addView(kit.text(v, 13.5f, kit.ink), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)); addView(kit.text(k, 12.5f, kit.mute).apply { typeface = android.graphics.Typeface.MONOSPACE }) }) }
        AlertDialog.Builder(context).setTitle("Keyboard shortcuts").setView(ScrollView(context).apply { addView(col) }).setPositiveButton("Done", null).show()
    }

    private fun confirmClearData() {
        AlertDialog.Builder(context)
            .setTitle("Clear browsing data?")
            .setMessage("Cookies, site data, cache and history will be deleted. Bookmarks are kept. You will be signed out of sites.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear") { _, _ ->
                engine.clearBrowsingData(); store.clearHistory()
                if (panel.isVisible) renderPanel()
                toast("Browsing data cleared")
            }.show()
    }

    private fun openExternally() {
        val url = current?.url?.takeIf { UrlPolicy.isNavigable(it) && it != UrlPolicy.BLANK } ?: run { toast("Nothing to open"); return }
        val chooser = Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE), "Open in")
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context.packageName, "${context.packageName}.MainActivity")))
        try { context.startActivity(chooser) } catch (_: Exception) { toast("No other browser found") }
    }

    // ---- side panel (sidebar) ----

    private fun buildPanelChrome() {
        panel.removeAllViews()
        panel.setBackgroundColor(kit.canvas)
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(10), dp(6), dp(4)); setBackgroundColor(Color.WHITE) }
        header.addView(kit.text("Sidebar", 17f, kit.ink, true), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        header.addView(iconButton("close", "Close sidebar") { panel.isVisible = false })
        panel.addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        panelTabs.removeAllViews(); panelTabs.setBackgroundColor(Color.WHITE); panelTabs.setPadding(dp(6), 0, dp(6), dp(6))
        for ((icon, label, mode) in SIDEBAR_PAGES) {
            val cell = LinearLayout(context).apply {
                orientation = VERTICAL; gravity = Gravity.CENTER; tag = mode; contentDescription = label; setPadding(dp(2), dp(7), dp(2), dp(6))
                addView(kit.icon(icon, kit.mute, 20)); addView(kit.text(label, 11f, kit.mute, false, 1).apply { gravity = Gravity.CENTER; setPadding(0, dp(3), 0, 0) })
                setOnClickListener { panelQuery = ""; showPanel(mode) }
            }
            panelTabs.addView(cell, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        panel.addView(panelTabs, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        panel.addView(kit.hairline(), LayoutParams(LayoutParams.MATCH_PARENT, 1))
        panel.addView(panelSearch, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        (panelBody.parent as? ViewGroup)?.removeView(panelBody)
        panelScroll.removeAllViews(); panelScroll.addView(panelBody)
        panelBody.setPadding(dp(12), dp(6), dp(12), dp(16))
        panel.addView(panelScroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private fun iconButton(icon: String, desc: String, size: Int = 36, tint: Int = kit.mute, onClick: () -> Unit) = kit.icon(icon, tint, 16).apply {
        contentDescription = desc; setPadding(dp(10), dp(10), dp(10), dp(10)); background = kit.ripple(null, dp(18)); isClickable = true; isFocusable = true
        layoutParams = LayoutParams(dp(size), dp(size)); setOnClickListener { onClick() }
    }

    private fun showPanel(mode: PanelMode) {
        if (mode != panelMode) panelQuery = ""
        panelMode = mode; lastSidebarMode = mode
        switcher.isVisible = false
        panel.isVisible = true
        renderPanel()
    }

    private fun toggleSidebar() { if (panel.isVisible) panel.isVisible = false else showPanel(lastSidebarMode) }

    private fun renderPanel() {
        for (i in 0 until panelTabs.childCount) {
            val c = panelTabs.getChildAt(i) as LinearLayout; val on = c.tag == panelMode
            c.background = kit.ripple(if (on) kit.shape(kit.accentSoft, kit.radius) else null)
            (c.getChildAt(0) as ImageView).setImageDrawable(Icons.get(SIDEBAR_PAGES[i].first, if (on) kit.accent else kit.mute))
            (c.getChildAt(1) as TextView).setTextColor(if (on) kit.accent else kit.mute)
        }
        val searchable = panelMode != PanelMode.MEETINGS
        val hasField = panelSearch.childCount > 0 && panelSearch.tag == panelMode
        if (!searchable) { panelSearch.removeAllViews(); panelSearch.tag = null }
        else if (!hasField) {
            panelSearch.removeAllViews(); panelSearch.tag = panelMode
            panelSearch.setPadding(dp(12), dp(10), dp(12), dp(4))
            panelSearch.addView(kit.searchField(when (panelMode) { PanelMode.BOOKMARKS -> "Search bookmarks"; PanelMode.HISTORY -> "Search history"; PanelMode.DOWNLOADS -> "Search downloads"; else -> "Search scripts" }) { q -> panelQuery = q.trim(); renderPanelBody() })
        }
        renderPanelBody()
    }

    private fun renderPanelBody() {
        panelBody.removeAllViews()
        when (panelMode) {
            PanelMode.MEETINGS -> renderMeetings()
            PanelMode.LAYOUT -> { panelMode = PanelMode.BOOKMARKS; renderPanelBody() }
            PanelMode.BOOKMARKS -> {
                val list = store.bookmarks().filter { matchesQuery(it.title, it.url) }
                val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(4), 0, dp(8)) }
                bar.addView(kit.text("${list.size} ${if (list.size == 1) "bookmark" else "bookmarks"}", 12f, kit.mute), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                bar.addView(kit.smallButton("Import") { importBookmarks() }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(6) })
                bar.addView(kit.smallButton("Export") { exportBookmarks() })
                panelBody.addView(bar)
                if (list.isEmpty()) emptyState("star", if (panelQuery.isEmpty()) "No bookmarks yet" else "No matches", if (panelQuery.isEmpty()) "Tap the star in the address bar, or import an HTML bookmarks file from another browser." else "Nothing in your bookmarks matches \"$panelQuery\".")
                else listCard(list) { e -> pageRow(e.title, e.url, "Remove bookmark") { store.removeBookmark(e.url); renderPanelBody(); refreshToolbar() } }
            }
            PanelMode.HISTORY -> {
                val all = store.history()
                val list = all.filter { matchesQuery(it.title, it.url) }
                if (list.isEmpty()) emptyState("history", if (panelQuery.isEmpty()) "History is empty" else "No matches", if (panelQuery.isEmpty()) "Pages you visit show up here. Private tabs are never recorded." else "Nothing in your history matches \"$panelQuery\".")
                else {
                    val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(4), 0, dp(8)) }
                    bar.addView(kit.text("${list.size} ${if (list.size == 1) "page" else "pages"}", 12f, kit.mute), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                    bar.addView(kit.smallButton("Clear last hour") { val n = store.clearLastHour(); toast(if (n == 0) "Nothing visited in the last hour" else "Cleared $n ${if (n == 1) "page" else "pages"}"); renderPanelBody() }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(6) })
                    bar.addView(kit.smallButton("Clear all", danger = true) { store.clearHistory(); renderPanelBody() })
                    panelBody.addView(bar)
                    HistoryLogic.group(list, { it.time }, System.currentTimeMillis()).forEach { (bucket, items) ->
                        panelBody.addView(kit.section(bucket.label))
                        listCard(items) { e -> pageRow(e.title, e.url, null, null) }
                    }
                }
            }
            PanelMode.DOWNLOADS -> {
                val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                val list = store.downloads().filter { matchesQuery(it.name, it.url) }
                if (list.isEmpty()) emptyState("download", if (panelQuery.isEmpty()) "No downloads yet" else "No matches", if (panelQuery.isEmpty()) "Files you download are saved to your Downloads folder." else "No download matches \"$panelQuery\".")
                else {
                    var active = false
                    val card = kit.card()
                    list.forEachIndexed { i, d -> if (i > 0) card.addView(kit.hairline(12)); if (downloadRow(card, dm, d)) active = true }
                    panelBody.addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                    if (active) ui.postDelayed({ if (panel.isVisible && panelMode == PanelMode.DOWNLOADS) renderPanelBody() }, 1000) // live progress
                }
            }
            PanelMode.SCRIPTS -> renderScripts()
        }
    }

    private fun importBookmarks() {
        host.pickFiles(listOf("text/html", "application/xhtml+xml", "text/plain"), false) { uris ->
            val u = uris?.firstOrNull() ?: return@pickFiles
            Thread {
                val marks = try { context.contentResolver.openInputStream(Uri.parse(u))?.use { BookmarkIO.parse(it.readBytes().toString(Charsets.UTF_8)) } } catch (_: Exception) { null }
                ui.post {
                    if (marks == null) toast("Could not read that file")
                    else if (marks.isEmpty()) toast("No bookmarks found in that file")
                    else { val n = store.importBookmarks(marks.map { BrowserStore.Entry(it.title, it.url) }); toast("Imported $n new ${if (n == 1) "bookmark" else "bookmarks"}" + if (n < marks.size) " (${marks.size - n} already saved)" else ""); renderPanelBody(); refreshToolbar() }
                }
            }.start()
        }
    }

    private fun exportBookmarks() {
        val list = store.bookmarks()
        if (list.isEmpty()) { toast("No bookmarks to export"); return }
        host.saveFile("mackdex-bookmarks.html", "text/html") { uri ->
            if (uri == null) return@saveFile
            Thread {
                val ok = try { context.contentResolver.openOutputStream(Uri.parse(uri))?.use { it.write(BookmarkIO.export(list.map { BookmarkIO.Mark(it.title, it.url) }).toByteArray(Charsets.UTF_8)) } != null } catch (_: Exception) { false }
                ui.post { toast(if (ok) "Exported ${list.size} bookmarks" else "Could not save the file") }
            }.start()
        }
    }

    private fun matchesQuery(vararg fields: String) = panelQuery.isEmpty() || fields.any { it.contains(panelQuery, true) }

    private fun emptyState(icon: String, title: String, body: String) = panelBody.addView(kit.empty(icon, title, body))

    private fun <T> listCard(items: List<T>, row: (T) -> View) {
        val card = kit.card()
        items.forEachIndexed { i, it -> if (i > 0) card.addView(kit.hairline(52)); card.addView(row(it)) }
        panelBody.addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    /** The site icon when a tab of that site has one, else a coloured letter. */
    private fun siteBadge(url: String, size: Int = 28): View {
        val h = hostOf(url).orEmpty()
        val fav = tabs.firstOrNull { it.favicon != null && hostOf(it.url) == h }?.favicon
        if (fav != null) return ImageView(context).apply { setImageBitmap(fav); layoutParams = LayoutParams(dp(size), dp(size)); scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(dp(3), dp(3), dp(3), dp(3)); background = kit.shape(Color.parseColor("#FFF1F3F8"), dp(8)) }
        return kit.letterBadge(h.ifEmpty { url }, size)
    }

    private fun pageRow(title: String, url: String, removeLabel: String?, onRemove: (() -> Unit)?): View {
        val trailing = if (removeLabel != null) iconButton("close", removeLabel, 32) { onRemove?.invoke() } else null
        return kit.row(siteBadge(url), title.ifBlank { url }, hostOf(url) ?: url, trailing) { current?.loadUrl(url); panel.isVisible = false }
    }

    /** One downloads row with progress, Open and Delete. Returns true while the download is still running. */
    private fun downloadRow(into: LinearLayout, dm: DownloadManager, d: BrowserStore.Download): Boolean {
        var status = -1; var done = 0L; var total = 0L
        try {
            dm.query(DownloadManager.Query().setFilterById(d.id)).use { c ->
                if (c.moveToFirst()) {
                    status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                }
            }
        } catch (_: Exception) {}
        val running = status == DownloadManager.STATUS_RUNNING || status == DownloadManager.STATUS_PENDING || status == DownloadManager.STATUS_PAUSED
        val text = when (status) {
            DownloadManager.STATUS_SUCCESSFUL -> "Saved to Downloads"
            DownloadManager.STATUS_FAILED -> "Failed"
            DownloadManager.STATUS_PAUSED -> "Paused"
            -1 -> "Removed"
            else -> if (total > 0) "Downloading ${done * 100 / total}%  \u00B7  ${done / 1024} of ${total / 1024} KB" else "Downloading..."
        }
        val row = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(12), dp(10), dp(10), dp(8)) }
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(kit.icon("download", kit.accent, 22), LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(12) })
        val col = LinearLayout(context).apply { orientation = VERTICAL }
        col.addView(kit.text(d.name, 14f, kit.ink, false, 1)); col.addView(kit.text(text, 12f, if (status == DownloadManager.STATUS_FAILED) kit.danger else kit.mute, false, 1))
        top.addView(col, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        row.addView(top)
        if (running && total > 0) row.addView(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = (done * 100 / total).toInt(); progressTintList = ColorStateList.valueOf(kit.accent)
        }, LayoutParams(LayoutParams.MATCH_PARENT, dp(4)).apply { topMargin = dp(8) })
        val actions = LinearLayout(context).apply { gravity = Gravity.END; setPadding(0, dp(8), 0, 0) }
        if (status == DownloadManager.STATUS_SUCCESSFUL) actions.addView(kit.smallButton("Open", primary = true) { openDownload(dm, d) }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(8) })
        actions.addView(kit.smallButton(if (running) "Cancel" else "Delete", danger = true) { dm.remove(d.id); store.removeDownload(d.id); renderPanelBody() })
        row.addView(actions, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        into.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        return running
    }

    private fun openDownload(dm: DownloadManager, d: BrowserStore.Download) {
        val uri = dm.getUriForDownloadedFile(d.id) ?: run { toast("The file is gone"); return }
        val mime = dm.getMimeTypeForDownloadedFile(d.id)
        try { context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
        catch (_: Exception) { toast("No app can open this file") }
    }

    private fun renderScripts() {
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(4), 0, dp(8)) }
        head.addView(kit.text("Userscripts run in the page after it loads.", 12f, kit.mute), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        head.addView(kit.smallButton("Add script", primary = true) { showAddScript() })
        panelBody.addView(head)
        val list = scripts.all().filter { matchesQuery(it.name, it.matches.joinToString(" ")) }
        if (list.isEmpty()) { emptyState("code", if (panelQuery.isEmpty()) "No scripts yet" else "No matches", if (panelQuery.isEmpty()) "Add a userscript to change how a site looks or behaves. Chrome extensions (.crx) cannot run in this browser." else "No script matches \"$panelQuery\"."); return }
        listCard(list) { sc ->
            val sw = Switch(context).apply { isChecked = sc.enabled; setOnCheckedChangeListener { _, on -> scripts.setEnabled(sc.id, on) } }
            val del = iconButton("trash", "Delete ${sc.name}", 32, kit.danger) { scripts.remove(sc.id); renderPanelBody() }
            val right = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; addView(sw); addView(del) }
            kit.row(kit.icon("code", kit.accent, 22), sc.name, sc.matches.joinToString(", "), right)
        }
    }

    private fun showAddScript() {
        val form = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val name = EditText(context).apply { hint = "Name" ; setSingleLine() }
        val pats = EditText(context).apply { hint = "URL patterns, e.g. https://example.com/*"; setSingleLine() }
        val code = EditText(context).apply { hint = "JavaScript (max 20 KB)"; minLines = 5; gravity = Gravity.TOP; textSize = 12f; typeface = android.graphics.Typeface.MONOSPACE }
        form.addView(name); form.addView(pats); form.addView(code)
        val dialog = AlertDialog.Builder(context).setTitle("Add userscript").setView(form)
            .setNegativeButton("Cancel", null).setPositiveButton("Save", null).create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val err = scripts.add(name.text.toString(), pats.text.toString(), code.text.toString())
            if (err != null) toast(err) else { dialog.dismiss(); renderPanelBody() }
        } }
        dialog.show()
    }

    // ---- TabListener ----

    override fun onUrlChanged(tab: EngineTab, url: String) { loadingRequested -= tab.id; if (tab === current) refreshToolbar() }
    override fun onTitleChanged(tab: EngineTab, title: String) = refreshStrip()

    override fun onProgressChanged(tab: EngineTab, progress: Int) {
        if (progress in 20..100 && !tab.isErrorPage && UrlPolicy.isNavigable(tab.url)) shields.cosmeticScript(tab.url)?.let { tab.runScript(it) }
        if (progress == 100) devTools.onPageFinished(tab)
        if (progress == 100 && !tab.isErrorPage && tab.url != UrlPolicy.BLANK && UrlPolicy.isNavigable(tab.url)) {
            if (!tab.isPrivate) store.addHistory(tab.title, tab.url)
            runUserscripts(tab)
            ui.postDelayed({ if (tab === current && !tab.isSleeping) captureThumb(tab) }, 900)
        }
        if (progress in 1..99 || progress == 100) ui.removeCallbacks(badgeTick).also { if (progress < 100 && tab === current) ui.postDelayed(badgeTick, 800) }
        if (tab === current) refreshToolbar()
    }

    private val badgeTick = object : Runnable { override fun run() { refreshToolbar(); if ((current?.progress ?: 100) < 100) ui.postDelayed(this, 800) } }

    private val scriptsRan = HashSet<Int>() // tabs whose current page already got its userscripts (progress hits 100 more than once)

    private fun runUserscripts(tab: EngineTab) {
        if (!scriptsRan.add(tab.id)) return
        for (sc in scripts.scriptsFor(tab.url)) {
            val js = "(function(){try{\n" + sc.source + "\n}catch(e){console.error('userscript \"" + sc.name.replace("\\", "").replace("\"", "") + "\" failed',e)}})();"
            tab.runScript(js)
        }
    }

    /** Applies the site's saved choices (desktop site, popups, shield level) as a page starts. */
    private fun applySiteSettings(tab: EngineTab, url: String) {
        val h = hostOf(url) ?: return
        tab.setPopupsAllowed(sites.perm(h, SiteStore.POPUPS, Perm.BLOCK, tab.isPrivate) == Perm.ALLOW)
        tab.setThirdPartyCookies(shields.sites.modeFor(h) != ShieldsMode.STRICT)
        val want = sites.desktop(h, tab.isPrivate) ?: desktopMode
        if (want != tab.desktopMode) { tab.setDesktopMode(want); ui.post { tab.reload() } }
    }

    override fun onPageStarted(tab: EngineTab, url: String) {
        if (url.startsWith("data:")) return
        scriptsRan.remove(tab.id)
        devTools.onNavigation(tab)
        applySiteSettings(tab, url)
        shareController.onTabNavigated(tab) // a new page load ends a share: the shim lived in the old page
    }

    override fun onNavigationStateChanged(tab: EngineTab) { if (tab === current) refreshToolbar() }

    override fun onConsoleMessage(tab: EngineTab, level: String, message: String, source: String, line: Int) { devTools.onConsole(tab, level, message, source, line) }
    override fun onRequestSeen(tab: EngineTab, method: String, url: String, kind: String, blocked: Boolean, status: Int) { devTools.onRequest(tab, method, url, kind, blocked, status) }

    override fun onLoadError(tab: EngineTab, failingUrl: String?, error: LoadError) {
        if (error == LoadError.CRASHED) {
            val url = tab.url
            closeTab(tab)
            if (UrlPolicy.isNavigable(url) && url != UrlPolicy.BLANK) openTab(url)
        }
    }

    override fun onCreateTab(opener: EngineTab): EngineTab? = openTab(null, private = opener.isPrivate)
    override fun onCloseRequested(tab: EngineTab) = closeTab(tab)
    override fun onHttpsUpgrade(tab: EngineTab, from: String, to: String) { toast("Upgraded to https") }

    override fun onPageMessage(tab: EngineTab, bridge: String, origin: String, message: String) {
        when (bridge) {
            ScreenShareController.BRIDGE -> shareController.onPageMessage(tab, origin, message)
            HOME_BRIDGE -> onHomeMessage(tab, message)
        }
    }

    private fun onHomeMessage(tab: EngineTab, message: String) {
        when {
            message.startsWith("open:") -> tab.loadUrl(UrlPolicy.resolveInput(message.removePrefix("open:"), search.default, search.all()))
            message == "engine" -> showEnginePicker(pages)
            message == "paste" -> {
                val text = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
                    ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().take(2000)
                tab.postToPage(HOME_BRIDGE, JSONObject().put("type", "paste").put("text", text).toString())
            }
            message == "status" -> {
                val helper = when {
                    !FrameClient.isMackDexInstalled(context) -> "missing"
                    !FrameClient.isMackDexTrusted(context) -> "untrusted"
                    else -> "ready"
                }
                tab.postToPage(HOME_BRIDGE, JSONObject().put("type", "status")
                    .put("camera", host.hasPermission(Manifest.permission.CAMERA))
                    .put("mic", host.hasPermission(Manifest.permission.RECORD_AUDIO))
                    .put("helper", helper)
                    .put("blockedToday", shields.blockedToday())
                    .put("engine", engineJson())
                    .put("bookmarks", org.json.JSONArray().also { a -> store.bookmarks().take(12).forEach { e -> a.put(JSONObject().put("t", e.title).put("u", e.url)) } })
                    .toString())
            }
        }
    }

    override fun onFindResult(tab: EngineTab, activeIndex: Int, total: Int) {
        if (tab === current && findBar.isVisible) findCount.text = if (findInput.text.isNullOrEmpty()) "" else if (total == 0) "No matches" else "$activeIndex of $total"
    }

    override fun onMediaPermissionRequest(tab: EngineTab, origin: String, kinds: Set<MediaKind>, decision: (Set<MediaKind>) -> Unit) {
        val h = hostOf(origin) ?: ""
        val cache = mediaChoices.getOrPut(origin) { HashMap() }
        for (k in kinds) {
            val key = if (k == MediaKind.CAMERA) SiteStore.CAMERA else SiteStore.MIC
            when (sites.perm(h, key, Perm.ASK, tab.isPrivate)) { Perm.ALLOW -> cache[k] = true; Perm.BLOCK -> cache[k] = false; Perm.ASK -> {} }
        }
        val undecided = kinds.filter { it !in cache }
        if (undecided.isEmpty()) { finishMedia(kinds.filter { cache[it] == true }.toSet(), decision); return }
        val what = undecided.joinToString(" and ") { if (it == MediaKind.CAMERA) "camera" else "microphone" }
        var answered = false
        fun answer(allow: Boolean) {
            if (answered) return
            answered = true
            undecided.forEach { cache[it] = allow }
            finishMedia(kinds.filter { cache[it] == true }.toSet(), decision)
        }
        AlertDialog.Builder(context)
            .setTitle("Use your $what?")
            .setMessage("$origin wants to use your $what. Your choice is remembered for this site until you close the browser.")
            .setNegativeButton("Block") { _, _ -> answer(false) }
            .setPositiveButton("Allow") { _, _ -> answer(true) }
            .setOnCancelListener { answer(false) }
            .show()
    }

    /** Keeps only the kinds Android itself lets us use, asking the system once if needed (the user answers that dialog). */
    private fun finishMedia(wanted: Set<MediaKind>, decision: (Set<MediaKind>) -> Unit) {
        fun perm(k: MediaKind) = if (k == MediaKind.CAMERA) Manifest.permission.CAMERA else Manifest.permission.RECORD_AUDIO
        val missing = wanted.filter { !host.hasPermission(perm(it)) }
        if (missing.isEmpty()) { decision(wanted); return }
        host.requestPermissions(missing.map { perm(it) }.toTypedArray()) {
            decision(wanted.filter { host.hasPermission(perm(it)) }.toSet())
        }
    }

    override fun onDownloadRequested(tab: EngineTab, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?, contentLength: Long) {
        if (!UrlPolicy.isNavigable(url)) { toast("This download type is not supported"); return }
        val name = URLUtil.guessFileName(url, contentDisposition, mimeType).replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").trimStart('.').take(120).ifBlank { "download" }
        val size = if (contentLength > 0) " (${contentLength / 1024} KB)" else ""
        AlertDialog.Builder(context)
            .setTitle("Download file?")
            .setMessage("$name$size\nfrom ${Uri.parse(url).host.orEmpty()}")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Download") { _, _ ->
                try {
                    val req = DownloadManager.Request(Uri.parse(url)).setTitle(name).setMimeType(mimeType)
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                    userAgent?.let { req.addRequestHeader("User-Agent", it) }
                    engine.cookiesFor(url, tab.profile)?.let { req.addRequestHeader("Cookie", it) }
                    val id = (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
                    if (!tab.isPrivate) store.addDownload(id, name, url)
                    toast("Downloading $name")
                } catch (e: Exception) { toast("Could not start the download") }
            }.show()
    }

    override fun onFileChooser(tab: EngineTab, acceptTypes: List<String>, multiple: Boolean, result: (List<String>?) -> Unit) =
        host.pickFiles(acceptTypes, multiple, result)

    override fun onShowCustomView(tab: EngineTab, view: View, onHidden: () -> Unit) {
        customView?.let { customHost.removeView(it) }
        customView = view
        customHost.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        customHost.isVisible = true
        tabScroll.isVisible = false; toolbarView.isVisible = false; progressBar.isVisible = false; findBar.isVisible = false
        host.setFullscreen(true)
        fullscreenDone = onHidden
    }

    override fun onHideCustomView(tab: EngineTab) = leaveFullscreen(callEngine = false)

    private var fullscreenDone: (() -> Unit)? = null

    private fun leaveFullscreen(callEngine: Boolean) {
        customView?.let { customHost.removeView(it) }
        customView = null
        customHost.isVisible = false
        tabScroll.isVisible = true; toolbarView.isVisible = true
        host.setFullscreen(false)
        refreshToolbar()
        val done = fullscreenDone; fullscreenDone = null
        if (callEngine) done?.invoke()
    }

    override fun onGeolocationRequest(tab: EngineTab, origin: String, decision: (Boolean) -> Unit) {
        val h = hostOf(origin) ?: return decision(false)
        fun grant() {
            // Precise (GPS / fused) needs the fine permission. Ask for both so Android offers its Precise toggle; the user answers that dialog.
            val fine = Manifest.permission.ACCESS_FINE_LOCATION; val coarse = Manifest.permission.ACCESS_COARSE_LOCATION
            if (host.hasPermission(fine)) { decision(true); return }
            host.requestPermissions(arrayOf(coarse, fine)) {
                val ok = host.hasPermission(fine) || host.hasPermission(coarse)
                if (ok && !host.hasPermission(fine)) toast("Approximate location only. Choose Precise in Android's prompt for GPS accuracy.")
                decision(ok)
            }
        }
        when (sites.perm(h, SiteStore.LOCATION, Perm.BLOCK, tab.isPrivate)) {
            Perm.BLOCK -> decision(false)
            Perm.ALLOW -> grant()
            Perm.ASK -> {
                var answered = false
                AlertDialog.Builder(context).setTitle("Share your location?")
                    .setMessage("$origin wants to know where you are.")
                    .setNegativeButton("Block") { _, _ -> if (!answered) { answered = true; decision(false) } }
                    .setPositiveButton("Allow once") { _, _ -> if (!answered) { answered = true; grant() } }
                    .setOnCancelListener { if (!answered) { answered = true; decision(false) } }.show()
            }
        }
    }

    override fun onPopupBlocked(tab: EngineTab) { toast("Popup blocked. Allow popups for this site in Site settings.") }

    // ---- shields and site panels ----

    private fun hostOf(url: String): String? = ShieldsRequestFilter.hostOf(url)

    private val reloadAfterShields = Runnable { current?.reload() }

    private fun showShieldsDialog() {
        val tab = current ?: return
        val h = hostOf(tab.url)
        if (h == null) { toast("Shields apply to websites"); return }
        val priv = tab.isPrivate
        ShieldsCard.show(context, kit,
            ShieldsState(h, shields.blockedCount(tab.id), shields.blockedToday(), shields.strippedTotal(), shields.sites.modeFor(h),
                sites.desktop(h, priv) ?: desktopMode, sites.perm(h, SiteStore.POPUPS, Perm.BLOCK, priv) == Perm.ALLOW),
            onMode = { m ->
                shields.sites.setMode(h, m); tab.setThirdPartyCookies(m != ShieldsMode.STRICT); refreshToolbar()
                ui.removeCallbacks(reloadAfterShields); ui.postDelayed(reloadAfterShields, 600) // one reload, after the last tap
            },
            onDesktop = { v -> sites.setDesktop(h, v, priv); applySiteSettings(tab, tab.url); refreshToolbar() },
            onPopups = { v -> sites.setPerm(h, SiteStore.POPUPS, if (v) Perm.ALLOW else Perm.BLOCK, priv); tab.setPopupsAllowed(v) },
            onSettings = { openSettings(SettingsPage.Section.PRIVACY) },
            onSiteSettings = { showSitePanel() })
    }

    private fun showSitePanel() {
        val tab = current ?: return
        val h = hostOf(tab.url)
        if (h == null) { toast("Site settings apply to websites"); return }
        val priv = tab.isPrivate
        val form = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(22), dp(8), dp(22), 0) }
        form.addView(TextView(context).apply {
            text = (if (UrlPolicy.isSecure(tab.url)) "Secure connection (HTTPS)\n" else "Not secure\n") + h + if (priv) "\nPrivate tab: choices here are forgotten when it closes." else ""
            textSize = 13f; setPadding(0, 0, 0, dp(8)); setTextColor(Color.parseColor("#FF1F2430"))
        })
        fun row(label: String, options: List<String>, selected: Int, onPick: (Int) -> Unit) {
            val line = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            line.addView(TextView(context).apply { text = label; textSize = 14f }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            line.addView(Spinner(context).apply {
                adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, options); setSelection(selected, false)
                onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { if (pos != selected) onPick(pos) }
                    override fun onNothingSelected(p: AdapterView<*>?) {}
                }
            })
            form.addView(line)
        }
        val permNames = Perm.values().map { it.label }
        fun permRow(label: String, key: String, def: Perm, after: () -> Unit = {}) =
            row(label, permNames, sites.perm(h, key, def, priv).ordinal) { sites.setPerm(h, key, Perm.values()[it], priv); after() }
        permRow("Camera", SiteStore.CAMERA, Perm.ASK) { mediaChoices.keys.filter { hostOf(it) == h }.forEach { mediaChoices.remove(it) } }
        permRow("Microphone", SiteStore.MIC, Perm.ASK) { mediaChoices.keys.filter { hostOf(it) == h }.forEach { mediaChoices.remove(it) } }
        permRow("Location", SiteStore.LOCATION, Perm.BLOCK)
        permRow("Popups", SiteStore.POPUPS, Perm.BLOCK) { tab.setPopupsAllowed(sites.perm(h, SiteStore.POPUPS, Perm.BLOCK, priv) == Perm.ALLOW) }
        val d = sites.desktop(h, priv)
        row("Desktop site", listOf("Default (${if (desktopMode) "on" else "off"})", "On", "Off"), when (d) { null -> 0; true -> 1; false -> 2 }) {
            sites.setDesktop(h, when (it) { 1 -> true; 2 -> false; else -> null }, priv)
            val want = sites.desktop(h, priv) ?: desktopMode
            if (want != tab.desktopMode) { tab.setDesktopMode(want); tab.reload() }
            refreshToolbar()
        }
        row("Shields", ShieldsMode.values().map { it.label }, shields.sites.modeFor(h).ordinal) {
            shields.sites.setMode(h, ShieldsMode.values()[it]); tab.setThirdPartyCookies(ShieldsMode.values()[it] != ShieldsMode.STRICT); tab.reload(); refreshToolbar()
        }
        AlertDialog.Builder(context).setTitle("Site settings").setView(form).setPositiveButton("Done", null).show()
    }

    // ---- ScreenShareController.Presenter ----

    private var consentDialog: AlertDialog? = null

    override fun dismissConsent() { consentDialog?.let { consentDialog = null; if (it.isShowing) it.dismiss() } }

    override fun askConsent(origin: String, decision: (Boolean) -> Unit) {
        dismissConsent()
        var answered = false
        fun answer(v: Boolean) { if (!answered) { answered = true; decision(v) } }
        val dialog = AlertDialog.Builder(context)
            .setTitle("Share your screen?")
            .setMessage("$origin wants to show your whole screen to the meeting, through MackDex. Everything visible, including notifications, can be seen until you stop sharing.")
            .setNegativeButton("Not now") { _, _ -> answer(false) }
            .setPositiveButton("Share screen", null) // wired below so early taps can be ignored
            .setOnCancelListener { answer(false) }
            .setOnDismissListener { consentDialog = null; answer(false) }
            .create()
        dialog.setCanceledOnTouchOutside(false) // a stray tap must not decide for the user
        dialog.setOnShowListener {
            val shownAt = android.os.SystemClock.uptimeMillis()
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus()   // default focus on "Not now"
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val age = android.os.SystemClock.uptimeMillis() - shownAt
                if (age < CONSENT_GUARD_MS) { android.util.Log.i("MackDexShare", "consent tap ignored by guard at ${age} ms"); return@setOnClickListener } // ignore taps that were meant for the page
                android.util.Log.i("MackDexShare", "consent tap accepted at ${age} ms")
                answer(true); dialog.dismiss()
            }
        }
        consentDialog = dialog
        dialog.show()
    }

    override fun showBanner(origin: String) {
        bannerText.text = "Sharing your screen with ${Uri.parse(origin).host ?: origin}"
        banner.isVisible = true
    }

    override fun hideBanner() { banner.isVisible = false }
    override fun notify(message: String) { Toast.makeText(context, message, Toast.LENGTH_LONG).show() }

    // ---- responsive layout ----

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w, h, oldw, oldh); post { applyLayout() } }
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) { super.onConfigurationChanged(newConfig); post { applyLayout() } }

    private val inputListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) { post { applyLayout() } }
        override fun onInputDeviceRemoved(deviceId: Int) { post { applyLayout() } }
        override fun onInputDeviceChanged(deviceId: Int) { post { applyLayout() } }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); (context.getSystemService(Context.INPUT_SERVICE) as InputManager).registerInputDeviceListener(inputListener, ui) }
    override fun onDetachedFromWindow() { (context.getSystemService(Context.INPUT_SERVICE) as InputManager).unregisterInputDeviceListener(inputListener); super.onDetachedFromWindow() }

    /** Tells the view how it was started: from MackDex (pins desktop chrome) and the optional MackDex layout name. */
    fun setLaunchContext(fromMackDex: Boolean, layoutKey: String?) {
        this.fromMackDex = fromMackDex
        mackdexStyle = LayoutStyle.parse(layoutKey)
        post { applyLayout() }
    }

    /** Frees the WebView of every background tab (called on low memory). They wake when selected. */
    fun sleepBackgroundTabs(): Int {
        var n = 0
        val sharing = shareController.sharingTab
        for (t in tabs) if (t !== current && t !== splitTab && t !== sharing && !t.isSleeping) { t.sleep(); n++ }
        if (n > 0) { Log.i(TAG, "slept $n background tabs"); refreshStrip() }
        return n
    }

    private fun applyLayout() {
        if (width == 0 || height == 0) return
        val st = LayoutResolver.resolve(this, fromMackDex, modeChoice)
        layout = st
        val effective = if (styleChoice != LayoutStyle.AUTO) styleChoice else mackdexStyle
        style = ChromeStyle.of(effective)
        if (effective != kitStyle) {
            kitStyle = effective; kit = Kit(context, style)
            settings.restyle(kit); coordTool.restyle(kit); coordDot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(kit.accent) }; devTools.restyle(kit); deviceMode.restyle(kit); onboarding.restyle(kit); taskManager.restyle(kit); buildPanelChrome(); if (panel.isVisible) renderPanel()
        }
        if (st.mode != appliedMode) { appliedMode = st.mode; arrangeChrome(st.mode) }
        if (splitTab != null && !st.canSplit) splitTab = null
        budgetToolbar(st)
        applyStyleViews()
        val vw = vtabWidthPx(st)
        (vtabScroll.layoutParams as LinearLayout.LayoutParams).width = vw
        vtabScroll.isVisible = vw > 0 && !chromeFs
        tabScroll.isVisible = st.mode == ChromeMode.DESKTOP && !verticalTabs && !chromeFs
        (panel.layoutParams as FrameLayout.LayoutParams).width = if (st.widthDp < 360f * 1.5f) FrameLayout.LayoutParams.MATCH_PARENT else dp(360)
        bodyRow.requestLayout(); panel.requestLayout()
        refreshStrip(); layoutPanes(); refreshToolbar()
        if (panel.isVisible && panelMode == PanelMode.LAYOUT) renderPanel()
    }

    private fun arrangeChrome(mode: ChromeMode) {
        removeAllViews()
        val mp = LayoutParams.MATCH_PARENT
        if (mode == ChromeMode.DESKTOP) {
            addView(tabScroll, LayoutParams(mp, dp(40)))
            addView(toolbar, LayoutParams(mp, dp(52)))
            addView(progressBar, LayoutParams(mp, dp(3)).apply { topMargin = -dp(2) })
            addView(findBar, LayoutParams(mp, dp(44)))
            addView(banner, LayoutParams(mp, dp(44)))
            addView(bodyRow, LayoutParams(mp, 0, 1f))
        } else {
            addView(findBar, LayoutParams(mp, dp(44)))
            addView(banner, LayoutParams(mp, dp(44)))
            addView(bodyRow, LayoutParams(mp, 0, 1f))
            addView(progressBar, LayoutParams(mp, dp(3)))
            addView(toolbar, LayoutParams(mp, dp(52)))
        }
    }

    /** Fits toolbar buttons into the measured width, most important first; what does not fit moves to the overflow menu. */
    private fun budgetToolbar(st: LayoutState) {
        val total = (toolbar.width.takeIf { it > 0 } ?: (width - paddingLeft - paddingRight))
        fun lpw(v: View) = ((v.layoutParams?.width ?: dp(40)).takeIf { it > 0 } ?: dp(40))
        val omniMin = (omnibox.paint.measureText("https://www.example.com/path") + lpw(security)).toInt() + dp(12)
        val avail = total - toolbar.paddingLeft - toolbar.paddingRight - lpw(menu) - omniMin
        val wanted = slots.filter { it.wanted() }
        val fit = ToolbarBudget.fit(avail, wanted.map { lpw(it.view) })
        hiddenSlots.clear()
        for (sl in slots) if (!sl.wanted()) sl.view.isVisible = false
        wanted.forEachIndexed { i, sl -> sl.view.isVisible = fit[i]; if (!fit[i]) hiddenSlots += sl.id }
    }

    private fun applyStyleViews() {
        applyOmniBackground()
        toolbar.background = style.toolbar(toolbar, hairlineOnTop = appliedMode == ChromeMode.TOUCH)
        toolbar.elevation = dp(style.elevationDp.toInt()).toFloat()
        progressBar.isVisible = false // progress is drawn along the omnibox edge
        shieldBadge.background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(style.accent) }
        shieldBadge.setPadding(dp(4), dp(1), dp(4), dp(1))
        applyStripColour(current?.isPrivate == true)
    }

    private fun applyOmniBackground() {
        val b = style.omniBackground(omniWrap, omniFocused)
        omniBg = b; omniWrap.background = b.drawable
        b.setProgress(current?.progress ?: 0)
    }

    private fun applyStripColour(priv: Boolean) {
        val c = if (priv) style.privateStripBg else style.stripBg
        setBackgroundColor(c); tabScroll.setBackgroundColor(c); vtabScroll.setBackgroundColor(c)
    }

    // ---- panes (split view), sleeping tabs, tab switcher ----

    private fun ensureAwake(tab: EngineTab) {
        if (!tab.isSleeping) return
        val blank = tab.url == UrlPolicy.BLANK
        tab.wake()
        tab.view.visibility = GONE
        pages.addView(tab.view)
        if (blank) tab.loadHomePage(homeHtml)
    }

    /** Insets the page area for a docked DevTools panel and applies the device-mode viewport (scaled to fit). */
    private fun applyPagesFrame() {
        val lp = pages.layoutParams as? FrameLayout.LayoutParams ?: return
        val bodyV = pages.parent as? View ?: return
        val bw = bodyV.width; val bh = bodyV.height
        if (bw <= 0 || bh <= 0) return
        val rightInset = if (devTools.isOpen && dockSide == 1) dockInset else 0
        val bottomInset = if (devTools.isOpen && dockSide == 0) dockInset else 0
        val topInset = if (deviceMode.isOn) dp(46) else 0
        val availW = bw - rightInset; val availH = bh - bottomInset - topInset
        if (deviceMode.isOn) {
            val w = dp(deviceMode.effW); val h = dp(deviceMode.effH)
            val sc = minOf(1f, availW.toFloat() / w, availH.toFloat() / h)
            lp.width = w; lp.height = h; lp.gravity = Gravity.TOP or Gravity.START
            lp.leftMargin = ((availW - w * sc) / 2f - w * (1 - sc) / 2f).toInt(); lp.topMargin = topInset + ((availH - h * sc) / 2f - h * (1 - sc) / 2f).toInt(); lp.rightMargin = 0; lp.bottomMargin = 0
            pages.pivotX = w / 2f; pages.pivotY = h / 2f; pages.scaleX = sc; pages.scaleY = sc
            pages.elevation = dp(6).toFloat()
        } else {
            lp.width = FrameLayout.LayoutParams.MATCH_PARENT; lp.height = FrameLayout.LayoutParams.MATCH_PARENT; lp.gravity = Gravity.NO_GRAVITY
            lp.leftMargin = 0; lp.topMargin = 0; lp.rightMargin = rightInset; lp.bottomMargin = bottomInset
            pages.scaleX = 1f; pages.scaleY = 1f; pages.elevation = 0f
        }
        pages.layoutParams = lp
    }

    private fun layoutPanes() {
        val st = layout
        val split = splitTab?.takeIf { st?.canSplit == true && it !== current && !it.isSleeping }
        if (split == null && splitTab != null && st?.canSplit == true && splitTab === current) splitTab = null
        val pw = pages.width
        val grip = dp(10)
        val leftW = if (pw > 0) (pw * splitRatio).toInt() - grip / 2 else ViewGroup.LayoutParams.MATCH_PARENT
        val rightW = if (pw > 0) pw - (pw * splitRatio).toInt() - grip / 2 else ViewGroup.LayoutParams.MATCH_PARENT
        for (t in tabs) {
            if (t.isSleeping) continue
            val v = t.view
            val lp = (v.layoutParams as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            lp.height = FrameLayout.LayoutParams.MATCH_PARENT
            lp.leftMargin = 0
            when {
                t === current || t === split -> {
                    val right = if (t === current) currentOnRight else !currentOnRight
                    if (split == null) { lp.width = FrameLayout.LayoutParams.MATCH_PARENT; lp.gravity = Gravity.START }
                    else { lp.width = if (right) rightW else leftW; lp.gravity = Gravity.START; lp.leftMargin = if (right) leftW + grip else 0 }
                    v.visibility = VISIBLE
                }
                else -> v.visibility = GONE
            }
            v.layoutParams = lp
        }
        splitDivider.isVisible = split != null
        paneMarker.isVisible = split != null
        if (split != null) {
            val dlp = splitDivider.layoutParams as FrameLayout.LayoutParams
            dlp.width = grip; dlp.gravity = Gravity.START; dlp.leftMargin = leftW; splitDivider.layoutParams = dlp
            val mlp = paneMarker.layoutParams as FrameLayout.LayoutParams
            mlp.width = (if (currentOnRight) rightW else leftW) - dp(24); mlp.height = dp(2); mlp.gravity = Gravity.TOP or Gravity.START
            mlp.leftMargin = (if (currentOnRight) leftW + grip else 0) + dp(12); mlp.topMargin = dp(1)
            paneMarker.background = GradientDrawable().apply { cornerRadius = dp(1).toFloat(); setColor(style.accent) }
            paneMarker.layoutParams = mlp
            splitDivider.bringToFront(); paneMarker.bringToFront()
        }
    }

    private fun onPaneTouch(x: Float) {
        val sp = splitTab ?: return
        if (layout?.canSplit != true) return
        val right = x > pages.width * splitRatio
        if (right != currentOnRight) {
            val old = current
            current = sp; splitTab = old; currentOnRight = right
            sp.onResume()
            refreshStrip(); refreshToolbar(force = true); layoutPanes()
        }
    }

    private fun toggleSplit() {
        if (splitTab != null) { splitTab = null; layoutPanes(); refreshStrip(); return }
        if (layout?.canSplit != true) { toast("Not enough room for two pages side by side"); return }
        val other = tabs.firstOrNull { it !== current } ?: openTab(null, select = false) ?: return
        ensureAwake(other)
        splitTab = other; currentOnRight = false
        other.onResume()
        layoutPanes(); refreshStrip()
    }

    private fun vtabWidthPx(st: LayoutState): Int =
        if (!(verticalTabs && st.mode == ChromeMode.DESKTOP)) 0
        else if (vtabCollapsed) dp(60) else ((st.widthDp * 0.18f).coerceIn(160f, 260f) * resources.displayMetrics.density).toInt()

    private fun toggleVtabCollapse() {
        val st = layout ?: return
        val from = vtabScroll.width
        vtabCollapsed = !vtabCollapsed
        prefs.edit { putBoolean(PREF_VTAB_COLLAPSED, vtabCollapsed) }
        val to = vtabWidthPx(st)
        refreshStrip()
        ValueAnimator.ofInt(from, to).apply {
            duration = 180
            addUpdateListener { a -> (vtabScroll.layoutParams as LinearLayout.LayoutParams).width = a.animatedValue as Int; vtabScroll.requestLayout() }
            start()
        }
    }

    private fun toggleSwitcher() {
        if (switcher.isVisible) { switcher.isVisible = false; return }
        panel.isVisible = false
        val c = current
        val show = { switcher.isVisible = true; renderSwitcher() }
        if (c != null) captureThumb(c, show) else show()
    }

    private fun renderSwitcher() {
        switcherBody.removeAllViews()
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        fun chip(label: String, onClick: () -> Unit) = Button(context).apply {
            text = label; isAllCaps = false; textSize = 13f; setOnClickListener { onClick() }
        }
        bar.addView(chip("+ New tab") { openTab(null) }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(40)).apply { marginEnd = dp(6) })
        bar.addView(chip("+ Private") { openTab(null, private = true) }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(40)).apply { marginEnd = dp(6) })
        bar.addView(groupChip(), LayoutParams(LayoutParams.WRAP_CONTENT, dp(40)))
        bar.addView(View(context), LayoutParams(0, 1, 1f))
        bar.addView(chip("Done") { switcher.isVisible = false }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(40)))
        switcherBody.addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val cols = (width / dp(170)).coerceIn(2, 6)
        val cardW = (width - paddingLeft - paddingRight - dp(20) - dp(8) * cols) / cols
        val grid = GridLayout(context).apply { columnCount = cols }
        for (tab in visibleTabs()) {
            val sel = tab === current
            val dark = tab.isPrivate
            val card = LinearLayout(context).apply {
                orientation = VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(8))
                background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(if (dark) Color.parseColor("#FF2B2F3E") else Color.WHITE); setStroke(if (sel) dp(2) else 1, if (sel) style.accent else Color.parseColor("#FFDDE1EA")) }
                elevation = dp(if (sel) 3 else 1).toFloat()
                setOnClickListener { select(tab) }
            }
            val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(faviconView(tab, 18), LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
            top.addView(TextView(context).apply {
                text = tabLabel(tab); maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textSize = 13f; setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(if (dark) Color.WHITE else Color.parseColor("#FF1F2430"))
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            tabGroup[tab.id]?.let { g -> top.addView(View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor(GROUP_COLORS[g] ?: "#FF444B5E")) } }, LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(4) }) }
            top.addView(ImageButton(context).apply {
                setImageResource(R.drawable.ic_close); background = pressFeedback(); contentDescription = "Close tab"; setPadding(dp(7), dp(7), dp(7), dp(7))
                if (dark) setColorFilter(Color.WHITE)
                setOnClickListener { closeTab(tab); if (switcher.isVisible) renderSwitcher() }
            }, LayoutParams(dp(30), dp(30)))
            card.addView(top, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            val thumb = thumbFor(tab)
            val tv = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                if (thumb != null) setImageBitmap(thumb)
                else setImageDrawable(GradientDrawable().apply { setColor(if (dark) Color.parseColor("#FF3A3F52") else Color.parseColor("#FFF1F3F8")) })
                outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(9).toFloat()) } }
                clipToOutline = true
                if (tab.isSleeping && thumb != null) alpha = .55f
            }
            val holder = FrameLayout(context)
            holder.addView(tv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            if (thumb == null || tab.isSleeping) holder.addView(TextView(context).apply {
                text = if (tab.isSleeping) "\uD83D\uDCA4 Sleeping" else (hostOf(tab.url) ?: "New tab"); gravity = Gravity.CENTER; textSize = 12f
                setTextColor(Color.parseColor(if (dark) "#FFC8CCDA" else "#FF8A91A3"))
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            card.addView(holder, LayoutParams(LayoutParams.MATCH_PARENT, (cardW * 0.62f).toInt()).apply { topMargin = dp(8) })
            card.addView(TextView(context).apply {
                text = hostOf(tab.url) ?: "New tab"; textSize = 11f; maxLines = 1; setTextColor(Color.parseColor(if (dark) "#FFC8CCDA" else "#FF8A91A3")); setPadding(dp(2), dp(6), 0, 0)
            })
            grid.addView(card, GridLayout.LayoutParams().apply { width = cardW; height = ViewGroup.LayoutParams.WRAP_CONTENT; setMargins(dp(4), dp(8), dp(4), dp(4)) })
        }
        switcherBody.addView(grid)
    }

    // ---- sidebar pages ----

    private fun renderMeetings() {
        val join = kit.card(12)
        join.addView(kit.text("Join a meeting", 14f, kit.ink, true).apply { setPadding(0, 0, 0, dp(8)) })
        val input = EditText(context).apply { hint = "Paste a meeting link"; setSingleLine(); textSize = 14f; inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI
            background = kit.shape(Color.parseColor("#FFEEF1F6"), kit.radius); setPadding(dp(12), 0, dp(12), 0); imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI }
        join.addView(input, LayoutParams(LayoutParams.MATCH_PARENT, dp(42)))
        val go = { val u = UrlPolicy.resolveInput(input.text.toString())
            if (UrlPolicy.isNavigable(u) && u != UrlPolicy.BLANK) { openTab(u); panel.isVisible = false } else toast("Not a valid link") }
        join.addView(kit.smallButton("Join", primary = true) { go() }, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(8) })
        val helper = FrameClient.isMackDexTrusted(context)
        join.addView(kit.text(if (helper) "Screen sharing is ready through MackDex. Pages always ask first." else "Screen sharing needs MackDex installed and trusted.", 12f, kit.mute).apply { setPadding(0, dp(8), 0, 0) })
        panelBody.addView(join, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) })
        panelBody.addView(kit.section("Open a service"))
        val services = listOf("Google Meet" to "https://meet.google.com/", "Microsoft Teams" to "https://teams.microsoft.com/", "Zoom" to "https://zoom.us/join",
            "Webex" to "https://www.webex.com/", "Jitsi Meet" to "https://meet.jit.si/", "Zoho Meeting" to "https://meeting.zoho.in/")
        listCard(services) { (n, u) -> kit.row(kit.letterBadge(n, 30), n, hostOf(u), iconButton("external", "Open $n", 32) { openTab(u); panel.isVisible = false }) { openTab(u); panel.isVisible = false } }
    }

    /** The live layout readout, shown in Settings under Appearance and layout. */
    private fun layoutReadout(): String {
        val st = layout ?: return "No layout yet"
        return "window  %.0f x %.0f dp  aspect %.2f  %s\nmulti-window %s  external display %s\npointer %s  keyboard %s  from MackDex %s\nchrome %s  style %s  split %s\ntoolbar overflow: %s".format(
            st.widthDp, st.heightDp, st.aspect, if (st.isPortrait) "portrait" else "landscape", st.multiWindow, st.externalDisplay,
            st.hasPointer, st.hasKeyboard, st.fromMackDex, st.mode, (if (styleChoice != LayoutStyle.AUTO) styleChoice else mackdexStyle).let { if (it == LayoutStyle.AUTO) "WIN11" else it.name },
            if (st.canSplit) "possible" else "no room", if (hiddenSlots.isEmpty()) "none" else hiddenSlots.joinToString())
    }

    private fun readerMode() {
        current?.runScript(READER_JS)
    }

    // ---- touch gestures (touch chrome only): pull to refresh, swipe the bar to switch tabs ----

    private var downX = 0f
    private var downY = 0f
    private var pullEligible = false
    private var pullReady = false
    private var swipeOnBar = false

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (appliedMode == ChromeMode.TOUCH) touchGestures(ev)
        return super.dispatchTouchEvent(ev)
    }

    private fun touchGestures(ev: MotionEvent) {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        fun inside(v: View): Boolean { val l = IntArray(2); v.getLocationOnScreen(l); return ev.rawX >= l[0] && ev.rawX <= l[0] + v.width && ev.rawY >= l[1] && ev.rawY <= l[1] + v.height }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX; downY = ev.rawY
                swipeOnBar = inside(toolbar) && !inside(omniWrap)
                pullEligible = inside(pages) && !panel.isVisible && !switcher.isVisible && customView == null && current?.view?.canScrollVertically(-1) == false
                pullReady = false
            }
            MotionEvent.ACTION_MOVE -> if (pullEligible) {
                val dy = ev.rawY - downY; val dx = abs(ev.rawX - downX)
                if (dy > slop * 3 && dy > dx * 2) {
                    pullReady = dy > pages.height / 6f
                    pullHint.text = if (pullReady) "Release to refresh" else "Pull to refresh"; pullHint.isVisible = true
                } else if (dy <= 0) { pullHint.isVisible = false; pullReady = false }
            }
            MotionEvent.ACTION_UP -> {
                pullHint.isVisible = false
                if (pullEligible && pullReady) current?.reload()
                if (swipeOnBar) { val dx = ev.rawX - downX; val dy = ev.rawY - downY; if (abs(dx) > slop * 8 && abs(dx) > abs(dy) * 2) cycleTab(if (dx < 0) 1 else -1) }
                pullEligible = false; swipeOnBar = false; pullReady = false
            }
            MotionEvent.ACTION_CANCEL -> { pullHint.isVisible = false; pullEligible = false; swipeOnBar = false; pullReady = false }
        }
    }

    // ---- helpers ----

    private fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    private fun toolButton(icon: Int, description: String, onClick: (View) -> Unit) = ImageButton(context).apply {
        setImageResource(icon); contentDescription = description; background = pressFeedback()
        setPadding(dp(8), dp(8), dp(8), dp(8)); scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = LayoutParams(dp(40), dp(40))
        isFocusable = true
        setOnClickListener(onClick)
    }

    /** Round ripple for touch, hover and keyboard focus. */
    private fun pressFeedback(): android.graphics.drawable.Drawable {
        val tv = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
        return context.getDrawable(tv.resourceId)!!.mutate()
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private class PagesLayout(context: Context) : FrameLayout(context) {
        var onPaneTouch: ((Float) -> Unit)? = null
        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean { if (ev.actionMasked == MotionEvent.ACTION_DOWN) onPaneTouch?.invoke(ev.x); return false }
    }

    companion object {
        const val MAX_TABS = 12
        private val SIDEBAR_PAGES = listOf(Triple("meet", "Meetings", PanelMode.MEETINGS), Triple("star", "Bookmarks", PanelMode.BOOKMARKS), Triple("history", "History", PanelMode.HISTORY), Triple("download", "Downloads", PanelMode.DOWNLOADS), Triple("code", "Scripts", PanelMode.SCRIPTS))
        private const val TAG = "MackDexUI"
        private val READER_JS = """(function(){if(window.__mdxReader){location.reload();return}
var a=document.querySelector('article')||document.querySelector('main')||document.querySelector('[role=main]');
if(!a){var best=null,bl=0;document.querySelectorAll('div,section').forEach(function(e){var t=0;e.querySelectorAll(':scope>p').forEach(function(p){t+=p.textContent.length});if(t>bl){bl=t;best=e}});a=best}
if(!a)return;
var h=document.querySelector('h1');var title=h?h.textContent:document.title;var out='';
a.querySelectorAll('p,h2,h3,li,blockquote,img').forEach(function(n){var tg=n.tagName.toLowerCase();if(tg==='img'){if(n.src)out+='<img src="'+n.src.replace(/"/g,'')+'">'}else{var t=n.textContent.trim();if(t)out+='<'+tg+'>'+t.replace(/</g,'&lt;')+'</'+tg+'>'}});
document.body.innerHTML='<div id=mdxr><h1></h1>'+out+'</div>';document.querySelector('#mdxr h1').textContent=title;
var st=document.createElement('style');st.textContent='body{background:#faf7f0;color:#222;margin:0}#mdxr{max-width:42em;margin:0 auto;padding:24px;font:19px/1.6 Georgia,serif}#mdxr img{max-width:100%}';document.head.appendChild(st);window.__mdxReader=1})()"""
        private const val HOME_BRIDGE = "mackdexHome"
        private const val CONSENT_GUARD_MS = 700L
        private val ZOOM_STEPS = listOf(50, 75, 90, 100, 110, 125, 150, 175, 200)
        private const val PREF_DESKTOP = "desktop_mode"
        private const val PREF_ZOOM = "zoom"
        private const val PREF_SESSION = "session_urls"
        private const val PREF_INDEX = "session_index"
        private const val PREF_GROUPS = "session_groups"
        private const val PREF_ONBOARDED = "onboarded_v1"
        private const val PREF_TGROUPS = "tab_groups"
        private const val PREF_TGROUP_OF = "session_tab_group"
        private const val PREF_MODE = "layout_mode"
        private const val PREF_STYLE = "layout_style"
        private const val PREF_VTABS = "vertical_tabs"
        private const val PREF_VTAB_COLLAPSED = "vertical_tabs_collapsed"
        val GROUPS = listOf("Work", "Meetings", "Personal")
        private val GROUP_COLORS = mapOf("Work" to "#FF2F6BFF", "Meetings" to "#FF1E9E6A", "Personal" to "#FFE08A00")

        /** The page bridges the engine must be created with: screen sharing and the Meetings home page. */
        fun bridges(): List<PageBridge> = listOf(
            ScreenShareController.pageBridge(),
            PageBridge(HOME_BRIDGE, setOf("https://browser.mackdex.invalid")) { it == "https://browser.mackdex.invalid" },
        )
    }
}
