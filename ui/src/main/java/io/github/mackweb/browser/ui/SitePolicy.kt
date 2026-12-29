package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.AuthCookiePolicy
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.ScrollView
import android.widget.EditText
import android.widget.Switch
import android.widget.ProgressBar
import android.app.DownloadManager
import android.content.Intent
import android.net.Uri
import android.Manifest
import android.os.Environment
import android.webkit.URLUtil
import android.widget.ArrayAdapter
import android.widget.AdapterView
import android.widget.Spinner
import io.github.mackweb.browser.engine.BrowserEngine
import io.github.mackweb.browser.engine.MediaKind
import io.github.mackweb.browser.shields.ShieldsMode
import android.view.inputmethod.EditorInfo
import io.github.mackweb.browser.engine.BookmarkIO
import io.github.mackweb.browser.engine.HistoryLogic
import io.github.mackweb.browser.userscripts.UserscriptStore
import io.github.mackweb.browser.screenshare.MackDexPresence
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.TabGroupLogic
import io.github.mackweb.browser.engine.UrlPolicy
import io.github.mackweb.browser.shields.ShieldsRequestFilter



/** Per-site decisions applied to tabs: popups, third-party cookies, desktop site, and the camera, microphone and location questions. */
class SitePolicy(
    private val context: Context, private val host: BrowserHost, private val sites: SiteStore, private val shields: ShieldsRequestFilter,
    private val defaults: PageDefaults, private val signals: UiSignals, private val theme: ChromeTheme,
) {
    private val ui get() = signals.ui
    private val desktopMode get() = defaults.desktopMode
    private fun toast(t: String) = signals.toast(t)
    private fun hostOf(url: String): String? = ShieldsRequestFilter.hostOf(url)
    private val mediaChoices = HashMap<String, HashMap<MediaKind, Boolean>>() // per origin, this session only

    /** Forgets this session's camera/microphone answers (all of them, or only those for [hostName]). */
    fun forgetMediaChoices(hostName: String? = null) { if (hostName == null) mediaChoices.clear() else mediaChoices.keys.filter { hostOf(it.removePrefix("private:")) == hostName }.forEach { mediaChoices.remove(it) } }

    /** Third-party cookies for a page on [h], by [AuthCookiePolicy.allowThirdParty]. */
    fun cookiesAllowed(h: String, private: Boolean) = cookiesAllowed(h, shields.sites.modeFor(h, private), shields.sites.thirdPartyAllowed(h, private))

    /** The same for a given Shields mode and per-site "Allow", so the Shields card can ask before either is saved. */
    fun cookiesAllowed(h: String, mode: ShieldsMode, siteAllowed: Boolean) = AuthCookiePolicy.allowThirdParty(
        h, mode.strictLike, shields.sites.ssoCookies, shields.sites.blockThirdPartyCookies, mode == ShieldsMode.OFF, siteAllowed)

    /** The profile's "Always allow HTTP" list. */
    fun allowsHttp(h: String) = sites.httpAllowed(h)
    fun allowHttpAlways(h: String) { sites.allowHttp(h); toast(context.getString(R.string.http_allowed, h)) }

    /** A meeting site is asked for as a desktop site unless the user said "Off" for it. */
    fun allowsMeetingDesktop(tab: EngineTab, url: String): Boolean = hostOf(url)?.let { sites.desktop(it, tab.isPrivate) } != false

    /** Applies the site's saved choices (desktop site, popups, shield level) as a page starts. */
    fun apply(tab: EngineTab, url: String) {
        val h = hostOf(url) ?: return
        tab.setPopupsAllowed(sites.perm(h, SiteStore.POPUPS, Perm.BLOCK, tab.isPrivate) == Perm.ALLOW)
        tab.setThirdPartyCookies(cookiesAllowed(h, tab.isPrivate))
        val want = sites.desktop(h, tab.isPrivate) ?: desktopMode
        if (want != tab.desktopMode) { tab.setDesktopMode(want); ui.post { tab.reload() } }
    }

    fun onMediaPermissionRequest(tab: EngineTab, origin: String, kinds: Set<MediaKind>, decision: (Set<MediaKind>) -> Unit) {
        val h = hostOf(origin) ?: ""
        val cache = mediaChoices.getOrPut(if (tab.isPrivate) "private:$origin" else origin) { HashMap() }
        for (k in kinds) {
            val key = if (k == MediaKind.CAMERA) SiteStore.CAMERA else SiteStore.MIC
            when (sites.perm(h, key, Perm.ASK, tab.isPrivate)) { Perm.ALLOW -> cache[k] = true; Perm.BLOCK -> cache[k] = false; Perm.ASK -> {} }
        }
        val undecided = kinds.filter { it !in cache }
        if (undecided.isEmpty()) { finishMedia(kinds.filter { cache[it] == true }.toSet(), decision); return }
        val (title, question) = when {
            MediaKind.CAMERA !in undecided -> R.string.use_mic_title to R.string.wants_mic
            undecided.size == 1 -> R.string.use_camera_title to R.string.wants_camera
            else -> R.string.use_both_title to R.string.wants_both
        }
        var answered = false
        // [remember] is false when the question just went away (Back): refused this time, asked again next time.
        fun answer(allow: Boolean, remember: Boolean) {
            if (answered) return
            answered = true
            if (remember) undecided.forEach { cache[it] = allow }
            finishMedia(kinds.filter { cache[it] == true }.toSet(), decision)
        }
        StyledDialog.show(context, theme.kit, context.getString(title),
            context.getString(question, origin),
            positive = context.getString(R.string.allow_word), negative = context.getString(R.string.perm_block), consent = true, onDecline = { answer(false, remember = false) }, onNegative = { answer(false, remember = true) },
            onPositive = { answer(true, remember = true) })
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

    fun onGeolocationRequest(tab: EngineTab, origin: String, decision: (Boolean) -> Unit) {
        val h = hostOf(origin) ?: return decision(false)
        fun grant() {
            // Precise (GPS / fused) needs the fine permission. Ask for both so Android offers its Precise toggle; the user answers that dialog.
            val fine = Manifest.permission.ACCESS_FINE_LOCATION; val coarse = Manifest.permission.ACCESS_COARSE_LOCATION
            if (host.hasPermission(fine)) { decision(true); return }
            host.requestPermissions(arrayOf(coarse, fine)) {
                val ok = host.hasPermission(fine) || host.hasPermission(coarse)
                if (ok && !host.hasPermission(fine)) toast(context.getString(R.string.approximate_only))
                decision(ok)
            }
        }
        when (sites.perm(h, SiteStore.LOCATION, Perm.BLOCK, tab.isPrivate)) {
            Perm.BLOCK -> decision(false)
            Perm.ALLOW -> grant()
            Perm.ASK -> {
                var answered = false
                StyledDialog.show(context, theme.kit, context.getString(R.string.share_location_title), context.getString(R.string.wants_location, origin),
                    positive = context.getString(R.string.allow_once), negative = context.getString(R.string.perm_block), consent = true,
                    onDecline = { if (!answered) { answered = true; decision(false) } }, onPositive = { if (!answered) { answered = true; grant() } })
            }
        }
    }

}
