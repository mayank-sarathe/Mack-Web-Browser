package io.github.mackweb.browser.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.NewTabBackground
import io.github.mackweb.browser.engine.NewTabPrefs
import io.github.mackweb.browser.engine.Palettes
import io.github.mackweb.browser.engine.Shortcut
import io.github.mackweb.browser.engine.StartLayout
import io.github.mackweb.browser.engine.TodoImport
import io.github.mackweb.browser.engine.TodoList
import io.github.mackweb.browser.engine.WallpaperTone
import io.github.mackweb.browser.engine.UrlPolicy
import io.github.mackweb.browser.shields.ShieldsRequestFilter
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The tab layout over the Start Page bridge, so both Start Pages' Customize panels can show a "Tabs" row and change it.
 * It is the same [LayoutPrefs] store Settings, the menu and the tab bar's right-click menu write, and it applies at once.
 *
 * **Page to browser** (sent like `style:` and `abar:`, through the home bridge):
 * - `tabs:TOP` | `tabs:SIDE_START` | `tabs:SIDE_END`: where the tabs are. Start is the left edge, except in a right-to-left language.
 * - `tabmode:EXPANDED` | `tabmode:COMPACT` | `tabmode:AUTO_HIDE`: how the side panel behaves.
 * - `tabhover:on` | `tabhover:off`: a compact or hidden panel opens when the mouse pointer rests on it.
 * - `tabwidth:reset`: the panel's width goes back to 240 dp.
 * Names are matched whatever the case; anything else is ignored (the message is still answered with the unchanged state).
 *
 * **Browser to page**: the object `tabs` inside the `newtab` state message and inside the Material You `my` message:
 * ```
 * "tabs": {
 *   "position": "SIDE_START", "mode": "EXPANDED", "width": 240, "hover": true,   // the saved choice
 *   "available": true,            // false in the phone layout, where there is no tab bar: grey the row out
 *   "shown": { "position": "SIDE_START", "mode": "COMPACT", "width": 56 },        // what this window really shows
 *   "note": "Tabs compacted to keep the page wide.",                              // why shown differs from the choice, or null
 *   "labels": { "TOP": "Top strip", "SIDE_START": "Left", "SIDE_END": "Right" },  // already swapped for right-to-left
 *   "modes": { "EXPANDED": "Expanded", "COMPACT": "Compact", "AUTO_HIDE": "Auto-hide" }
 * }
 * ```
 * It is sent again whenever the choice or the window's answer to it changes, so a page never has to ask.
 */
object TabLayoutBridge {
    const val POSITION = "tabs:"
    const val MODE = "tabmode:"
    const val HOVER = "tabhover:"
    const val WIDTH_RESET = "tabwidth:reset"
    /** The key of the state object in the `newtab` and `my` messages. */
    const val STATE_KEY = "tabs"

    /** True when [message] is one of the tab layout messages (handled or not). */
    fun owns(message: String) = message.startsWith(POSITION) || message.startsWith(MODE) || message.startsWith(HOVER) || message == WIDTH_RESET

    /** Applies [message] to [prefs]. True when a saved value really changed. */
    fun apply(message: String, prefs: LayoutPrefs): Boolean {
        fun <T : Enum<T>> pick(all: List<T>, name: String) = all.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
        val before = listOf(prefs.tabLayout, prefs.tabPanelMode, prefs.tabPanelHoverOpen, prefs.tabPanelWidthDp)
        when {
            message.startsWith(POSITION) -> pick(io.github.mackweb.browser.engine.TabBarPosition.entries, message.removePrefix(POSITION))?.let { prefs.tabLayout = it }
            message.startsWith(MODE) -> pick(io.github.mackweb.browser.engine.TabPanelMode.entries, message.removePrefix(MODE))?.let { prefs.tabPanelMode = it }
            message.startsWith(HOVER) -> when (message.removePrefix(HOVER).trim().lowercase()) { "on" -> prefs.tabPanelHoverOpen = true; "off" -> prefs.tabPanelHoverOpen = false }
            message == WIDTH_RESET -> prefs.tabPanelWidthDp = io.github.mackweb.browser.engine.TabLayoutPolicy.DEFAULT_WIDTH_DP
        }
        return before != listOf(prefs.tabLayout, prefs.tabPanelMode, prefs.tabPanelHoverOpen, prefs.tabPanelWidthDp)
    }

    /** The `tabs` state object. [now] is what the window shows; null before the first layout pass (then the choice is reported as shown). */
    fun json(prefs: LayoutPrefs, now: io.github.mackweb.browser.engine.TabLayoutPolicy.Decision?, touch: Boolean, rtl: Boolean): JSONObject {
        val shown = JSONObject()
            .put("position", (now?.position ?: prefs.tabLayout).name).put("mode", (now?.mode ?: prefs.tabPanelMode).name)
            .put("width", now?.panelWidthDp ?: if (prefs.tabLayout.isSide) prefs.tabPanelWidthDp else 0)
        return JSONObject()
            .put("position", prefs.tabLayout.name).put("mode", prefs.tabPanelMode.name).put("width", prefs.tabPanelWidthDp).put("hover", prefs.tabPanelHoverOpen)
            .put("available", !touch).put("shown", shown).put("note", now?.reason?.message ?: JSONObject.NULL)
            .put("labels", JSONObject().also { o -> io.github.mackweb.browser.engine.TabBarPosition.entries.forEach { o.put(it.name, it.label(rtl)) } })
            .put("modes", JSONObject().also { o -> io.github.mackweb.browser.engine.TabPanelMode.entries.forEach { o.put(it.name, it.label) } })
    }
}

/**
 * To-Do over the Start Page bridge. The list is the profile's ([NewTabPrefs.todo]); the rules are [TodoList]'s. The page only draws the
 * state and sends a wish; every wish is checked here (a well-formed message, an id the list really has, text made plain and capped).
 *
 * Both Start Pages use it: Classic and Material You are two layouts of one list, so neither keeps a list of its own.
 *
 * **Page to browser**: `todo:add:<text>`, `todo:edit:<id>:<text>`, `todo:done:<id>:1|0`, `todo:pin:<id>:1|0`, `todo:del:<id>`,
 * `todo:addat:<deadline>|<text>` (a new task with a deadline), `todo:due:<id>:<deadline>` (nothing after the last colon removes it),
 * `todo:order:<id>,<id>,…`, `todo:clear` (the completed ones that are not pinned), `todo:undo` (the last delete or clear),
 * `todo:forget` (the Undo offer ran out) and, once per profile, `todo:import:<json>` (the tasks the Material You page used to keep
 * in its own storage: `{"items":[{"id":"t…","title":"…","done":false,"pinned":false}],"more":false}`, merged by [TodoImport]).
 *
 * **Browser to page**: the object `todo` inside the `newtab` state message, and by itself as `{"type":"todo","todo":{…}}` to every open
 * Start Page whenever the list changes, so a list open in two tabs never differs:
 * ```
 * "todo": { "available": true, "items": [ { "id": "t1766830000000", "text": "Renew the domain", "done": false, "pinned": false } ],
 *           "left": 1, "max": 100, "full": false, "undo": 0,    // undo: how many tasks Undo would put back (0: nothing to undo)
 *           "clearable": 0, "imported": true }                  // clearable: what Clear completed would take out; imported: the Material You move is finished
 * ```
 * An item with a deadline also has `"due": "2026-12-28"` or `"2026-12-28T17:00"` (local wall-clock; [TodoList.validDue]).
 * `pinned`, `due`, `clearable` and `imported` are additions: a page that does not know them loses nothing by ignoring them. The page that sent
 * `todo:import:` also gets `"imp": {"done", "added", "same", "empty", "cut", "left":[positions that did not fit]}` beside `todo` in its answer.
 * In a Guest session and in a private tab `available` is false, the list is empty, and every message is refused: nothing is read or kept.
 */
class TodoBridge(private val prefs: NewTabPrefs, private val reminders: () -> JSONObject? = { null }) {
    /** What the last delete or clear took out, per profile. Kept in memory only: Undo is an offer of the moment, not something stored. */
    private val undo = HashMap<String, TodoList.Removed>()

    /** [toast]: a message the user must see (the list is full). [changed]: the stored list or the Undo offer is different now. */
    data class Outcome(val changed: Boolean, val toast: String? = null, val imp: JSONObject? = null)

    fun owns(message: String) = message.startsWith(TodoList.PREFIX)

    fun handle(profile: String, allowed: Boolean, message: String, now: Long = System.currentTimeMillis()): Outcome {
        if (!allowed) return Outcome(false)
        if (message.startsWith(IMPORT)) return import(profile, message.removePrefix(IMPORT), now)
        val op = TodoList.parse(message) ?: return Outcome(false)
        val had = undo[profile]
        val r = TodoList.apply(prefs.todo(profile), op, now, had)
        if (r.changed) prefs.setTodo(profile, r.list)
        when {
            r.removed != null -> undo[profile] = r.removed!!
            op is TodoList.Undo || op is TodoList.Forget -> undo.remove(profile)
        }
        return Outcome(r.changed || had != undo[profile], r.message)
    }

    /**
     * The Material You page hands over the tasks it used to keep itself. Everything in the message is untrusted: the size is capped, the
     * shape is checked, ids are only reused when well-formed and free, and titles become plain text ([TodoImport]). The profile is marked
     * as moved only when the page says it sent everything and everything fitted; until then the page keeps what is left and asks again.
     * Once marked, a later message changes nothing (so a task deleted here can never come back from an old page copy).
     */
    private fun import(profile: String, payload: String, now: Long): Outcome {
        fun answer(done: Boolean, r: TodoImport.Result? = null) = JSONObject().put("done", done).put("added", r?.added ?: 0).put("same", r?.same ?: 0)
            .put("empty", r?.empty ?: 0).put("cut", r?.cut ?: 0).put("left", JSONArray(r?.left ?: emptyList<Int>()))
        if (prefs.todoImported(profile)) return Outcome(false, imp = answer(true))
        if (payload.length > IMPORT_MAX_CHARS) return Outcome(false)
        val j = try { JSONObject(payload) } catch (_: Exception) { return Outcome(false) }
        val arr = j.optJSONArray("items") ?: return Outcome(false)
        val legacy = (0 until minOf(arr.length(), TodoImport.MAX_BATCH)).map { i ->
            val o = arr.optJSONObject(i)
            TodoImport.Legacy((o?.opt("id") as? String)?.take(32), (o?.opt("title") as? String).orEmpty(), o?.opt("done") == true, o?.opt("pinned") == true)
        }
        val r = TodoImport.merge(prefs.todo(profile), legacy, now)
        if (r.changed) prefs.setTodo(profile, r.list)
        // more: the page has tasks it did not send (over the batch size). Positions past what was read count as left too.
        val more = j.opt("more") == true || arr.length() > TodoImport.MAX_BATCH
        val done = !more && r.left.isEmpty()
        if (done) prefs.setTodoImported(profile)
        return Outcome(r.changed || done, imp = answer(done, r))
    }

    fun json(profile: String, allowed: Boolean): JSONObject {
        val list = if (allowed) prefs.todo(profile) else emptyList()
        return JSONObject().put("available", allowed)
            .put("items", JSONArray().also { a -> list.forEach { a.put(JSONObject().put("id", it.id).put("text", it.text).put("done", it.done).put("pinned", it.pinned).putOpt("due", it.due)) } })
            .put("left", TodoList.left(list)).put("max", TodoList.MAX_ITEMS).put("full", list.size >= TodoList.MAX_ITEMS)
            .put("undo", if (allowed) undo[profile]?.items?.size ?: 0 else 0)
            .put("clearable", TodoList.clearable(list)).put("imported", allowed && prefs.todoImported(profile))
            .putOpt("rem", if (allowed) reminders() else null)
    }

    companion object {
        const val STATE_KEY = "todo"
        const val IMPORT = "todo:import:"
        /** Deadline reminders: the switch in the panel, the button shown when Android blocks them, and the page saying it opened the panel. */
        const val REMIND = "todo:remind:"
        const val REMIND_FIX = "todo:remindfix"
        const val REMIND_EXACT = "todo:remindexact"
        const val OPENED = "todo:opened"
        /** The largest import message read: [TodoImport.MAX_BATCH] titles of [TodoImport.MAX_RAW] characters, with room for the JSON around them. */
        const val IMPORT_MAX_CHARS = 400_000
    }
}

/**
 * The Customize drawer's native half: colour theme, New Tab backdrop (a gradient, or a picture the user picked, copied into app storage
 * for this profile) and the shortcuts grid. The start page asks through its bridge; this class answers and keeps everything per profile.
 */
class NewTabController(
    private val context: Context, private val theme: ChromeTheme, private val palettes: ThemePaletteStore, private val host: BrowserHost,
    private val activeProfile: () -> String, private val signals: UiSignals, private val favicons: FaviconStore,
    private val layout: LayoutPrefs,
    private val stats: io.github.mackweb.browser.engine.PrivacyStatsStore,
    private val history: io.github.mackweb.browser.engine.ShieldsHistory,
) : MyPage {
    /** True while the phone (Touch) chrome is applied: the page then lays itself out for a phone and shows Customize as a bottom sheet. */
    var touchChrome: () -> Boolean = { false }
    /** [LayoutState.bigScreen] of the window now. Set by the chrome. */
    var bigScreen: () -> Boolean = { false }
    /** False while the global Shields mode is Off, so the start page can say Paused instead of Protected. */
    var protectionOn: () -> Boolean = { true }
    /** What the window shows of the saved tab layout ([TabBarHost.decision]); set by the composition root. */
    var tabLayoutNow: () -> io.github.mackweb.browser.engine.TabLayoutPolicy.Decision? = { null }
    private val data: NewTabPrefs get() = palettes.data
    private val dir get() = File(context.filesDir, "newtab").also { it.mkdirs() }
    private fun imageFile(profile: String = activeProfile()) = File(dir, "bg_${profile.filter { it.isLetterOrDigit() || it == '_' || it == '-' }}.jpg")
    /** The deleted profile's own picture. */
    fun forgetImage(profile: String) { imageFile(profile).delete() }
    private fun hex(c: Int) = String.format("#%06x", c and 0xFFFFFF)

    // ---- To-Do: the profile's list, never for the Guest session or a private tab ([TodoBridge]) ----
    private val todo by lazy { TodoBridge(data) { JSONObject().put("on", TodoReminderCenter.enabled(context)).put("blocked", TodoReminderCenter.blocked(context)).put("exact", TodoReminderCenter.exactAllowed(context)) } }
    /** The Start Page a tapped reminder wants the To-Do panel open in. Asked until the page says it did, for a short while. */
    private var todoWanted: java.lang.ref.WeakReference<EngineTab>? = null
    private var todoWantedUntil = 0L
    fun openTodo(tab: EngineTab) { todoWanted = java.lang.ref.WeakReference(tab); todoWantedUntil = android.os.SystemClock.elapsedRealtime() + 20_000; nudgeTodo(tab) }
    /** Called after every state sent to a page: one still loading when the reminder was tapped hears it with its first state. */
    fun nudgeTodo(tab: EngineTab) {
        if (todoWanted?.get() === tab && android.os.SystemClock.elapsedRealtime() < todoWantedUntil) tab.postToPage(PrefKeys.HOME_BRIDGE, JSONObject().put("type", "openTodo").toString())
    }
    /** The first time a deadline is set with reminders on. Never at startup, and never again after an answer. */
    private fun askForReminders(tab: EngineTab) {
        val prefs = context.getSharedPreferences("browser", Context.MODE_PRIVATE)
        val permission = android.Manifest.permission.POST_NOTIFICATIONS
        if (!io.github.mackweb.browser.engine.TodoReminders.shouldAsk(TodoReminderCenter.enabled(context), android.os.Build.VERSION.SDK_INT, host.hasPermission(permission),
                prefs.getBoolean(PrefKeys.TODO_NOTIF_ASKED, false) || prefs.getBoolean(PrefKeys.DL_NOTIF_ASKED, false))) return
        prefs.edit().putBoolean(PrefKeys.TODO_NOTIF_ASKED, true).putBoolean(PrefKeys.DL_NOTIF_ASKED, true).apply()   // Downloads does not ask again either
        host.requestPermissions(arrayOf(permission)) { TodoReminderCenter.sync(context); pushAll(openTabs() + tab) }
    }
    private fun reminderMessage(tab: EngineTab, message: String): Boolean {
        when {
            message == TodoBridge.OPENED -> todoWanted = null
            !todoAllowed(tab) -> return false
            message == TodoBridge.REMIND + "1" || message == TodoBridge.REMIND + "0" -> { TodoReminderCenter.setEnabled(context, message.endsWith("1")); pushAll(openTabs()) }
            message == TodoBridge.REMIND_FIX -> {
                val before = context.getSharedPreferences("browser", Context.MODE_PRIVATE).getBoolean(PrefKeys.TODO_NOTIF_ASKED, false)
                askForReminders(tab)
                if (before == context.getSharedPreferences("browser", Context.MODE_PRIVATE).getBoolean(PrefKeys.TODO_NOTIF_ASKED, false)) TodoReminderCenter.openSystemSettings(context)
            }
            message == TodoBridge.REMIND_EXACT -> TodoReminderCenter.openExactSettings(context)
            else -> return false
        }
        return true
    }
    /** The open tabs, so a change to the list reaches every open Start Page; set by the composition root. */
    var openTabs: () -> List<EngineTab> = { emptyList() }
    private fun todoAllowed(tab: EngineTab?) = TodoList.allowed(guest = activeProfile() == ProfileRepository.GUEST, privateTab = tab?.isPrivate == true)
    private fun todoMessage(tab: EngineTab, profile: String, message: String) {
        if (reminderMessage(tab, message)) return
        val out = todo.handle(profile, todoAllowed(tab), message)
        if (out.changed) {
            TodoReminderCenter.sync(context)
            val op = TodoList.parse(message)
            if ((op is TodoList.Add && op.due != null) || (op is TodoList.SetDue && op.due != null)) askForReminders(tab)
        }
        out.toast?.let { signals.toast(signals.said(it)) }
        // the asking page always gets an answer (so it can never wait on a refused wish); the others only when something changed
        val others = if (out.changed) openTabs().filter { it !== tab && it.url == UrlPolicy.BLANK } else emptyList()
        (others + tab).forEach { t -> t.postToPage(PrefKeys.HOME_BRIDGE, JSONObject().put("type", TodoBridge.STATE_KEY).put(TodoBridge.STATE_KEY, todo.json(profile, todoAllowed(t)))
            .also { o -> if (t === tab) out.imp?.let { o.put("imp", it) } }.toString()) }   // the answer to an import goes only to the page that asked
    }

    /** The start page's customisable state, as sent with its status message. [tab] is the page asking: a private tab is told it has no To-Do. */
    fun json(tab: EngineTab? = null): JSONObject {
        val profile = activeProfile(); val dark = theme.dark
        data.adoptClock(profile, layout.startClock, layout.materialYou)   // one clock setting for both Start Pages; read before the pages' state is built
        val base = theme.untinted()
        val o = JSONObject()
        val p = data.palette(profile)
        o.put("palette", JSONObject().put("id", p.id).put("accent", if (p.accent(dark) == 0) JSONObject.NULL else hex(p.accent(dark))).put("tint", if (p.accent(dark) == 0) JSONObject.NULL else hex(p.tint(dark))).put("dark", dark))
        o.put("palettes", JSONArray().also { a -> Palettes.all.forEach { q ->
            val first = if (q.accent(dark) == 0) base.accent else q.accent(dark); val second = if (q.accent(dark) == 0) base.pill else q.tint(dark)
            a.put(JSONObject().put("id", q.id).put("name", q.name).put("a", hex(first)).put("b", hex(second)))
        } })
        // A profile that never picked a backdrop gets the Classic page's default wallpaper for the theme (Dusk Ridge in Dark, Paper Dawn in Light).
        val kind = if (data.backgroundChosen(profile)) data.background(profile) else NewTabBackground.WALL
        val img = if (kind == NewTabBackground.IMAGE) imageFile().takeIf { it.exists() }?.let { "data:image/jpeg;base64," + Base64.encodeToString(it.readBytes(), Base64.NO_WRAP) } else null
        o.put("mode", theme.choice.name)
        // the same LayoutPrefs store Settings → Appearance & Layout reads and writes
        o.put("style", layout.styleChoice.name).put("bar", layout.bookmarksBar.name).put("abar", layout.addressBar.name).put("my", layout.materialYou).put("touch", touchChrome())
        o.put("big", bigScreen()) // optional for the pages: absent or false means "go by your own size"
        val rtl = context.resources.configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL
        o.put(TabLayoutBridge.STATE_KEY, TabLayoutBridge.json(layout, tabLayoutNow(), touchChrome(), rtl).also { tabWords(it, rtl) })
        o.put("chips", chips())
        o.put("hero", layout.startHero)
        o.put("projects", layout.startProjects)
        o.put("projectList", if (layout.startProjects) projectsJson() else JSONArray())
        o.put("meetHosts", org.json.JSONArray(io.github.mackweb.browser.engine.MeetingServices.HOSTS))
        o.put("turbo", turboJson())
        // Material You only: the trio style, the clock switch, real daily Shields totals (oldest first; short or empty on a new install), sharing and the tour
        o.put("trio", layout.startTrio).put("clock", data.clock(profile) ?: true)   // unchosen: Material You shows its clock
        o.put("shieldDays", JSONArray(history.dailyCounts(7)))
        o.put("share", MyState.share(sharingUrl()))
        o.put("tour", tourAvailable())
        whatsNew()?.let { o.put("whatsNew", it) }
        o.put("privacy", PrivacyPayload.json(io.github.mackweb.browser.engine.PrivacyStatsSnapshot.of(history, stats.visible(profile)), stats.meetingsShown(), protectionOn(), java.util.Locale.forLanguageTag(context.getString(R.string.web_lang))))
        // `wall` is the built-in wallpaper to draw, `tone` the tone of the picture behind the wordmark ("d" or "l"; null on Clean and Gradient,
        // which follow the theme) and `pool` how strong the soft local pool behind the wordmark must be on the user's own picture (0 = none).
        val wall = data.wall(profile).ifEmpty { StartLayout.defaultWall(dark) }
        val tone = if (kind == NewTabBackground.IMAGE && img != null) imageTone(profile) else null
        o.put("bg", JSONObject().put("kind", if (kind == NewTabBackground.IMAGE && img == null) "CLEAN" else kind.name).put("gradient", data.gradient(profile)).put("image", img ?: JSONObject.NULL)
            .put("wall", wall).put("auto", !data.backgroundChosen(profile)).put("hasImage", imageFile().exists())
            .put("tone", when { kind == NewTabBackground.WALL -> StartLayout.WALLS[wall]; tone != null -> if (tone.light) "l" else "d"; else -> JSONObject.NULL })
            .put("pool", tone?.pool ?: 0.0))
        o.put("start", startJson(profile))
        o.put(TodoBridge.STATE_KEY, todo.json(profile, todoAllowed(tab)))
        o.put("kbd", hardKeyboard())
        val favs = favorites?.list().orEmpty().take(MAX_FAVORITES)
        o.put("favorites", JSONArray().also { a -> favs.forEach { e -> a.put(JSONObject().put("t", e.title).put("u", e.url)) } })
        o.put("shortcuts", JSONArray().also { a -> data.shortcuts(profile).forEach { s -> a.put(JSONObject().put("n", s.name).put("u", s.url)) } })
        o.put("icons", favicons.iconsJson((data.shortcuts(profile).map { it.url } + favs.map { it.url }).mapNotNull { favicons.hostOf(it) }))
        return o
    }

    /** The Classic page's own layout choices ("Open Sky"), per profile: `{preset, head, layout, row, tab, scroll, below:{shields,turbo,share}, widgets:[{id,on}]}`. The status line is `hero`, the Dynamic Mack link is `projects`. */
    private fun startJson(profile: String): JSONObject {
        val w = data.widgets(profile)
        return JSONObject().put("preset", StartLayout.presetOf(data.head(profile), layout.startHero, layout.startProjects, w))
            .put("head", data.head(profile)).put("layout", data.startLayout(profile)).put("face", data.clockStyle(profile)).put("row", data.row(profile)).put("tab", data.tab(profile))
            // `scroll`: the page scrolls and shows full-width sections below the first screen; `below`: which features are sections there too
            .put("scroll", data.scroll(profile)).put("below", JSONObject().also { b -> val on = data.below(profile); StartLayout.SECTIONS.forEach { b.put(it, it in on) } })
            .put("widgets", JSONArray().also { a -> w.forEach { a.put(JSONObject().put("id", it.id).put("on", it.on)) } })
    }
    /** A preset is a starting point: it resets the top, the status line, the Dynamic Mack link and the widgets; wallpaper and theme are left alone. */
    private fun applyPreset(profile: String, id: String) {
        val p = StartLayout.preset(id) ?: return
        data.setHead(profile, p.head); layout.startHero = p.line; layout.startProjects = p.proj
        data.setWidgets(profile, StartLayout.apply(p, data.widgets(profile)))
    }

    /** True when a physical keyboard is attached: the page may then put the caret in its search box (it never raises the soft keyboard). */
    var hardKeyboard: () -> Boolean = { context.resources.configuration.keyboard != android.content.res.Configuration.KEYBOARD_NOKEYS }
    /** The bookmarks the Favorites row shows and its Add button writes to; set by the composition root. */
    var favorites: BookmarkBackend? = null
    private fun addFavorite(payload: String) {
        val j = try { JSONObject(payload) } catch (_: Exception) { return }
        val store = favorites ?: return
        val url = UrlPolicy.resolveInput(j.optString("url").trim().take(2048))
        if (!UrlPolicy.isNavigable(url) || url == UrlPolicy.BLANK) { signals.toast(context.getString(R.string.not_web_address)); return }
        if (store.has(url)) { signals.toast(context.getString(R.string.already_favorite)); return }
        store.add(j.optString("name").trim().take(80).ifEmpty { ShieldsRequestFilter.hostOf(url)?.removePrefix("www.") ?: url }, url)
        signals.renderPanel(); signals.refreshToolbar()
    }

    /** Tabs whose Start Page has a side panel open (Customize, Mack today, projects): Android Back closes the panel first. */
    private val openPanels: MutableSet<EngineTab> = java.util.Collections.newSetFromMap(java.util.WeakHashMap())
    /** Back was pressed: closes the Start Page's open panel in [tab]. Returns false when there is none, so Back does what it always did. */
    fun closePanel(tab: EngineTab?): Boolean {
        if (tab == null || tab.url != UrlPolicy.BLANK || !openPanels.remove(tab)) return false
        tab.postToPage(PrefKeys.HOME_BRIDGE, JSONObject().put("type", "back").toString()); return true
    }

    /** The tone and pool of the user's picture, measured once (when it is chosen, or here for a picture chosen before this existed). */
    private fun imageTone(profile: String): WallpaperTone.Result? = data.imageTone(profile) ?: measure(imageFile())?.also { data.setImageTone(profile, it) }
    /** Downsamples the picture and measures the band the wordmark and the clock sit on (the upper middle of the page). */
    private fun measure(f: File): WallpaperTone.Result? = try {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, opts)
        var sample = 1; while (maxOf(opts.outWidth, opts.outHeight) / (sample * 2) >= 96) sample *= 2
        val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
        val small = Bitmap.createScaledBitmap(bmp, 64, 40, true)
        val w = 38; val h = 17; val px = IntArray(w * h)
        small.getPixels(px, 0, w, 13, 3, w, h)   // x 20-80 %, y 8-50 %
        WallpaperTone.measure(IntArray(px.size) { px[it] and 0xFFFFFF })
    } catch (e: Throwable) { android.util.Log.w("NewTab", "tone not measured", e); null }

    /** Handles the customisation messages of the start page. Returns false for anything else. */
    fun handle(tab: EngineTab, message: String): Boolean {
        val profile = activeProfile()
        when {
            message.startsWith("mode:") -> ThemeChoice.entries.firstOrNull { it.name.equals(message.removePrefix("mode:"), true) }?.let { theme.setChoice(it) }
            message.startsWith("style:") -> LayoutStyle.entries.firstOrNull { it.name == message.removePrefix("style:") }?.let { layout.styleChoice = it; signals.applyLayout() }
            message.startsWith("bar:") -> io.github.mackweb.browser.engine.BookmarksBarMode.entries.firstOrNull { it.name == message.removePrefix("bar:") }?.let { layout.bookmarksBar = it; signals.applyLayout() }
            message.startsWith("abar:") -> { layout.addressBar = io.github.mackweb.browser.engine.AddressBarPosition.parse(message.removePrefix("abar:")); signals.applyLayout() }
            // The tab layout (see [TabLayoutBridge] for the message names): saved, then applied at once without touching any tab.
            TabLayoutBridge.owns(message) -> if (TabLayoutBridge.apply(message, layout)) signals.applyLayout()
            message.startsWith("my:") -> { layout.materialYou = message.removePrefix("my:") == "on"; return true } // the page reloads itself through onStartPageChange
            message.startsWith("privacy:") -> stats.setVisible(profile, message.removePrefix("privacy:") == "show")
            message.startsWith("hero:") -> layout.startHero = message.removePrefix("hero:") == "show"
            message.startsWith("trio:") -> layout.startTrio = message.removePrefix("trio:")
            message.startsWith("clock:") -> data.setClock(profile, message.removePrefix("clock:").let { it == "show" || it == "1" })
            // Classic says panel:open / panel:closed (handled further down); every other panel:<id> is the Material You page's.
            message.startsWith("panel:") && message != "panel:open" && message != "panel:closed" -> { pagePanels.onMessage(tab, message); return true } // nothing to redraw
            message == "share:stop" -> stopSharing()
            message == "share:fix" -> Unit // no "needs" state is reported yet, so there is nothing to fix; the page gets a fresh state below
            message.startsWith("projects:") -> layout.startProjects = message.removePrefix("projects:") == "show"
            // The Turbo panel: the live list, its Pause / Resume / Cancel buttons and the Downloads settings. [DownloadsBridge] checks every message and answers the page itself.
            message.startsWith("dl:") && !message.startsWith("dl:threads:") -> { downloadsBridge?.handle(tab, message); return true }
            message.startsWith("dl:threads:") -> message.removePrefix("dl:threads:").toIntOrNull()?.takeIf { it == 0 || it in io.github.mackweb.browser.engine.ThreadPolicy.choices }?.let(setDownloadThreads)
            message.startsWith("meetings:") -> stats.setMeetingsShown(message.removePrefix("meetings:") == "show")
            // ---- the Classic page ("Open Sky"): every choice is stored here, never only in the page ----
            message.startsWith("preset:") -> applyPreset(profile, message.removePrefix("preset:"))
            message.startsWith("head:") -> data.setHead(profile, message.removePrefix("head:"))
            message.startsWith("layout:") -> data.setStartLayout(profile, message.removePrefix("layout:"))
            message.startsWith("face:") -> data.setClockStyle(profile, message.removePrefix("face:"))
            message.startsWith("row:") -> data.setRow(profile, message.removePrefix("row:"))
            message.startsWith("rowtab:") -> { data.setTab(profile, message.removePrefix("rowtab:")); return true } // the page already shows it
            message.startsWith("widget:") -> message.removePrefix("widget:").split(':').takeIf { it.size == 2 && it[0] in StartLayout.WIDGETS && (it[1] == "on" || it[1] == "off") }
                ?.let { data.setWidgets(profile, StartLayout.toggle(data.widgets(profile), it[0], it[1] == "on")) }
            message == "pagescroll:on" || message == "pagescroll:off" -> data.setScroll(profile, message.endsWith(":on"))
            message.startsWith("below:") -> message.removePrefix("below:").split(':').takeIf { it.size == 2 && it[0] in StartLayout.SECTIONS && (it[1] == "on" || it[1] == "off") }
                ?.let { data.setBelow(profile, it[0], it[1] == "on") }
            message.startsWith("widgets:order:") -> data.setWidgets(profile, StartLayout.reorder(data.widgets(profile), message.removePrefix("widgets:order:").take(200).split(',')))
            message.startsWith("bg:wall:") -> data.setWall(profile, message.removePrefix("bg:wall:"))
            message.startsWith("favorite:add:") -> addFavorite(message.removePrefix("favorite:add:"))
            todo.owns(message) -> { todoMessage(tab, profile, message); return true } // answered with the list alone: nothing else on the page is redrawn
            message == "panel:open" -> { openPanels += tab; return true }
            message == "panel:closed" -> { openPanels -= tab; return true }
            message.startsWith("palette:") -> { palettes.choose(message.removePrefix("palette:")); signals.applyLayout() }
            message == "bg:clean" -> data.setBackground(profile, NewTabBackground.CLEAN)
            message.startsWith("bg:grad:") -> { data.setGradient(profile, message.removePrefix("bg:grad:").toIntOrNull() ?: 0); data.setBackground(profile, NewTabBackground.GRADIENT) }
            message == "bg:reset" -> { imageFile().delete(); data.setImageTone(profile, null); data.setBackground(profile, NewTabBackground.CLEAN) }
            message == "bg:image:use" -> if (imageFile().exists()) data.setBackground(profile, NewTabBackground.IMAGE) else { pickImage(tab); return true } // back to the picture chosen earlier
            message == "bg:image" -> { pickImage(tab); return true }
            message.startsWith("sc:") -> shortcut(profile, message.removePrefix("sc:"))
            else -> return false
        }
        push(tab); if (tab.url == UrlPolicy.BLANK) pushMy(tab); return true
    }

    /** Which Start Page tabs have a page panel open (the page says so with `panel:<id>` / `panel:none`). */
    val pagePanels = MyState.PagePanels<EngineTab>()
    /** Android Back: when the front tab is a Start Page with a panel open, the page closes it (`{"type":"back"}`) and Back is consumed. */
    fun consumeBack(tab: EngineTab?): Boolean {
        if (tab == null || tab.url != UrlPolicy.BLANK || !pagePanels.consume(tab)) return false
        tab.postToPage(PrefKeys.HOME_BRIDGE, JSONObject().put("type", "back").toString()); return true
    }
    /** Set by the composition root: the address of the tab whose screen share is running, or null; stopping it; and whether "Take the tour" has something to open. */
    var sharingUrl: () -> String? = { null }
    var stopSharing: () -> Unit = {}
    var tourAvailable: () -> Boolean = { false }
    /** The `whatsNew` state field: true while this version's notes are unseen, false once seen, null (no field) when there are none. Set by the composition root. */
    var whatsNew: () -> Boolean? = { null }

    /** A new icon for [host] reached the store: every open start page swaps its letter tile for the real icon. */
    fun iconArrived(tabs: List<EngineTab>, host: String) {
        val url = favicons.dataUrl(host) ?: return
        val msg = JSONObject().put("type", "icons").put("icons", JSONObject().put(host.removePrefix("www."), url)).toString()
        tabs.filter { it.url == io.github.mackweb.browser.engine.UrlPolicy.BLANK }.forEach { it.postToPage(PrefKeys.HOME_BRIDGE, msg) }
    }

    /** Something outside the drawer (Settings) changed a layout choice: every open start page redraws its controls. */
    fun pushAll(tabs: List<EngineTab>) = tabs.filter { it.url == UrlPolicy.BLANK }.forEach { push(it); pushMy(it) }

    /** The Material You page asked for its state, or something changed that it shows. */
    override fun pushMy(tab: EngineTab) = tab.postToPage(PrefKeys.HOME_BRIDGE, myState().also { s -> downloadsBridge?.let { s.put("downloads", it.state(tab)) } }
        .put("i18n", StartWords.data(context)).put(TodoBridge.STATE_KEY, todo.json(activeProfile(), todoAllowed(tab))).toString()).also { nudgeTodo(tab) }   // the same list the Classic page draws, per tab: a private tab is told it has none
    /** Set by the composition root: the live downloads list and the Downloads settings for the Turbo panel (`downloads`, see [DownloadsPayload]). Per tab: a private tab's downloads stay out of normal tabs. */
    var downloadsBridge: DownloadsBridge? = null
    /** The Connections setting (0 = Auto 8x, 1, 4, 16), read and written through the same store Settings > Downloads uses. */
    var downloadThreads: () -> Int = { 0 }
    var setDownloadThreads: (Int) -> Unit = {}
    /** The tab layout's names and its note in the app's language. */
    private fun tabWords(tabs: JSONObject, rtl: Boolean) {
        val labels = tabs.getJSONObject("labels"); val modes = tabs.getJSONObject("modes")
        io.github.mackweb.browser.engine.TabBarPosition.entries.forEach { labels.put(it.name, it.words(context, rtl)) }
        io.github.mackweb.browser.engine.TabPanelMode.entries.forEach { modes.put(it.name, it.words(context)) }
        tabLayoutNow()?.reason?.words(context)?.let { tabs.put("note", it) }
    }
    /** The Turbo lines in the app's language; the figures are [io.github.mackweb.browser.engine.TurboDownloads]' own. */
    private fun turboJson(): JSONObject {
        val turbo = io.github.mackweb.browser.engine.TurboDownloads
        val v = turbo.view(downloadThreads())
        fun mode(threads: Int, label: String) = if (threads == 0) context.getString(R.string.turbo_auto) else label
        val name = mode(v.threads, v.mode)
        val seconds = turbo.MEASURED_SECONDS
        fun s(n: Int) = "%.1f s".format(java.util.Locale.US, seconds.getValue(n))
        val measured = if (v.connections == 1) context.getString(R.string.turbo_measured_single, s(1))
            else if (v.connections in seconds) context.getString(R.string.turbo_measured_many, s(v.connections), v.connections.toString(), s(1)) else ""
        val faster = v.speedup?.let { Regex("\\d+").find(it)?.value }
        return JSONObject().put("threads", v.threads).put("mode", name).put("connections", v.connections)
            .put("pill", if (v.connections == 1) context.getString(R.string.turbo_pill_single, name) else context.getString(R.string.turbo_pill_connections, name, v.connections.toString()))
            .put("measured", measured)
            .put("speedup", faster?.let { context.getString(R.string.turbo_speedup, it) } ?: JSONObject.NULL)
            .put("choices", JSONArray().also { a -> turbo.CHOICES.forEach { (k, l) -> a.put(JSONObject().put("k", k).put("label", mode(k, l))) } })
    }
    /** Set by the composition root: the two Start Page chips' state ([ChipsController.stateJson]). */
    var chips: () -> JSONObject = { JSONObject() }
    /** The "More from Dynamic Mack" list; set by the composition root. Already validated, so the page only has to draw it (as text). */
    var projects: () -> List<io.github.mackweb.browser.engine.ProjectsCatalog.Project> = { emptyList() }
    private fun projectsJson() = JSONArray().also { a -> projects().forEach { p ->
        a.put(JSONObject().put("id", p.id).put("name", p.name).put("tag", p.tag).put("accent", p.accent).put("art", p.art ?: JSONObject.NULL).put("installed", p.installed).put("headline", p.headline).put("body", p.body)
            .put("points", JSONArray(p.points)).put("note", p.note ?: JSONObject.NULL).put("links", JSONArray().also { ls -> p.links.forEach { ls.put(JSONObject().put("label", it.label).put("url", it.url)) } }))
    } }
    /** Set by the composition root: builds the full `my` message ([MyState.build]). */
    var myState: () -> JSONObject = { JSONObject().put("type", "my") }

    private fun push(tab: EngineTab) = tab.postToPage(PrefKeys.HOME_BRIDGE, json(tab).put("type", "newtab").toString())

    private fun shortcut(profile: String, payload: String) {
        val j = try { JSONObject(payload) } catch (_: Exception) { return }
        val list = data.shortcuts(profile).toMutableList()
        val i = j.optInt("i", -1)
        if (j.optString("op") == "set") { // the Material You page sends its whole list after any add, edit, delete or reorder
            val arr = j.optJSONArray("list") ?: return
            val fresh = ShortcutSync.fromPage(arr)
            data.setShortcuts(profile, fresh); return
        }
        if (j.optString("op") == "del") { if (i in list.indices) list.removeAt(i); data.setShortcuts(profile, list); return }
        val url = UrlPolicy.resolveInput(j.optString("url").trim())
        if (!UrlPolicy.isNavigable(url) || url == UrlPolicy.BLANK) { signals.toast(context.getString(R.string.not_web_address)); return }
        val name = j.optString("name").trim().ifEmpty { ShieldsRequestFilter.hostOf(url)?.removePrefix("www.") ?: url }.take(40)
        if (j.optString("op") == "edit" && i in list.indices) list[i] = Shortcut(name, url)
        else if (list.size >= NewTabPrefs.MAX_SHORTCUTS) { signals.toast(context.getString(R.string.shortcut_limit, NewTabPrefs.MAX_SHORTCUTS)); return } else list += Shortcut(name, url)
        data.setShortcuts(profile, list)
    }

    /** Photo picker, then a downscaled copy in app storage (never a link to the original), then the page shows it. */
    private fun pickImage(tab: EngineTab) {
        host.pickFiles(listOf("image/*"), false) { uris ->
            val uri = uris?.firstOrNull() ?: return@pickFiles
            Thread {
                val ok = try { copyScaled(Uri.parse(uri), imageFile()) } catch (e: Throwable) { android.util.Log.w("NewTab", "background copy failed", e); false }
                val tone = if (ok) measure(imageFile()) else null   // the readability rule: measured once, here, off the main thread
                signals.ui.post {
                    if (ok) { data.setImageTone(activeProfile(), tone); data.setBackground(activeProfile(), NewTabBackground.IMAGE); push(tab) } else signals.toast(context.getString(R.string.picture_failed))
                }
            }.start()
        }
    }

    private companion object { const val MAX_FAVORITES = 12 }

    private fun copyScaled(uri: Uri, out: File): Boolean {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        (context.contentResolver.openInputStream(uri) ?: return false).use { BitmapFactory.decodeStream(it, null, opts) } // bounds only: the bitmap is null by design
        if (opts.outWidth <= 0) return false
        var sample = 1; while (maxOf(opts.outWidth, opts.outHeight) / sample > 2400) sample *= 2
        val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return false
        val scale = minOf(1f, 1600f / maxOf(bmp.width, bmp.height))
        val fin = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        out.outputStream().use { fin.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        return true
    }
}
