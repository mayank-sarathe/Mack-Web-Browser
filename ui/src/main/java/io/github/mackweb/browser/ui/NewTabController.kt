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
    /** False while the global Shields mode is Off, so the start page can say Paused instead of Protected. */
    var protectionOn: () -> Boolean = { true }
    /** What the window shows of the saved tab layout ([TabBarHost.decision]); set by the composition root. */
    var tabLayoutNow: () -> io.github.mackweb.browser.engine.TabLayoutPolicy.Decision? = { null }
    private val data: NewTabPrefs get() = palettes.data
    private val dir get() = File(context.filesDir, "newtab").also { it.mkdirs() }
    private fun imageFile() = File(dir, "bg_${activeProfile().filter { it.isLetterOrDigit() || it == '_' || it == '-' }}.jpg")
    private fun hex(c: Int) = String.format("#%06x", c and 0xFFFFFF)

    /** The start page's customisable state, as sent with its status message. */
    fun json(): JSONObject {
        val profile = activeProfile(); val dark = theme.dark
        val base = theme.untinted()
        val o = JSONObject()
        val p = data.palette(profile)
        o.put("palette", JSONObject().put("id", p.id).put("accent", if (p.accent(dark) == 0) JSONObject.NULL else hex(p.accent(dark))).put("tint", if (p.accent(dark) == 0) JSONObject.NULL else hex(p.tint(dark))).put("dark", dark))
        o.put("palettes", JSONArray().also { a -> Palettes.all.forEach { q ->
            val first = if (q.accent(dark) == 0) base.accent else q.accent(dark); val second = if (q.accent(dark) == 0) base.pill else q.tint(dark)
            a.put(JSONObject().put("id", q.id).put("name", q.name).put("a", hex(first)).put("b", hex(second)))
        } })
        val kind = data.background(profile)
        val img = if (kind == NewTabBackground.IMAGE) imageFile().takeIf { it.exists() }?.let { "data:image/jpeg;base64," + Base64.encodeToString(it.readBytes(), Base64.NO_WRAP) } else null
        o.put("mode", theme.choice.name)
        // the same LayoutPrefs store Settings → Appearance & Layout reads and writes
        o.put("style", layout.styleChoice.name).put("bar", layout.bookmarksBar.name).put("abar", layout.addressBar.name).put("my", layout.materialYou).put("touch", touchChrome())
        o.put(TabLayoutBridge.STATE_KEY, TabLayoutBridge.json(layout, tabLayoutNow(), touchChrome(), context.resources.configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL))
        o.put("chips", chips())
        o.put("hero", layout.startHero)
        o.put("projects", layout.startProjects)
        o.put("projectList", if (layout.startProjects) projectsJson() else JSONArray())
        o.put("meetHosts", org.json.JSONArray(io.github.mackweb.browser.engine.MeetingServices.HOSTS))
        o.put("turbo", turboJson())
        o.put("privacy", PrivacyPayload.json(io.github.mackweb.browser.engine.PrivacyStatsSnapshot.of(history, stats.visible(profile)), stats.meetingsShown(), protectionOn()))
        o.put("bg", JSONObject().put("kind", if (kind == NewTabBackground.IMAGE && img == null) "CLEAN" else kind.name).put("gradient", data.gradient(profile)).put("image", img ?: JSONObject.NULL))
        o.put("shortcuts", JSONArray().also { a -> data.shortcuts(profile).forEach { s -> a.put(JSONObject().put("n", s.name).put("u", s.url)) } })
        o.put("icons", favicons.iconsJson(data.shortcuts(profile).mapNotNull { favicons.hostOf(it.url) }))
        return o
    }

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
            message.startsWith("projects:") -> layout.startProjects = message.removePrefix("projects:") == "show"
            message.startsWith("dl:threads:") -> message.removePrefix("dl:threads:").toIntOrNull()?.takeIf { it == 0 || it in io.github.mackweb.browser.engine.ThreadPolicy.choices }?.let(setDownloadThreads)
            message.startsWith("meetings:") -> stats.setMeetingsShown(message.removePrefix("meetings:") == "show")
            message.startsWith("palette:") -> { palettes.choose(message.removePrefix("palette:")); signals.applyLayout() }
            message == "bg:clean" -> data.setBackground(profile, NewTabBackground.CLEAN)
            message.startsWith("bg:grad:") -> { data.setGradient(profile, message.removePrefix("bg:grad:").toIntOrNull() ?: 0); data.setBackground(profile, NewTabBackground.GRADIENT) }
            message == "bg:reset" -> { imageFile().delete(); data.setBackground(profile, NewTabBackground.CLEAN) }
            message == "bg:image" -> { pickImage(tab); return true }
            message.startsWith("sc:") -> shortcut(profile, message.removePrefix("sc:"))
            else -> return false
        }
        push(tab); if (tab.url == UrlPolicy.BLANK) pushMy(tab); return true
    }

    /** A new icon for [host] reached the store: every open start page swaps its letter tile for the real icon. */
    fun iconArrived(tabs: List<EngineTab>, host: String) {
        val url = favicons.dataUrl(host) ?: return
        val msg = JSONObject().put("type", "icons").put("icons", JSONObject().put(host.removePrefix("www."), url)).toString()
        tabs.filter { it.url == io.github.mackweb.browser.engine.UrlPolicy.BLANK }.forEach { it.postToPage(PrefKeys.HOME_BRIDGE, msg) }
    }

    /** Something outside the drawer (Settings) changed a layout choice: every open start page redraws its controls. */
    fun pushAll(tabs: List<EngineTab>) = tabs.filter { it.url == UrlPolicy.BLANK }.forEach { push(it); pushMy(it) }

    /** The Material You page asked for its state, or something changed that it shows. */
    override fun pushMy(tab: EngineTab) = tab.postToPage(PrefKeys.HOME_BRIDGE, myState().toString())
    /** The Connections setting (0 = Auto 8x, 1, 4, 16), read and written through the same store Settings > Downloads uses. */
    var downloadThreads: () -> Int = { 0 }
    var setDownloadThreads: (Int) -> Unit = {}
    private fun turboJson(): JSONObject {
        val v = io.github.mackweb.browser.engine.TurboDownloads.view(downloadThreads())
        return JSONObject().put("threads", v.threads).put("mode", v.mode).put("connections", v.connections).put("pill", v.pill).put("subtitle", v.subtitle)
            .put("speedup", v.speedup ?: JSONObject.NULL)
            .put("choices", JSONArray().also { a -> io.github.mackweb.browser.engine.TurboDownloads.CHOICES.forEach { (k, l) -> a.put(JSONObject().put("k", k).put("label", l)) } })
    }
    /** Set by the composition root: the two Start Page chips' state ([ChipsController.stateJson]). */
    var chips: () -> JSONObject = { JSONObject() }
    /** The "More from Dynamic Mack" list; set by the composition root. Already validated, so the page only has to draw it (as text). */
    var projects: () -> List<io.github.mackweb.browser.engine.ProjectsCatalog.Project> = { emptyList() }
    private fun projectsJson() = JSONArray().also { a -> projects().forEach { p ->
        a.put(JSONObject().put("id", p.id).put("name", p.name).put("tag", p.tag).put("accent", p.accent).put("art", p.art ?: JSONObject.NULL).put("headline", p.headline).put("body", p.body)
            .put("points", JSONArray(p.points)).put("note", p.note ?: JSONObject.NULL).put("links", JSONArray().also { ls -> p.links.forEach { ls.put(JSONObject().put("label", it.label).put("url", it.url)) } }))
    } }
    /** Set by the composition root: builds the full `my` message ([MyState.build]). */
    var myState: () -> JSONObject = { JSONObject().put("type", "my") }

    private fun push(tab: EngineTab) = tab.postToPage(PrefKeys.HOME_BRIDGE, json().put("type", "newtab").toString())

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
        if (!UrlPolicy.isNavigable(url) || url == UrlPolicy.BLANK) { signals.toast("That does not look like a web address"); return }
        val name = j.optString("name").trim().ifEmpty { ShieldsRequestFilter.hostOf(url)?.removePrefix("www.") ?: url }.take(40)
        if (j.optString("op") == "edit" && i in list.indices) list[i] = Shortcut(name, url)
        else if (list.size >= NewTabPrefs.MAX_SHORTCUTS) { signals.toast("Shortcut limit reached (${NewTabPrefs.MAX_SHORTCUTS})"); return } else list += Shortcut(name, url)
        data.setShortcuts(profile, list)
    }

    /** Photo picker, then a downscaled copy in app storage (never a link to the original), then the page shows it. */
    private fun pickImage(tab: EngineTab) {
        host.pickFiles(listOf("image/*"), false) { uris ->
            val uri = uris?.firstOrNull() ?: return@pickFiles
            Thread {
                val ok = try { copyScaled(Uri.parse(uri), imageFile()) } catch (e: Throwable) { android.util.Log.w("NewTab", "background copy failed", e); false }
                signals.ui.post {
                    if (ok) { data.setBackground(activeProfile(), NewTabBackground.IMAGE); push(tab) } else signals.toast("Could not use that picture")
                }
            }.start()
        }
    }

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
