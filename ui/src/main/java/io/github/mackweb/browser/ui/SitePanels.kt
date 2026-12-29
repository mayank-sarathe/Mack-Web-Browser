package io.github.mackweb.browser.ui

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
import io.github.mackweb.browser.engine.Fingerprint
import io.github.mackweb.browser.engine.TabGroupLogic
import io.github.mackweb.browser.engine.UrlPolicy
import io.github.mackweb.browser.shields.ShieldsRequestFilter



/** The Shields card and the Site settings dialog for the current tab. */
class SitePanels(
    private val context: Context, private val theme: ChromeTheme, private val sites: SiteStore, private val shields: ShieldsRequestFilter,
    private val policy: SitePolicy, private val defaults: PageDefaults, private val model: TabsModel, private val signals: UiSignals,
    private val openSettings: (SettingsPage.Section?) -> Unit,
) {
    private val kit get() = theme.kit
    private val current get() = model.current
    private val ui get() = signals.ui
    private val desktopMode get() = defaults.desktopMode
    private fun dp(v: Int) = context.dpPx(v)
    private fun toast(t: String) = signals.toast(t)
    private fun refreshToolbar() = signals.refreshToolbar()
    private fun hostOf(url: String): String? = ShieldsRequestFilter.hostOf(url)
    private fun applySiteSettings(tab: EngineTab, url: String) = policy.apply(tab, url)
    private val VERTICAL = LinearLayout.VERTICAL

    private val reloadAfterShields = Runnable { current?.reload() }
    /** Set by the composition root: "Forget this site" for the site of this host. */
    var forgetSite: (host: String) -> Unit = {}

    fun showShields() {
        val tab = current ?: return
        val h = hostOf(tab.url)
        if (h == null) { toast(context.getString(R.string.shields_websites_only)); return }
        val priv = tab.isPrivate
        ShieldsCard.show(context, kit,
            ShieldsState(h, shields.blockedCount(tab.id), shields.blockedToday(), shields.strippedTotal(), shields.sites.modeFor(h, priv),
                sites.desktop(h, priv) ?: desktopMode, sites.perm(h, SiteStore.POPUPS, Perm.BLOCK, priv) == Perm.ALLOW,
                shields.sites.defaultMode, tab.favicon, SponsorBlockController.of(context).enabled, context.said(shields.engineName),
                cookies = { m -> shields.sites.hidesCookieBanners(h, m, private = priv) },
                fingerprint = if (Fingerprint.exempt(h)) null else { m -> shields.sites.protectsFingerprint(h, priv, m) },
                cookiesBlocked = { m -> !policy.cookiesAllowed(h, m, siteAllowed = false) }, thirdPartyAllowed = shields.sites.thirdPartyAllowed(h, priv)),
            onMode = { m ->
                shields.sites.setMode(h, m, priv); tab.setThirdPartyCookies(policy.cookiesAllowed(h, priv)); refreshToolbar()
                ui.removeCallbacks(reloadAfterShields); ui.postDelayed(reloadAfterShields, 600) // one reload, after the last tap
            },
            onDesktop = { v -> sites.setDesktop(h, v, priv); applySiteSettings(tab, tab.url); refreshToolbar() },
            onPopups = { v -> sites.setPerm(h, SiteStore.POPUPS, if (v) Perm.ALLOW else Perm.BLOCK, priv); tab.setPopupsAllowed(v) },
            onSettings = { openSettings(SettingsPage.Section.PRIVACY) },
            onSiteSettings = { showSitePanel() },
            onLearnMore = { openSettings(SettingsPage.Section.ABOUT) },
            onCookies = { v ->
                shields.sites.setCookieBanners(h, v, priv)
                ui.removeCallbacks(reloadAfterShields); ui.postDelayed(reloadAfterShields, 600)
            },
            onFingerprint = { v ->
                shields.sites.setFingerprint(h, v, priv)
                ui.removeCallbacks(reloadAfterShields); ui.postDelayed(reloadAfterShields, 600)
            },
            onThirdParty = { v ->
                shields.sites.setThirdPartyAllowed(h, v, priv); tab.setThirdPartyCookies(policy.cookiesAllowed(h, priv))
                ui.removeCallbacks(reloadAfterShields); ui.postDelayed(reloadAfterShields, 600)
            })
    }

    fun showSitePanel() {
        val tab = current ?: return
        val h = hostOf(tab.url)
        if (h == null) { toast(context.getString(R.string.site_settings_websites_only)); return }
        val priv = tab.isPrivate
        val form = LinearLayout(context).apply { orientation = VERTICAL }
        val insecure = tab.url.startsWith("http://", true) && !UrlPolicy.isLoopback(h)
        form.addView(TextView(context).apply {
            val state = context.getString(if (UrlPolicy.isSecure(tab.url)) R.string.secure_connection else if (insecure) R.string.connection_not_secure else R.string.not_secure)
            text = state + "\n" + h + (if (insecure) "\n" + context.getString(R.string.insecure_note) else "") + (if (priv) "\n" + context.getString(R.string.private_choices_forgotten) else "")
            textSize = 13f; setPadding(0, 0, 0, dp(8)); setTextColor(kit.ink)
        })
        fun row(label: String, options: List<String>, selected: Int, onPick: (Int) -> Unit) {
            val line = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            line.addView(TextView(context).apply { text = label; textSize = 14f; setTextColor(kit.ink) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            line.addView(Spinner(context).apply {
                adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, options); setSelection(selected, false); backgroundTintList = android.content.res.ColorStateList.valueOf(kit.mute)
                onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { if (pos != selected) onPick(pos) }
                    override fun onNothingSelected(p: AdapterView<*>?) {}
                }
            })
            form.addView(line)
        }
        val permNames = Perm.values().map { it.words(context) }
        fun permRow(label: String, key: String, def: Perm, after: () -> Unit = {}) =
            row(label, permNames, sites.perm(h, key, def, priv).ordinal) { sites.setPerm(h, key, Perm.values()[it], priv); after() }
        permRow(context.getString(R.string.camera), SiteStore.CAMERA, Perm.ASK) { policy.forgetMediaChoices(h) }
        permRow(context.getString(R.string.microphone), SiteStore.MIC, Perm.ASK) { policy.forgetMediaChoices(h) }
        permRow(context.getString(R.string.location), SiteStore.LOCATION, Perm.BLOCK)
        permRow(context.getString(R.string.popups_row), SiteStore.POPUPS, Perm.BLOCK) { tab.setPopupsAllowed(sites.perm(h, SiteStore.POPUPS, Perm.BLOCK, priv) == Perm.ALLOW) }
        val d = sites.desktop(h, priv)
        row(context.getString(R.string.desktop_site), listOf(context.getString(if (desktopMode) R.string.default_on else R.string.default_off), context.getString(R.string.on_word), context.getString(R.string.off_word)), when (d) { null -> 0; true -> 1; false -> 2 }) {
            sites.setDesktop(h, when (it) { 1 -> true; 2 -> false; else -> null }, priv)
            val want = sites.desktop(h, priv) ?: desktopMode
            if (want != tab.desktopMode) { tab.setDesktopMode(want); tab.reload() }
            refreshToolbar()
        }
        row(context.getString(R.string.shields_word), ShieldsMode.values().map { it.words(context) }, shields.sites.modeFor(h, priv).ordinal) {
            shields.sites.setMode(h, ShieldsMode.values()[it], priv); tab.setThirdPartyCookies(policy.cookiesAllowed(h, priv)); tab.reload(); refreshToolbar()
        }
        val k = kit
        val title = context.getString(if (insecure) R.string.not_secure else R.string.site_settings)
        val forget = StyledDialog.Btn(context.getString(R.string.forget_site), StyledDialog.Btn.Kind.DANGER) { forgetSite(h) }
        if (insecure) StyledDialog.choices(context, k, title, content = form, buttons = listOf(forget,
            StyledDialog.Btn(context.getString(R.string.try_https)) { tab.loadUrl("https://" + tab.url.substring(7)) }, StyledDialog.Btn(context.getString(R.string.continue_http), StyledDialog.Btn.Kind.DANGER)))
        else StyledDialog.choices(context, k, title, content = form, buttons = listOf(forget, StyledDialog.Btn(context.getString(R.string.done_word), StyledDialog.Btn.Kind.PRIMARY)))
    }
}
