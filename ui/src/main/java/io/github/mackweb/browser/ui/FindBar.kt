package io.github.mackweb.browser.ui

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.TextView
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.EngineTab

/** Find in page: a bar with a text field, match count, previous, next and close. */
class FindBar(private val context: Context, private val theme: ChromeTheme, private val model: TabsModel, private val toast: (String) -> Unit) {
    private val kit get() = theme.kit
    private fun dp(v: Int) = context.dpPx(v)
    private val current get() = model.current

    private val input = EditText(context).apply {
        setSingleLine(); textSize = 14f; imeOptions = IME
        setOnEditorActionListener { _, _, _ -> current?.findNext(true); true }
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) { current?.find(s.toString()); if (s.isNullOrEmpty()) count.text = "" }
            override fun afterTextChanged(s: Editable?) {}
        })
    }
    init { input.localized { hint = context.getString(R.string.find_in_page) } }
    private val count = TextView(context).apply { textSize = 13f; setPadding(dp(8), 0, dp(8), 0); accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE }
    private val tinted = ArrayList<android.widget.ImageButton>()
    val view = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(2), dp(8), dp(2)); isVisible = false
        addView(input, LayoutParams(0, dp(48), 1f)); addView(count)
        for ((icon, desc, act) in listOf<Triple<Int, Int, () -> Unit>>(
            Triple(R.drawable.ic_up, R.string.previous_match) { current?.findNext(false) },
            Triple(R.drawable.ic_down, R.string.next_match) { current?.findNext(true) },
            Triple(R.drawable.ic_close, R.string.close_find) { close() },
        )) addView(toolButton(context, kit, icon, "") { act() }.localized { contentDescription = context.getString(desc) }.also { tinted += it })
    }
    val isVisible get() = view.isVisible

    fun restyle() {
        view.setBackgroundColor(kit.surfaceChrome); input.setTextColor(kit.ink); input.setHintTextColor(kit.faint); count.setTextColor(kit.mute)
        tinted.forEach { tintToolButton(it, kit) }
    }

    fun open() {
        // Mack's own pages are not web pages: there is nothing to search, so say so instead of a bar that answers nothing.
        if (current?.let { io.github.mackweb.browser.engine.InternalPage.isInternal(it.url) } == true) { toast(context.getString(R.string.find_unavailable)); return }
        (current as? PdfTab)?.textUnavailable?.let { toast(context.said(it)); return }
        view.isVisible = true; input.requestFocus(); input.selectAll()
        val keyboard = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        // Private and Guest tabs ask the keyboard not to learn what is searched for.
        val options = if (current?.isPrivate == true) IME or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else IME
        if (input.imeOptions != options) { input.imeOptions = options; keyboard.restartInput(input) }
        keyboard.showSoftInput(input, 0)
    }

    fun close() {
        view.isVisible = false; count.text = ""; current?.clearFind()
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
        current?.view?.requestFocus()
    }

    private companion object { const val IME = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI }

    fun onResult(tab: EngineTab, activeIndex: Int, total: Int) {
        // A total below zero: a long search (a PDF) that has found nothing yet.
        if (tab === current && view.isVisible) count.text = if (input.text.isNullOrEmpty()) "" else if (total < 0) context.getString(R.string.searching) else if (total == 0) context.getString(R.string.no_matches) else context.getString(R.string.match_position, activeIndex, total)
    }
}
