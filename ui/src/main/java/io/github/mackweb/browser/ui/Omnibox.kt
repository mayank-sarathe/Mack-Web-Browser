package io.github.mackweb.browser.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.textclassifier.TextClassifier
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.PopupWindow
import android.widget.TextView
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.AddressPanel
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.OmniboxSuggestionProvider
import io.github.mackweb.browser.engine.PageEntry
import io.github.mackweb.browser.engine.RemoteSuggestions
import io.github.mackweb.browser.engine.Suggestion
import io.github.mackweb.browser.engine.SuggestionSource
import io.github.mackweb.browser.engine.SearchEngine
import io.github.mackweb.browser.engine.SearchEngines
import io.github.mackweb.browser.engine.UrlPolicy
import org.json.JSONObject
import kotlin.math.roundToInt

/** Search-engine query suggestions. Off until the user turns them on in Settings, because every keystroke leaves the device. */
class SearchSuggestionSource(private val search: SearchBook) : SuggestionSource {
    override val id = "search"
    override fun suggest(query: String, limit: Int): List<Suggestion> =
        if (!search.suggestions) emptyList() else search.fetchSuggestions(query).take(limit).map { Suggestion(it) }
}

/** What the omnibox needs from the rest of the chrome. */
interface OmniboxHost {
    val currentTab: EngineTab?
    /** A Guest session is running. */
    val guest: Boolean get() = false
    fun newTab(): EngineTab?
    fun openSearchSettings()
    fun showSitePanel()
    /** The warning icon of a page with a TLS problem was tapped. */
    fun showSecurityIssue() {}
    fun toggleBookmark()
    /** "Switch to tab" in the suggestions. */
    fun switchToTab(id: Int)
    /** A typed `mack://` address: open (or reuse) that internal page's tab. */
    fun openInternal(page: io.github.mackweb.browser.engine.InternalPage, section: String?)
    /** "Voice search" is switched on. */
    val voiceSearchOn: Boolean get() = false
    /** The mic was tapped; [engine] is the one picked for this search, if any. */
    fun startVoiceSearch(engine: SearchEngine?) {}
    /** The device has a camera for the QR scanner. */
    val canScan: Boolean get() = false
    fun scanQr() {}
    /** The active profile's bookmarks and history, for the panel under a focused bar. */
    fun bookmarkedPages(): List<PageEntry> = emptyList()
    fun visitedPages(): List<PageEntry> = emptyList()
}

/** The address bar: text field, security icon, search-engine chip and picker, bookmark star, the panel of a focused bar and the suggestion drop-down. */
@android.annotation.SuppressLint("AppCompatCustomView") // Mack does not use AppCompat
class OmniboxController(
    private val context: Context, private val theme: ChromeTheme, private val search: SearchBook,
    private val provider: OmniboxSuggestionProvider, private val signals: UiSignals, private val host: OmniboxHost,
) {
    private val kit get() = theme.kit
    private val style get() = theme.style
    private fun dp(v: Int) = context.dpPx(v)
    private var root: View? = null
    private var pages: View? = null

    val security = ImageView(context).apply { setPaddingRelative(dp(10), 0, dp(4), 0) }
    /** Phone split layout: the active engine's logo at the left edge of the pill, always there; tap for the quick picker. */
    private val engineLead = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(dp(8), dp(14), dp(8), dp(14)); visibility = View.GONE
        setOnClickListener { showEnginePicker(it) }; announceAs()
    }.localized { contentDescription = context.getString(R.string.section_search) }
    val omnibox = object : EditText(context) {
        /** Touch chrome: one Back press cancels the edit (IME + suggestions) and restores the compact host. */
        override fun onKeyPreIme(keyCode: Int, event: android.view.KeyEvent): Boolean {
            if (keyCode == android.view.KeyEvent.KEYCODE_BACK && compactUnfocused && hasFocus()) {
                if (event.action == android.view.KeyEvent.ACTION_UP) {
                    userEditing = false
                    (context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(windowToken, 0)
                    clearFocus()
                }
                return true
            }
            return super.onKeyPreIme(keyCode, event)
        }

        /**
         * The phone bar at rest never cuts a letter: what does not fit is shortened with an ellipsis, which an editable field cannot
         * do by itself. A long site loses its middle, so the end that says whose it is stays. The text itself is not changed.
         */
        override fun onDraw(canvas: Canvas) {
            val typed = !text.isNullOrEmpty()
            val whole: CharSequence = if (typed) text else hint ?: ""
            val room = (width - compoundPaddingLeft - compoundPaddingRight).toFloat()
            if (!compactUnfocused || hasFocus() || room <= 0 || paint.measureText(whole, 0, whole.length) <= room) return super.onDraw(canvas)
            // Plain text only: given the field's own text, ellipsize copies the field's watchers onto the cut copy, and every draw
            // then counted as typing (the mic vanished, the bar redrew without end and the cut address went to suggestions).
            val cut = TextUtils.ellipsize(whole.toString(), paint, room, if (typed) TextUtils.TruncateAt.MIDDLE else TextUtils.TruncateAt.END)
            paint.color = if (typed) currentTextColor else currentHintTextColor
            canvas.drawText(cut, 0, cut.length, (scrollX + compoundPaddingLeft).toFloat(), baseline.toFloat(), paint)
        }
    }.apply {
        setSingleLine(); background = null; hint = context.getString(R.string.enter_address); textSize = 15f
        inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI
        imeOptions = ADDRESS_IME_OPTIONS
        setSelectAllOnFocus(true)
        setOnEditorActionListener { _, action, event ->
            // A keyboard's Enter arrives twice, down and up. Only the first acts: the second would reload, or open a link just revealed.
            if (event != null && event.action != KeyEvent.ACTION_DOWN) return@setOnEditorActionListener true
            if (action == EditorInfo.IME_ACTION_GO || event?.keyCode == KeyEvent.KEYCODE_ENTER) { if (!activateSelected() && !panel.activate()) submit(); true } else false
        }
    }
    /** The field's own side padding, which the phone bar gives up to the address. */
    private val fieldPadDp = (omnibox.paddingLeft / context.resources.displayMetrics.density).roundToInt()
    /** Phone split layout: the engine logo leads the pill while searching (tap to switch engines) and the hint names the engine. */
    var engineLeading = false
        set(v) { if (field != v) { field = v; if (!v) { engineLead.isVisible = false; security.layoutParams = (security.layoutParams as LayoutParams).apply { width = dp(48); marginEnd = 0 }; security.translationZ = 0f; security.setPadding(dp(14), 0, dp(14), 0) }; refreshEngineUi(); host.currentTab?.let { applyLeading(it) } } }
    private var leadingSearching = false
    /** Phone chrome: show only the site while the bar is not focused; the full address returns on focus. */
    var compactUnfocused = false
        set(v) { if (field != v) { field = v; host.currentTab?.let { showAddress(it); applyLeading(it) } } }
    /** Everything selected, with the caret left at the start: a long address then shows its site name, not its tail. */
    private fun selectAddress() { omnibox.text?.let { omnibox.setSelection(it.length, 0) } }
    private fun showAddress(tab: EngineTab) {
        val blank = tab.url == UrlPolicy.BLANK
        val next = if (blank) "" else io.github.mackweb.browser.engine.AddressDisplay.text(tab.url, compactUnfocused, omniFocused)
        if (omnibox.text.toString() == next) return // setting the same text again would drop the selection while the page loads
        settingText = true; omnibox.textDirection = View.TEXT_DIRECTION_LTR; omnibox.setText(next); settingText = false // an address reads left to right
        if (omniFocused && !userEditing) selectAddress()
    }
    private fun defaultHint(tab: EngineTab? = host.currentTab): String {
        val private = tab?.isPrivate == true
        // The phone bar shows the engine's logo already, and has no room for its name beside the mic.
        return context.getString(
            if (engineLeading) (if (private) R.string.type_url_private else R.string.type_url)
            else (if (private) R.string.enter_address_private else R.string.enter_address),
        )
    }
    private var chipEngine: SearchEngine? = null
    private val engineChip = TextView(context).apply {
        visibility = View.GONE; textSize = 12f; setTextColor(Color.WHITE); setTypeface(typeface, android.graphics.Typeface.BOLD); gravity = Gravity.CENTER
        setPaddingRelative(dp(10), 0, dp(8), 0); announceAs()
    }.localized { contentDescription = context.getString(R.string.chip_remove) }
    private val engineButton = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(dp(12), dp(12), dp(12), dp(12)); visibility = View.GONE
        setOnClickListener { showEnginePicker(it) }; announceAs()
    }.localized { contentDescription = context.getString(R.string.section_search) }
    val star = toolButton(context, kit, R.drawable.ic_star_outline, "") { host.toggleBookmark() }.localized { contentDescription = context.getString(R.string.bookmark_this_page) }.apply { setPadding(dp(14), dp(14), dp(14), dp(14)) }
    private val micButton: ImageView = entryButton("") { voiceSearch() }.localized { contentDescription = context.getString(R.string.voice_search) }
    private val scanButton = entryButton("") { dismissEdit(); host.scanQr() }.localized { contentDescription = context.getString(R.string.scan_qr) }
    /** The current page, what was copied and the user's sites, while the focused bar has not been typed in. Placed in the page area by the chrome. */
    val panel: AddressPanelView = AddressPanelView(context, theme, object : AddressPanelView.Actions {
        override fun share(page: AddressPanel.CurrentPage) { closePanel(); sharePage(context, page.url, page.title) }
        override fun copy(page: AddressPanel.CurrentPage) { clipboard().setPrimaryClip(ClipData.newPlainText("Link", page.url)); closePanel(); signals.toast(context.getString(R.string.link_copied)) }
        override fun edit(page: AddressPanel.CurrentPage) = editAddress(page.url)
        override fun open(site: AddressPanel.Site) = openFromPanel(site.url, site.url)
        override fun copiedText(): String? = runCatching { clipboard().primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.trim() }.getOrNull()
        /** An address opens and anything else is searched; never a `mack://` page. */
        override fun openCopied(text: String) { io.github.mackweb.browser.engine.IncomingIntent.target(io.github.mackweb.browser.engine.IncomingIntent.Source.SEARCH.name, text, search.default, search.all())?.let { openFromPanel(text, it) } }
        override fun dismiss() = closePanel()
    })
    /** The bar was focused by the browser and not by the user (an empty tab with a keyboard attached): the panel would cover the Start Page. */
    private var quiet = false
    /** The bar gained or lost the focus. */
    var onEditingChanged: (Boolean) -> Unit = {}
    private var suggestPop: PopupWindow? = null
    private var suggestJob: Runnable? = null
    var userEditing = false
        private set
    private var settingText = false
    private var omniFocused = false
    private var omniBg: ChromeStyle.OmniBackground? = null

    val omniWrap = GestureLinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        // 48 dp to touch, each way. On the phone the pill is drawn [PILL_START_DP] in from this row's start and the lock reaches
        // over the start of the address, so the two icons before the address are full targets and still look close together.
        addView(engineLead, LayoutParams(dp(48), dp(48)))
        addView(security, LayoutParams(dp(48), dp(48)))
        addView(engineChip, LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)).apply { marginEnd = dp(6) })
        addView(omnibox, LayoutParams(0, dp(48), 1f))
        addView(engineButton, LayoutParams(dp(48), dp(48)))
        addView(micButton, LayoutParams(dp(48), dp(48)))
        addView(scanButton, LayoutParams(dp(48), dp(48)))
        addView(star, LayoutParams(dp(48), dp(48)))
    }

    init {
        security.announceAs()
        security.setOnClickListener { if (host.currentTab?.securityIssue != null) host.showSecurityIssue() else host.showSitePanel() }
        omnibox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!settingText) { userEditing = true; quiet = false; omnibox.textDirection = View.TEXT_DIRECTION_FIRST_STRONG }
                showEntryButtons()
                if (settingText) return
                host.currentTab?.let { applyLeading(it) }; refreshPanel()
                SearchEngines.chipTrigger(s?.toString().orEmpty(), search.all())?.let { e ->
                    settingText = true; s?.clear(); settingText = false; setChip(e); return
                }
                scheduleSuggestions(s?.toString().orEmpty())
            }
        })
        omnibox.setOnKeyListener { _, code, ev ->
            if (ev.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when {
                code == KeyEvent.KEYCODE_DEL && chipEngine != null && omnibox.text.isNullOrEmpty() -> { setChip(null); true }
                code == KeyEvent.KEYCODE_DPAD_DOWN && suggestPop?.isShowing == true -> { moveSelection(+1); true }
                code == KeyEvent.KEYCODE_DPAD_UP && suggestPop?.isShowing == true -> { moveSelection(-1); true }
                code == KeyEvent.KEYCODE_DPAD_DOWN && panel.showing -> { panel.move(+1); true }
                code == KeyEvent.KEYCODE_DPAD_UP && panel.showing -> { panel.move(-1); true }
                // Left and Right move the caret until something in the panel is highlighted, then they move along it.
                code == KeyEvent.KEYCODE_DPAD_LEFT && panel.hasSelection -> { panel.move(-1); true }
                code == KeyEvent.KEYCODE_DPAD_RIGHT && panel.hasSelection -> { panel.move(+1); true }
                code == KeyEvent.KEYCODE_TAB && suggestPop?.isShowing == true && !ev.isShiftPressed -> { completeSelected(); true }
                else -> false
            }
        }
        search.onChange = { refreshEngineUi() }
        omnibox.setOnFocusChangeListener { _, focused ->
            if (!focused) { userEditing = false; quiet = false; suggestPop?.dismiss(); omnibox.setSelection(0) }
            omniFocused = focused
            if (focused) io.github.mackweb.browser.engine.Preconnect.target(io.github.mackweb.browser.engine.Preconnect.Trigger.OMNIBOX_FOCUS, null, search.default.template)?.let { host.currentTab?.preconnect(it) }
            if (compactUnfocused && !(focused && userEditing)) host.currentTab?.let { showAddress(it) }
            // A tap selects the whole address, so typing replaces it. Posted: the tap that gave the focus places its caret after this.
            if (focused && !userEditing) omnibox.post { if (!userEditing) selectAddress() }
            refreshEngineUi(); applyBackground(); host.currentTab?.let { applyLeading(it) }
            showEntryButtons(); applyKeyboardLearning()
            onEditingChanged(focused); refreshPanel()
        }
        // A tap on a bar the browser focused by itself asks for the panel.
        omnibox.setOnClickListener { if (quiet) { quiet = false; refreshPanel() } }
        restyle()
    }

    /** Gives the controller the two views its pop-ups anchor to. Called once, after the chrome exists. */
    fun attach(root: View, pages: View) { this.root = root; this.pages = pages }

    fun restyle() {
        omnibox.setTextColor(kit.ink); omnibox.setHintTextColor(kit.faint)
        tintToolButton(star, kit)
        micButton.setImageDrawable(Icons.get("mic", kit.ink)); scanButton.setImageDrawable(Icons.get("qr", kit.ink))
        applyBackground()
        if (chipEngine == null) omnibox.hint = defaultHint()
        panel.restyle()
    }

    /** Phone chrome draws a full pill (24 dp corners); desktop keeps its style's own radius. */
    var pill = false
        set(v) { if (field != v) { field = v; applyBackground() } }

    fun applyBackground() {
        val b = style.omniBackground(omniWrap, omniFocused, if (pill) 24f else null)
        // The row is always 48 dp to touch; the pill is drawn 40 dp high, 44 on the phone, and fills the row while it is edited.
        omniBg = b; omniWrap.insetBackground(b.drawable, dp(if (omniFocused) 0 else if (pill) 2 else 4), startExtra = if (pill) dp(PILL_START_DP) else 0)
        b.setProgress(host.currentTab?.progress ?: 0)
    }

    fun focus() {
        quiet = false
        // Asked for again while it has the focus (Ctrl+L, the search button): select everything, so typing replaces the old text.
        val had = omnibox.hasFocus()
        omnibox.requestFocus()
        if (had) selectAddress()
        refreshPanel()
    }
    /** Focus given by the browser itself: the caret and the keyboard's keys go to the bar, and the page stays in view. */
    fun focusQuietly() { quiet = true; panel.hide(); omnibox.requestFocus() }
    fun blur() { omnibox.clearFocus() }
    val hasFocus get() = omnibox.hasFocus()
    /** Minimum width the address text needs: the budget never squeezes the field below this. */
    /** Width of the buttons inside the phone pill: Shields plus Reload, or Shields alone while idle Reload is hidden. */
    var pillButtonsDp = 96
    fun minWidthPx(): Int {
        // The phone pill shows the bare domain and carries Reload and Shields inside it; the desktop bar shows the path and keeps them outside.
        val sample = if (compactUnfocused) "github.com" else "https://www.example.com/path"
        return (omnibox.paint.measureText(sample) + dp(if (compactUnfocused) 32 else 48) + (if (engineLeading) dp(if (compactUnfocused) 36 else 48) else 0)).toInt() + dp(12) + (if (pill) dp(pillButtonsDp) else 0)
    }
    fun dismissSuggestions() { suggestPop?.dismiss() }

    /** Shows the tab's address, progress, lock and star. [force] replaces text the user is typing. */
    fun render(tab: EngineTab, bookmarked: Boolean, force: Boolean) {
        omniBg?.setProgress(tab.progress)
        val blank = tab.url == UrlPolicy.BLANK
        val internal = io.github.mackweb.browser.engine.InternalPage.isInternal(tab.url)
        val secure = UrlPolicy.isSecure(tab.url) && !tab.isErrorPage
        applyLeading(tab)
        star.setImageResource(if (bookmarked) R.drawable.ic_star else R.drawable.ic_star_outline)
        star.imageTintList = ColorStateList.valueOf(if (bookmarked) kit.accent else kit.ink)
        star.isEnabled = !blank && !internal && !tab.isErrorPage; star.alpha = if (star.isEnabled) 1f else .35f
        if (force || !userEditing) { if (chipEngine != null) setChip(null); showAddress(tab); userEditing = false }
        if (chipEngine == null) defaultHint(tab).let { if (omnibox.hint?.toString() != it) omnibox.hint = it }
        showEntryButtons(); applyKeyboardLearning(tab); refreshPanel()
    }

    /** In a private tab or a Guest session nothing typed here leaves the device as a query or is learnt by the keyboard. */
    private fun typingPrivately(tab: EngineTab? = host.currentTab) = !RemoteSuggestions.allowed(tab?.isPrivate == true, host.guest)

    /** Asks the keyboard not to learn from what is typed while [typingPrivately]; an open keyboard is told at once. */
    private fun applyKeyboardLearning(tab: EngineTab? = host.currentTab) {
        val options = if (typingPrivately(tab)) ADDRESS_IME_OPTIONS or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else ADDRESS_IME_OPTIONS
        if (omnibox.imeOptions == options) return
        omnibox.imeOptions = options
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).restartInput(omnibox)
    }

    private fun entryButton(description: String, onClick: () -> Unit) = ImageView(context).apply {
        contentDescription = description; background = pressFeedback(context); isFocusable = true; visibility = View.GONE
        setPadding(dp(12), dp(12), dp(12), dp(12)); setOnClickListener { onClick() }
    }

    /** The mic and the QR scanner: only while nothing has been typed. The scanner needs the bar focused; the mic is always there. */
    private fun showEntryButtons() {
        // "Empty" means untyped: the page's own address, selected when the bar is tapped, does not count.
        val empty = !userEditing || omnibox.text.isNullOrEmpty()
        micButton.isVisible = io.github.mackweb.browser.engine.VoiceSearch.micOffered(host.voiceSearchOn, empty, host.currentTab?.isPrivate != false)
        scanButton.isVisible = io.github.mackweb.browser.engine.VoiceSearch.scanOffered(omniFocused, empty, host.canScan)
    }

    /**
     * The icon at the start of the address bar: a magnifier while this is a search (empty Home tab, or the user is typing) with the active
     * engine's logo at the end; the lock on a loaded page. Nothing on browser pages.
     */
    private fun applyLeading(tab: EngineTab) {
        val blank = tab.url == UrlPolicy.BLANK
        val internal = io.github.mackweb.browser.engine.InternalPage.isInternal(tab.url)
        val searching = blank || (userEditing && omniFocused)
        val secure = UrlPolicy.isSecure(tab.url) && !tab.isErrorPage
        leadingSearching = searching
        if (engineLeading) { applyPhoneLeading(tab, searching); return }
        val kind = io.github.mackweb.browser.engine.ConnectionSecurity.classify(tab.url, tab.isErrorPage, tab.securityIssue)
        security.isVisible = searching || kind != io.github.mackweb.browser.engine.ConnectionSecurity.NONE
        if (blank && tab.isPrivate) { showPrivateMark(); engineButton.isVisible = true; return }
        if (searching && engineLeading) {
            val d = search.default
            security.setImageDrawable(kit.engineDrawable(d) ?: Icons.get("search", kit.mute)); security.clearColorFilter(); security.contentDescription = context.getString(R.string.engine_tap_change, d.name)
        } else if (searching) {
            security.setImageDrawable(Icons.get("search", kit.mute)); security.clearColorFilter(); security.contentDescription = context.getString(R.string.search_word)
        } else {
            drawSecurity(kind)
        }
        engineButton.isVisible = (searching || omniFocused) && !engineLeading
    }

    /** `[engine logo] [security icon] address`: the logo is live (refreshEngineUi), the icon comes from [ConnectionSecurity]. */
    private fun applyPhoneLeading(tab: EngineTab, searching: Boolean) {
        val d = search.default
        engineLead.isVisible = true
        engineLead.setImageDrawable(kit.engineDrawable(d) ?: Icons.get("search", kit.mute)); engineLead.contentDescription = context.getString(R.string.engine_tap_change, d.name)
        engineButton.isVisible = false
        val kind = io.github.mackweb.browser.engine.ConnectionSecurity.classify(tab.url, tab.isErrorPage, tab.securityIssue)
        // Both are 48 dp wide. On the phone the logo's extra width is the space before the pill, and the lock reaches only
        // [LOCK_OVERLAP_DP] over the address (drawn above it): less than a letter, so a tap on the address still edits it.
        val compact = compactUnfocused
        engineLead.setPaddingRelative(dp(if (compact) 8 + PILL_START_DP else 14), dp(14), dp(if (compact) 8 else 14), dp(14))
        security.setPaddingRelative(dp(if (compact) 9 else 15), 0, dp(if (compact) 21 else 15), 0)
        security.layoutParams = (security.layoutParams as LayoutParams).apply { width = dp(48); marginEnd = dp(if (compact) -LOCK_OVERLAP_DP else 0) }
        security.translationZ = if (compact) 1f else 0f
        val pad = dp(if (compact) 0 else fieldPadDp)
        omnibox.setPadding(pad, omnibox.paddingTop, pad, omnibox.paddingBottom)
        if (tab.url == UrlPolicy.BLANK && tab.isPrivate) { showPrivateMark(); return }
        if (searching || kind == io.github.mackweb.browser.engine.ConnectionSecurity.NONE) { security.isVisible = false; return }
        security.isVisible = true
        drawSecurity(kind)
    }

    /** A new private tab's address bar says so. */
    private fun showPrivateMark() {
        security.isVisible = true; security.clearColorFilter()
        security.setImageDrawable(Icons.get("private", kit.mute)); security.contentDescription = context.getString(R.string.private_tab)
    }

    /** The icon for [kind]: a lock for valid https, a red open lock for a certificate problem, a circled (i) for http and for neutral or Mack pages (never a lock there). */
    private fun drawSecurity(kind: io.github.mackweb.browser.engine.ConnectionSecurity) {
        security.clearColorFilter()
        when (kind.glyph) {
            io.github.mackweb.browser.engine.SecurityGlyph.LOCK -> { security.setImageResource(R.drawable.ic_lock); security.setColorFilter(kit.ok) }
            io.github.mackweb.browser.engine.SecurityGlyph.LOCK_OPEN -> { security.setImageResource(R.drawable.ic_lock_open); security.setColorFilter(kit.danger) }
            io.github.mackweb.browser.engine.SecurityGlyph.INFO -> security.setImageDrawable(Icons.get("info", if (kind == io.github.mackweb.browser.engine.ConnectionSecurity.NOT_SECURE) kit.warn else kit.mute))
            io.github.mackweb.browser.engine.SecurityGlyph.NONE -> security.isVisible = false
        }
        security.contentDescription = kind.words(context)
    }

    /** Leaves edit mode: no selection block, no keyboard, no suggestions; the unfocused text comes back. */
    fun dismissEdit() {
        userEditing = false
        suggestPop?.dismiss()
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(omnibox.windowToken, 0)
        omnibox.clearFocus(); omnibox.setSelection(0)
    }

    private fun submit() {
        val raw = omnibox.text.toString()
        if (raw.isBlank()) return // an empty Enter is not a request to leave the page
        val tab = host.currentTab ?: host.newTab() ?: return
        val url = chipEngine?.let { e -> raw.trim().takeIf { it.isNotEmpty() }?.let { e.urlFor(it) } } ?: UrlPolicy.resolveInput(raw, search.default, search.all())
        setChip(null); suggestPop?.dismiss()
        val internalPage = io.github.mackweb.browser.engine.InternalPage.parse(url)
        if (internalPage != null) host.openInternal(internalPage, io.github.mackweb.browser.engine.InternalPage.section(url)) else if (io.github.mackweb.browser.engine.HttpsOnly.isBareHost(raw, url)) tab.loadTypedHost(url) else tab.loadUrl(io.github.mackweb.browser.engine.HttpsOnly.keepTypedHttp(raw, url))
        userEditing = false
        omnibox.clearFocus()
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(omnibox.windowToken, 0)
        tab.view.requestFocus()
    }

    private fun setChip(e: SearchEngine?) {
        chipEngine = e
        engineChip.isVisible = e != null
        if (e != null) {
            engineChip.text = "${e.name} \u00B7 ${e.keyword}"; engineChip.setTextColor(kit.ink); engineChip.insetBackground(kit.shape(kit.surfacePill, dp(13)), dp(11)); omnibox.hint = context.getString(R.string.search_named, e.name)
            engineChip.compoundDrawablePadding = dp(6)
            kit.engineDrawable(e)?.let { d -> d.setBounds(0, 0, dp(18), dp(18)); engineChip.setCompoundDrawablesRelative(d, null, null, null) } ?: engineChip.setCompoundDrawablesRelative(null, null, null, null)
        } else omnibox.hint = defaultHint()
        engineChip.setOnClickListener { setChip(null) }
        refreshPanel()
    }

    fun refreshEngineUi() {
        val d = search.default
        engineLead.setImageDrawable(kit.engineDrawable(d) ?: Icons.get("search", kit.mute))
        engineButton.setImageDrawable(kit.engineDrawable(d) ?: Icons.get("search", kit.mute)); engineButton.contentDescription = context.getString(R.string.engine_named, d.name)
        if (chipEngine == null) omnibox.hint = defaultHint()
        host.currentTab?.let { applyLeading(it) }
        host.currentTab?.takeIf { it.url == UrlPolicy.BLANK }?.postToPage(PrefKeys.HOME_BRIDGE, JSONObject().put("type", "engine").put("engine", engineJson()).toString())
    }

    fun engineJson(): JSONObject = search.default.let { e ->
        val host = Regex("^https?://([^/?#:]+)").find(e.template)?.groupValues?.get(1).orEmpty()
        JSONObject().put("name", e.name).put("color", String.format("#%06x", e.color and 0xFFFFFF)).put("keyword", e.keyword)
            .put("img", (if (e.builtIn) BrandIcons.dataUrl(context, e.id) else null) ?: JSONObject.NULL)
            .put("icon", if (e.builtIn) JSONObject.NULL else FaviconStore.shared?.also { it.request(host.removePrefix("www.")) }?.dataUrl(host.removePrefix("www.")) ?: JSONObject.NULL)
    }

    fun showEnginePicker(anchor: View) {
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(6), dp(6), dp(6)) }
        lateinit var pw: PopupWindow
        search.all().forEach { e ->
            val on = e.id == search.defaultId
            col.addView(kit.row(kit.engineIcon(e, 26),
                e.name, e.keyword, if (on) kit.icon("check", kit.accent, 18) else null) { search.defaultId = e.id; pw.dismiss() })
        }
        col.addView(kit.hairline())
        col.addView(kit.row(kit.icon("settings", kit.mute, 20), context.getString(R.string.engine_settings), null, null) { pw.dismiss(); host.openSearchSettings() })
        val r = root ?: return
        val card = CappedScroll(context).apply { addView(col); maxHeightPx = (r.height * .8f).toInt(); background = kit.popover(); clipToOutline = true; outlineProvider = android.view.ViewOutlineProvider.BACKGROUND }
        pw = PopupWindow(card, minOf(dp(300), (r.width * .92f).toInt()), ViewGroup.LayoutParams.WRAP_CONTENT, true)
        pw.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)); pw.elevation = dp(14).toFloat(); pw.isOutsideTouchable = true
        if (anchor === pages) pw.showAtLocation(r, Gravity.CENTER_HORIZONTAL or Gravity.TOP, 0, dp(200)) else pw.showAsDropDown(anchor, 0, dp(6), Gravity.END)
        kit.animateIn(card)
    }

    private fun scheduleSuggestions(text: String) {
        suggestJob?.let { signals.ui.removeCallbacks(it) }
        val atKeyword = text.startsWith("@") && !text.contains(' ')
        if (chipEngine == null && text.length < 2 && !atKeyword || text.isBlank() || text.contains("://")) { suggestPop?.dismiss(); return }
        val typedPrivately = typingPrivately() // of the tab it was typed in: another one may be in front when the job runs
        val job = Runnable {
            provider.prepare() // snapshots open tabs on the main thread
            val remote = !typedPrivately && !typingPrivately()
            Thread {
                val list = runCatching { provider.suggest(text.trim(), MAX_SUGGESTIONS, remoteAllowed = remote) }.getOrDefault(emptyList())
                signals.ui.post { if (omnibox.hasFocus() && omnibox.text.toString() == text) showSuggestions(list) }
            }.start()
        }
        suggestJob = job; signals.ui.postDelayed(job, 180)
    }

    // ---- the drop-down: rows, keyboard selection ----
    private var items: List<Suggestion> = emptyList()
    private var rowViews: List<View> = emptyList()
    private var selected = -1

    private fun choose(s: Suggestion) {
        suggestPop?.dismiss()
        when {
            s.kind == Suggestion.Kind.TAB && s.tabId != null -> { userEditing = false; omnibox.clearFocus(); host.switchToTab(s.tabId!!) }
            s.kind == Suggestion.Kind.ENGINE -> search.all().firstOrNull { it.id == s.engineId }?.let { e -> settingText = true; omnibox.setText(""); settingText = false; setChip(e) }
            s.url != null -> { userEditing = false; host.currentTab?.loadUrl(s.url!!); omnibox.clearFocus(); host.currentTab?.view?.requestFocus() }
            else -> { omnibox.setText(s.text); submit() }
        }
    }

    private fun moveSelection(step: Int) {
        if (items.isEmpty()) return
        selected = if (selected < 0) (if (step > 0) 0 else items.lastIndex) else (selected + step).mod(items.size)
        paintSelection()
    }

    private fun paintSelection() {
        rowViews.forEachIndexed { i, v -> v.background = if (i == selected) kit.shape(kit.accentSoft, kit.dp(8)) else null }
    }

    /** Enter with a highlighted row opens it. Returns false when nothing is highlighted (the typed text is submitted). */
    private fun activateSelected(): Boolean {
        val s = items.getOrNull(selected)?.takeIf { suggestPop?.isShowing == true } ?: return false
        choose(s); return true
    }

    /** Tab copies the highlighted (or first) row into the field for further editing. */
    private fun completeSelected() {
        val s = items.getOrNull(if (selected >= 0) selected else 0) ?: return
        val t = s.url ?: s.text
        settingText = true; omnibox.setText(t); omnibox.setSelection(t.length); settingText = false
    }

    /** Esc and Back: closes the drop-down, or the panel of a bar not typed in. Returns true when one was open. */
    fun dismissIfShowing(): Boolean {
        if (suggestPop?.isShowing == true) { suggestPop?.dismiss(); return true }
        if (panel.showing) { closePanel(); return true }
        return false
    }

    // ---- the panel of a focused bar that has not been typed in ----

    private fun clipboard() = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    /** Shows, redraws or closes the panel of a focused bar, as things stand now. */
    fun refreshPanel() {
        val tab = host.currentTab
        if (tab == null || quiet || !AddressPanel.shown(omniFocused, userEditing, omnibox.text.isNullOrEmpty(), chipEngine != null)) { panel.hide(); return }
        val clip = clipDescription()
        val content = AddressPanel.content(tab.url, tab.title, tab.isPrivate, clipOffer(clip), host::bookmarkedPages, host::visitedPages, clip?.timestamp ?: 0L)
        panel.show(content, omniWrap, tab.favicon, typingPrivately(tab), startInset = if (pill) dp(PILL_START_DP) else 0)
    }

    /** What kind of thing is on the clipboard. Asking this reads nothing from it, so Android shows no paste notice. */
    private fun clipDescription(): ClipDescription? = runCatching { clipboard().primaryClipDescription }.getOrNull()

    private fun clipOffer(d: ClipDescription?): AddressPanel.Clip? {
        if (d == null) return null
        val score = if (android.os.Build.VERSION.SDK_INT >= 31 && d.classificationStatus == ClipDescription.CLASSIFICATION_COMPLETE) d.getConfidenceScore(TextClassifier.TYPE_URL) else null
        return AddressPanel.clip(d.hasMimeType("text/*"), d.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true, score)
    }

    /** Leaves the bar as it was found; the page is not touched. */
    private fun closePanel() {
        dismissEdit()
        host.currentTab?.let { showAddress(it) }
        // With a keyboard attached Android may hand the focus straight back to the bar.
        if (omnibox.hasFocus()) { quiet = true; panel.hide() }
    }

    /** "Edit": the whole address in the bar, the caret at its end. */
    private fun editAddress(url: String) {
        userEditing = true
        settingText = true; omnibox.setText(url); omnibox.setSelection(omnibox.length()); settingText = false
        host.currentTab?.let { applyLeading(it) }; showEntryButtons(); refreshPanel()
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(omnibox, 0)
    }

    /** The mic, here or on the start page: what is said is searched or opened by the device's voice search. */
    fun voiceSearch() {
        val engine = chipEngine
        setChip(null); dismissEdit(); host.startVoiceSearch(engine)
    }

    private fun openFromPanel(typed: String, url: String) {
        val tab = host.currentTab ?: host.newTab() ?: return
        dismissEdit()
        if (io.github.mackweb.browser.engine.HttpsOnly.isBareHost(typed, url)) tab.loadTypedHost(url) else tab.loadUrl(url)
        tab.view.requestFocus()
    }

    private fun showSuggestions(list: List<Suggestion>) {
        suggestPop?.dismiss()
        items = list; selected = -1
        if (list.isEmpty()) return
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(6), dp(6), dp(6)) }
        val views = ArrayList<View>()
        list.forEach { s ->
            val icon = when (s.kind) { Suggestion.Kind.HISTORY -> "history"; Suggestion.Kind.BOOKMARK -> "star"; Suggestion.Kind.TAB -> "tab"; Suggestion.Kind.ENGINE -> "search"; else -> "search" }
            val tint = if (s.kind == Suggestion.Kind.BOOKMARK) kit.accent else kit.mute
            val pill: View? = when (s.kind) {
                Suggestion.Kind.TAB -> kit.badge(context.getString(R.string.switch_to_tab), kit.accent, kit.accentSoft)
                Suggestion.Kind.ENGINE -> kit.badge(context.getString(R.string.section_search), kit.mute, kit.surfacePill)
                else -> null
            }
            val r = kit.row(kit.icon(icon, tint, 18), s.text, s.subtitle, pill) { choose(s) }
            views += r; col.addView(r)
        }
        rowViews = views
        col.background = kit.popover()
        // As wide as the pill that is drawn, which on the phone starts inside the row.
        val inset = if (pill) dp(PILL_START_DP) else 0
        val rtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val pw = PopupWindow(col, omniWrap.width - inset, ViewGroup.LayoutParams.WRAP_CONTENT, false)
        pw.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)); pw.elevation = dp(10).toFloat()
        suggestPop = pw
        pw.showAsDropDown(omniWrap, if (rtl) -inset else inset, dp(4))
    }

    companion object {
        /** Phone chrome: how far in from the start of [omniWrap] the pill is drawn. The bar gives up as much side space. */
        const val PILL_START_DP = 12
        private const val LOCK_OVERLAP_DP = 6
        private const val MAX_SUGGESTIONS = 8
        private const val ADDRESS_IME_OPTIONS = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
    }
}
