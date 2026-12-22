package io.github.mackdex.browser.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.edit
import androidx.core.view.isVisible
import io.github.mackdex.browser.engine.BrowserEngine
import io.github.mackdex.browser.engine.EngineTab
import io.github.mackdex.browser.engine.LoadError
import io.github.mackdex.browser.engine.TabListener
import io.github.mackdex.browser.engine.TabRequest
import io.github.mackdex.browser.engine.UrlPolicy

/**
 * Desktop-style browser chrome: tab strip, toolbar with omnibox, progress bar and page area.
 * Plain views on purpose (small APK, no Compose runtime).
 */
class BrowserView(context: Context, private val engine: BrowserEngine) : LinearLayout(context), TabListener {
    private val prefs = context.getSharedPreferences("browser", Context.MODE_PRIVATE)
    private val tabs = mutableListOf<EngineTab>()
    private var current: EngineTab? = null
    private var desktopMode = prefs.getBoolean(PREF_DESKTOP, true)
    private var userEditing = false     // true once the user types in the omnibox; page updates then leave the text alone
    private var settingText = false
    private val loadingRequested = mutableSetOf<Int>() // tabs given a URL that has not reported it yet

    private val tabStrip = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.BOTTOM }
    private val tabScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(tabStrip) }
    private val back = toolButton(R.drawable.ic_back, "Back") { current?.goBack() }
    private val forward = toolButton(R.drawable.ic_forward, "Forward") { current?.goForward() }
    private val reload = toolButton(R.drawable.ic_refresh, "Reload") { current?.let { if (it.progress in 1..99) it.stop() else it.reload() } }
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
    private val menu = toolButton(R.drawable.ic_more, "Menu") { showMenu(it) }
    private val progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100; isVisible = false; progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#FF3D7BFF"))
    }
    private val content = FrameLayout(context)

    init {
        omnibox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { if (!settingText) userEditing = true }
        })
        omnibox.setOnFocusChangeListener { _, focused -> if (!focused) userEditing = false }
        orientation = VERTICAL
        setBackgroundColor(Color.parseColor("#FFE4E7EF"))
        addView(tabScroll, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)))
        val omniWrap = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; background = resources.getDrawable(R.drawable.bg_omnibox, null)
            addView(security, LayoutParams(dp(34), dp(40)))
            addView(omnibox, LayoutParams(0, dp(40), 1f))
        }
        val toolbar = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Color.WHITE); setPadding(dp(8), dp(4), dp(8), dp(4))
            addView(back); addView(forward); addView(reload)
            addView(omniWrap, LayoutParams(0, dp(40), 1f).apply { marginStart = dp(6); marginEnd = dp(6) })
            addView(menu)
        }
        addView(toolbar, LayoutParams(LayoutParams.MATCH_PARENT, dp(52)))
        addView(progressBar, LayoutParams(LayoutParams.MATCH_PARENT, dp(3)).apply { topMargin = -dp(2) })
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        content.setBackgroundColor(Color.WHITE)
    }

    // ---- public API ----

    /** Restore the last session, or open a blank tab. Call once. */
    fun start(launchIntent: Intent?) {
        val saved = prefs.getString(PREF_SESSION, "").orEmpty().lines().filter { UrlPolicy.isNavigable(it) && it != UrlPolicy.BLANK }
        saved.forEach { openTab(it, select = false) }
        if (tabs.isNotEmpty()) select(tabs[prefs.getInt(PREF_INDEX, 0).coerceIn(0, tabs.lastIndex)])
        if (!handleIntent(launchIntent) && tabs.isEmpty()) { openTab(null); omnibox.requestFocus() }
    }

    /** ACTION_VIEW with an http(s) URL opens a tab. Anything else is ignored. */
    fun handleIntent(intent: Intent?): Boolean {
        val uri = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString ?: return false
        if (!UrlPolicy.isNavigable(uri) || uri == UrlPolicy.BLANK) return false
        openTab(uri)
        return true
    }

    /** Opens a tab, or null (with a toast) at the [MAX_TABS] limit. */
    fun openTab(url: String?, select: Boolean = true): EngineTab? {
        if (tabs.size >= MAX_TABS) { Toast.makeText(context, "Tab limit reached ($MAX_TABS)", Toast.LENGTH_SHORT).show(); return null }
        val tab = engine.createTab(TabRequest(desktopMode = desktopMode), this)
        tab.view.visibility = GONE
        content.addView(tab.view)
        tabs += tab
        if (url != null) { loadingRequested += tab.id; tab.loadUrl(url) }
        if (select) select(tab) else refreshStrip()
        return tab
    }

    fun closeTab(tab: EngineTab) {
        val i = tabs.indexOf(tab).takeIf { it >= 0 } ?: return
        tabs.removeAt(i); loadingRequested -= tab.id
        content.removeView(tab.view)
        tab.destroy()
        if (tabs.isEmpty()) { current = null; openTab(null); omnibox.requestFocus() }
        else if (current === tab) select(tabs[minOf(i, tabs.lastIndex)]) else refreshStrip()
    }

    /** Returns true if the back press was consumed (page history or tab close). */
    fun handleBack(): Boolean {
        val tab = current ?: return false
        if (tab.canGoBack) { tab.goBack(); return true }
        if (tabs.size > 1) { closeTab(tab); return true }
        return false
    }

    fun handleKey(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val tab = current
        if (event.isCtrlPressed) return when (event.keyCode) {
            KeyEvent.KEYCODE_T -> { openTab(null); omnibox.requestFocus(); true }
            KeyEvent.KEYCODE_W -> { tab?.let { closeTab(it) }; true }
            KeyEvent.KEYCODE_L -> { omnibox.requestFocus(); true }
            KeyEvent.KEYCODE_R -> { tab?.reload(); true }
            else -> false
        }
        if (event.isAltPressed && event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) { tab?.goBack(); return true }
        if (event.isAltPressed && event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) { tab?.goForward(); return true }
        return false
    }

    fun onPause() {
        current?.onPause()
        prefs.edit {
            putString(PREF_SESSION, tabs.map { it.url }.filter { UrlPolicy.isNavigable(it) && it != UrlPolicy.BLANK }.joinToString("\n"))
            putInt(PREF_INDEX, tabs.indexOf(current).coerceAtLeast(0))
        }
    }

    fun onResume() { current?.onResume() }

    fun destroy() { tabs.toList().forEach { it.destroy() }; tabs.clear() }

    // ---- selection and chrome state ----

    private fun select(tab: EngineTab) {
        current?.takeIf { it !== tab }?.let { it.view.visibility = GONE; it.onPause() }
        current = tab
        tab.view.visibility = VISIBLE
        tab.onResume()
        refreshStrip(); refreshToolbar(force = true)
        // A tab that is empty and not loading anything gets the address bar; otherwise the page gets the keyboard.
        if (tab.url == UrlPolicy.BLANK && tab.progress == 0 && !loadingRequested.contains(tab.id)) omnibox.requestFocus()
        else { omnibox.clearFocus(); tab.view.requestFocus() }
    }

    private fun refreshToolbar(force: Boolean = false) {
        val tab = current ?: return
        back.isEnabled = tab.canGoBack; back.alpha = if (tab.canGoBack) 1f else .35f
        forward.isEnabled = tab.canGoForward; forward.alpha = if (tab.canGoForward) 1f else .35f
        reload.setImageResource(if (tab.progress in 1..99) R.drawable.ic_close else R.drawable.ic_refresh)
        progressBar.isVisible = tab.progress in 1..99
        progressBar.progress = tab.progress
        val blank = tab.url == UrlPolicy.BLANK
        security.isVisible = !blank
        security.setImageResource(if (UrlPolicy.isSecure(tab.url)) R.drawable.ic_lock else R.drawable.ic_lock_open)
        security.contentDescription = if (UrlPolicy.isSecure(tab.url)) "Secure connection (HTTPS)" else "Not secure"
        if (force || !userEditing) { settingText = true; omnibox.setText(if (blank) "" else tab.url); settingText = false; userEditing = false }
    }

    private fun refreshStrip() {
        tabStrip.removeAllViews()
        for (tab in tabs) tabStrip.addView(tabChip(tab))
        tabStrip.addView(toolButton(R.drawable.ic_add, "New tab") { openTab(null); omnibox.requestFocus() }, LayoutParams(dp(40), dp(40)))
    }

    private fun tabChip(tab: EngineTab): View {
        val selected = tab === current
        val label = TextView(context).apply {
            text = tab.title.ifBlank { if (tab.url == UrlPolicy.BLANK) "New tab" else tab.url }
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textSize = 13f
            setTextColor(Color.parseColor(if (selected) "#FF1F2430" else "#FF55596B"))
        }
        val close = ImageButton(context).apply {
            setImageResource(R.drawable.ic_close); background = null; contentDescription = "Close tab"
            setPadding(dp(6), dp(6), dp(6), dp(6)); scaleType = ImageView.ScaleType.FIT_CENTER
            setOnClickListener { closeTab(tab) }
        }
        return LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), 0, dp(2), 0)
            background = resources.getDrawable(if (selected) R.drawable.bg_tab_selected else R.drawable.bg_tab, null)
            addView(label, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(close, LayoutParams(dp(28), dp(28)).apply { marginStart = dp(4) })
            setOnClickListener { select(tab) }
            layoutParams = LayoutParams(dp(200), dp(34)).apply { marginEnd = dp(3) }
        }
    }

    private fun submitOmnibox() {
        val tab = current ?: openTab(null) ?: return
        tab.loadUrl(UrlPolicy.resolveInput(omnibox.text.toString()))
        userEditing = false
        omnibox.clearFocus()
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(omnibox.windowToken, 0)
        tab.view.requestFocus()
    }

    private fun showMenu(anchor: View) {
        PopupMenu(context, anchor).apply {
            menu.add(0, 1, 0, "New tab")
            menu.add(0, 2, 1, "Desktop site").apply { isCheckable = true; isChecked = desktopMode }
            menu.add(0, 3, 2, "Close tab")
            menu.add(0, 4, 3, engine.name).isEnabled = false
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> { openTab(null); omnibox.requestFocus() }
                    2 -> setDesktopMode(!desktopMode)
                    3 -> current?.let { t -> closeTab(t) }
                }
                true
            }
        }.show()
    }

    private fun setDesktopMode(enabled: Boolean) {
        desktopMode = enabled
        prefs.edit { putBoolean(PREF_DESKTOP, enabled) }
        tabs.forEach { it.setDesktopMode(enabled) }
        current?.reload()
    }

    // ---- TabListener ----

    override fun onUrlChanged(tab: EngineTab, url: String) { loadingRequested -= tab.id; if (tab === current) refreshToolbar() }
    override fun onTitleChanged(tab: EngineTab, title: String) = refreshStrip()
    override fun onProgressChanged(tab: EngineTab, progress: Int) { if (tab === current) refreshToolbar() }
    override fun onNavigationStateChanged(tab: EngineTab) { if (tab === current) refreshToolbar() }
    override fun onLoadError(tab: EngineTab, failingUrl: String?, error: LoadError) {
        if (error == LoadError.CRASHED) {
            val url = tab.url
            closeTab(tab)
            if (UrlPolicy.isNavigable(url) && url != UrlPolicy.BLANK) openTab(url)
        }
    }
    override fun onCreateTab(opener: EngineTab): EngineTab? = openTab(null)
    override fun onHttpsUpgrade(tab: EngineTab, from: String, to: String) { Toast.makeText(context, "Upgraded to https", Toast.LENGTH_SHORT).show() }
    override fun onCloseRequested(tab: EngineTab) = closeTab(tab)

    // ---- helpers ----

    private fun toolButton(icon: Int, description: String, onClick: (View) -> Unit) = ImageButton(context).apply {
        setImageResource(icon); contentDescription = description; background = null
        setPadding(dp(8), dp(8), dp(8), dp(8)); scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = LayoutParams(dp(40), dp(40))
        setOnClickListener(onClick)
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private companion object {
        const val MAX_TABS = 12
        const val PREF_DESKTOP = "desktop_mode"
        const val PREF_SESSION = "session_urls"
        const val PREF_INDEX = "session_index"
    }
}
