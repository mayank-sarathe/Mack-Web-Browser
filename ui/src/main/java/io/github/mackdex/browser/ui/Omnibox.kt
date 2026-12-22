package io.github.mackdex.browser.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.PopupWindow
import android.widget.TextView
import androidx.core.view.isVisible
import io.github.mackdex.browser.engine.EngineTab
import io.github.mackdex.browser.engine.SearchEngine
import io.github.mackdex.browser.engine.SearchEngines
import io.github.mackdex.browser.engine.UrlPolicy
import org.json.JSONObject

/** One line in the omnibox drop-down. A [url] opens directly; otherwise [text] is searched or resolved like typed text. */
data class Suggestion(val text: String, val subtitle: String? = null, val kind: Kind = Kind.SEARCH, val url: String? = null) {
    enum class Kind { SEARCH, HISTORY, BOOKMARK, TAB, URL }
}

/** A provider of omnibox suggestions. Called off the main thread, so it may block (the search source goes to the network). */
interface SuggestionSource {
    val id: String
    fun suggest(query: String, limit: Int): List<Suggestion>
}

/** Search-engine query suggestions. Off until the user turns them on in Settings, because every keystroke leaves the device. */
class SearchSuggestionSource(private val search: SearchBook) : SuggestionSource {
    override val id = "search"
    override fun suggest(query: String, limit: Int): List<Suggestion> =
        if (!search.suggestions) emptyList() else search.fetchSuggestions(query).take(limit).map { Suggestion(it) }
}

/** What the omnibox needs from the rest of the chrome. */
interface OmniboxHost {
    val currentTab: EngineTab?
    fun newTab(): EngineTab?
    fun openSearchSettings()
    fun showSitePanel()
    fun toggleBookmark()
}

/** The address bar: text field, security icon, search-engine chip and picker, bookmark star, and the suggestion drop-down. */
class OmniboxController(
    private val context: Context, private val theme: ChromeTheme, private val search: SearchBook,
    private val sources: List<SuggestionSource>, private val signals: UiSignals, private val host: OmniboxHost,
) {
    private val kit get() = theme.kit
    private val style get() = theme.style
    private fun dp(v: Int) = context.dpPx(v)
    private var root: View? = null
    private var pages: View? = null

    val security = ImageView(context).apply { setPadding(dp(10), 0, dp(4), 0) }
    val omnibox = EditText(context).apply {
        setSingleLine(); background = null; hint = "Search or enter address"; textSize = 15f
        inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI
        imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setSelectAllOnFocus(true)
        setOnEditorActionListener { _, action, event ->
            if (action == EditorInfo.IME_ACTION_GO || event?.keyCode == KeyEvent.KEYCODE_ENTER) { submit(); true } else false
        }
    }
    private var chipEngine: SearchEngine? = null
    private val engineChip = TextView(context).apply {
        visibility = View.GONE; textSize = 12f; setTextColor(Color.WHITE); setTypeface(typeface, android.graphics.Typeface.BOLD); gravity = Gravity.CENTER
        setPadding(dp(10), 0, dp(8), 0); contentDescription = "Search engine for this search. Tap to remove."
    }
    private val engineButton = TextView(context).apply {
        gravity = Gravity.CENTER; textSize = 11f; setTextColor(Color.WHITE); setTypeface(typeface, android.graphics.Typeface.BOLD); visibility = View.GONE
        contentDescription = "Search engine"; setOnClickListener { showEnginePicker(it) }
    }
    val star = toolButton(context, kit, R.drawable.ic_star_outline, "Bookmark this page") { host.toggleBookmark() }
    private var suggestPop: PopupWindow? = null
    private var suggestJob: Runnable? = null
    var userEditing = false
        private set
    private var settingText = false
    private var omniFocused = false
    private var omniBg: ChromeStyle.OmniBackground? = null

    val omniWrap = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(security, LayoutParams(dp(34), dp(40)))
        addView(engineChip, LayoutParams(LayoutParams.WRAP_CONTENT, dp(26)).apply { marginEnd = dp(6) })
        addView(omnibox, LayoutParams(0, dp(40), 1f))
        addView(engineButton, LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(4) })
        addView(star, LayoutParams(dp(36), dp(36)))
    }

    init {
        security.setOnClickListener { host.showSitePanel() }
        omnibox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (settingText) return
                userEditing = true
                SearchEngines.chipTrigger(s?.toString().orEmpty(), search.all())?.let { e ->
                    settingText = true; s?.clear(); settingText = false; setChip(e); return
                }
                scheduleSuggestions(s?.toString().orEmpty())
            }
        })
        omnibox.setOnKeyListener { _, code, ev -> if (code == KeyEvent.KEYCODE_DEL && ev.action == KeyEvent.ACTION_DOWN && chipEngine != null && omnibox.text.isNullOrEmpty()) { setChip(null); true } else false }
        search.onChange = { refreshEngineUi() }
        omnibox.setOnFocusChangeListener { _, focused ->
            if (!focused) { userEditing = false; suggestPop?.dismiss() }
            omniFocused = focused; engineButton.isVisible = focused; refreshEngineUi(); applyBackground()
        }
        restyle()
    }

    /** Gives the controller the two views its pop-ups anchor to. Called once, after the chrome exists. */
    fun attach(root: View, pages: View) { this.root = root; this.pages = pages }

    fun restyle() {
        omnibox.setTextColor(kit.ink); omnibox.setHintTextColor(kit.faint)
        tintToolButton(star, kit)
        applyBackground()
    }

    fun applyBackground() {
        val b = style.omniBackground(omniWrap, omniFocused)
        omniBg = b; omniWrap.background = b.drawable
        b.setProgress(host.currentTab?.progress ?: 0)
    }

    fun focus() { omnibox.requestFocus() }
    fun blur() { omnibox.clearFocus() }
    val hasFocus get() = omnibox.hasFocus()
    /** Minimum width the address text needs: the budget never squeezes the field below this. */
    fun minWidthPx(): Int = (omnibox.paint.measureText("https://www.example.com/path") + (security.layoutParams?.width ?: dp(34))).toInt() + dp(12)
    fun dismissSuggestions() { suggestPop?.dismiss() }

    /** Shows the tab's address, progress, lock and star. [force] replaces text the user is typing. */
    fun render(tab: EngineTab, bookmarked: Boolean, force: Boolean) {
        omniBg?.setProgress(tab.progress)
        val blank = tab.url == UrlPolicy.BLANK
        val secure = UrlPolicy.isSecure(tab.url) && !tab.isErrorPage
        security.isVisible = !blank
        security.setImageResource(if (secure) R.drawable.ic_lock else R.drawable.ic_lock_open)
        security.contentDescription = if (secure) "Secure connection (HTTPS)" else "Not secure or unavailable"
        security.setColorFilter(if (secure) kit.ok else kit.warn)
        star.setImageResource(if (bookmarked) R.drawable.ic_star else R.drawable.ic_star_outline)
        star.imageTintList = ColorStateList.valueOf(if (bookmarked) kit.accent else kit.ink)
        star.isEnabled = !blank && !tab.isErrorPage; star.alpha = if (star.isEnabled) 1f else .35f
        if (force || !userEditing) { if (chipEngine != null) setChip(null); settingText = true; omnibox.setText(if (blank) "" else tab.url); settingText = false; userEditing = false }
    }

    private fun submit() {
        val tab = host.currentTab ?: host.newTab() ?: return
        val raw = omnibox.text.toString()
        val url = chipEngine?.let { e -> raw.trim().takeIf { it.isNotEmpty() }?.let { e.urlFor(it) } } ?: UrlPolicy.resolveInput(raw, search.default, search.all())
        setChip(null); suggestPop?.dismiss()
        tab.loadUrl(url)
        userEditing = false
        omnibox.clearFocus()
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(omnibox.windowToken, 0)
        tab.view.requestFocus()
    }

    private fun setChip(e: SearchEngine?) {
        chipEngine = e
        engineChip.isVisible = e != null
        if (e != null) { engineChip.text = "Search ${e.name}"; engineChip.background = kit.shape(e.color, dp(13)); omnibox.hint = "Search ${e.name}" } else omnibox.hint = "Search or enter address"
        engineChip.setOnClickListener { setChip(null) }
    }

    fun refreshEngineUi() {
        val d = search.default
        engineButton.text = d.name.take(1).uppercase(); engineButton.background = kit.shape(d.color, dp(13)); engineButton.contentDescription = "Search engine: ${d.name}"
        host.currentTab?.takeIf { it.url == UrlPolicy.BLANK }?.postToPage(PrefKeys.HOME_BRIDGE, JSONObject().put("type", "engine").put("engine", engineJson()).toString())
    }

    fun engineJson(): JSONObject = search.default.let { JSONObject().put("name", it.name).put("color", String.format("#%06x", it.color and 0xFFFFFF)) }

    fun showEnginePicker(anchor: View) {
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(6), dp(6), dp(6)) }
        lateinit var pw: PopupWindow
        search.all().forEach { e ->
            val on = e.id == search.defaultId
            col.addView(kit.row(TextView(context).apply { text = e.name.take(1).uppercase(); gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = 12f; setTypeface(typeface, android.graphics.Typeface.BOLD); background = kit.shape(e.color, dp(9)); layoutParams = LayoutParams(dp(26), dp(26)) },
                e.name, e.keyword, if (on) kit.icon("check", kit.accent, 18) else null) { search.defaultId = e.id; pw.dismiss() })
        }
        col.addView(kit.hairline())
        col.addView(kit.row(kit.icon("settings", kit.mute, 20), "Search engine settings", null, null) { pw.dismiss(); host.openSearchSettings() })
        val r = root ?: return
        val card = CappedScroll(context).apply { addView(col); maxHeightPx = (r.height * .8f).toInt(); background = kit.popover(); clipToOutline = true; outlineProvider = android.view.ViewOutlineProvider.BACKGROUND }
        pw = PopupWindow(card, minOf(dp(300), (r.width * .92f).toInt()), ViewGroup.LayoutParams.WRAP_CONTENT, true)
        pw.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)); pw.elevation = dp(14).toFloat(); pw.isOutsideTouchable = true
        if (anchor === pages) pw.showAtLocation(r, Gravity.CENTER_HORIZONTAL or Gravity.TOP, 0, dp(200)) else pw.showAsDropDown(anchor, 0, dp(6), Gravity.END)
        kit.animateIn(card)
    }

    private fun scheduleSuggestions(text: String) {
        suggestJob?.let { signals.ui.removeCallbacks(it) }
        if (chipEngine == null && text.length < 2 || text.isBlank() || text.contains("://") || text.startsWith("@") && !text.contains(' ')) { suggestPop?.dismiss(); return }
        val job = Runnable {
            Thread {
                val list = sources.flatMap { runCatching { it.suggest(text.trim(), MAX_SUGGESTIONS) }.getOrDefault(emptyList()) }.distinctBy { it.url ?: it.text }.take(MAX_SUGGESTIONS)
                signals.ui.post { if (omnibox.hasFocus() && omnibox.text.toString() == text) showSuggestions(list) }
            }.start()
        }
        suggestJob = job; signals.ui.postDelayed(job, 250)
    }

    private fun showSuggestions(list: List<Suggestion>) {
        suggestPop?.dismiss()
        if (list.isEmpty()) return
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(6), dp(6), dp(6)) }
        lateinit var pw: PopupWindow
        list.forEach { s ->
            val icon = when (s.kind) { Suggestion.Kind.HISTORY -> "history"; Suggestion.Kind.BOOKMARK -> "star"; Suggestion.Kind.TAB -> "tab"; else -> "search" }
            col.addView(kit.row(kit.icon(icon, kit.mute, 18), s.text, s.subtitle, null) {
                pw.dismiss()
                val u = s.url
                if (u != null) host.currentTab?.loadUrl(u) else { omnibox.setText(s.text); submit() }
            })
        }
        col.background = kit.popover()
        pw = PopupWindow(col, omniWrap.width, ViewGroup.LayoutParams.WRAP_CONTENT, false)
        pw.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)); pw.elevation = dp(10).toFloat()
        suggestPop = pw
        pw.showAsDropDown(omniWrap, 0, dp(4))
    }

    private companion object { const val MAX_SUGGESTIONS = 8 }
}
