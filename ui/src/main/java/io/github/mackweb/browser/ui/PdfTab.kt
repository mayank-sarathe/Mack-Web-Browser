package io.github.mackweb.browser.ui

import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import io.github.mackweb.browser.engine.CertInfo
import io.github.mackweb.browser.engine.EngineTab
import java.util.concurrent.atomic.AtomicInteger

/**
 * A tab that shows one PDF: a bar with the file name, the page and Download, and the pages under it, with find in page, text
 * selection and links where Android offers them ([PdfTextLayer]). It keeps the address,
 * profile and private flag of the tab the PDF was opened from, so the session, the private-tab lock and "Forget this site"
 * treat it like the page it is. The document lives only as long as the tab.
 */
class PdfTab(
    context: Context, private val theme: ChromeTheme, override val url: String, override val title: String,
    override val profile: String, override val isPrivate: Boolean, override val userAgent: String,
    private val document: PdfDocumentClient, sizes: List<Pair<Int, Int>>,
    private val openerId: Int, private val opener: () -> EngineTab?, private val show: (EngineTab) -> Unit, private val closeTab: (EngineTab) -> Unit,
    private val leave: (PdfTab, String?) -> Unit, private val download: (PdfTab) -> Unit,
    found: (PdfTab, Int, Int) -> Unit, toast: (String) -> Unit, openLink: (PdfTab, String) -> Unit,
) : EngineTab {
    override val id: Int = ids.decrementAndGet()
    private val count = sizes.size
    private var shownPage = 0
    private val pages = PdfPagesView(context, sizes, document::render)
    private val words = PdfTextLayer(pages, document, count, { theme.kit.accent }, { at, total -> found(this, at, total) }, toast, { openLink(this, it) })
    /** Why find in page cannot work here, or null when it can. */
    val textUnavailable: String? get() = words.unavailable
    private val name = TextView(context).apply { text = title; textSize = 14f; setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }
    private val position = TextView(context).apply { textSize = 12f; setPadding(context.dpPx(8), 0, context.dpPx(8), 0) }
    private val save = TextView(context).apply {
        text = context.getString(R.string.download); textSize = 14f; gravity = Gravity.CENTER; minHeight = context.dpPx(48)
        setPadding(context.dpPx(12), 0, context.dpPx(12), 0)
        isClickable = true; isFocusable = true; setOnClickListener { download(this@PdfTab) }
    }.localized { text = context.getString(R.string.download) }
    private val bar = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(context.dpPx(12), context.dpPx(4), context.dpPx(8), context.dpPx(4))
        addView(name, LinearLayout.LayoutParams(0, -2, 1f)); addView(position); addView(save)
    }
    override val view: View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(bar, LinearLayout.LayoutParams(-1, -2))
        addView(pages, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    init {
        pages.text = words
        pages.onPage = { shownPage = it; label() }
        label(); paint()
    }

    private fun label() { position.text = "${shownPage + 1} / $count" }

    private fun paint() {
        val kit = theme.kit
        view.setBackgroundColor(kit.surfacePill)
        bar.background = kit.shape(kit.surfacePopover, 0)
        name.setTextColor(kit.ink); position.setTextColor(kit.mute)
        save.setTextColor(kit.accent); save.background = kit.ripple(null)
    }

    override val favicon: Bitmap? = null
    override val progress = 100
    /** Back ends a text selection, else closes the viewer and returns to the page the PDF came from. */
    override val canGoBack: Boolean get() = words.hasSelection || opener()?.id == openerId
    override fun goBack() {
        if (words.hasSelection) { words.clearSelection(); return }
        opener()?.let { show(it); closeTab(this) }
    }
    override val canGoForward = false
    override val desktopMode = true
    override val isErrorPage = false
    override val silencesFully = true
    override val isSleeping = false
    override fun sleep() = pages.trim()
    override fun wake() {}
    /** An address typed here replaces the viewer with a normal tab, private if the viewer is. */
    override fun loadUrl(url: String) = leave(this, url)
    override fun loadHomePage(html: String) = leave(this, null)
    override fun goForward() {}
    override fun reload() = pages.trim()
    override fun stop() {}
    override fun setDesktopMode(enabled: Boolean) {}
    override fun setZoomPercent(percent: Int) {}
    override fun setPopupsAllowed(allowed: Boolean) {}
    override fun setThirdPartyCookies(enabled: Boolean) {}
    override fun runScript(js: String) {}
    override fun setRequestLogging(on: Boolean) {}
    override fun certificate(): CertInfo? = null
    override fun setDisableCache(on: Boolean) {}
    override fun setUserAgentOverride(ua: String?) {}
    override fun evaluate(js: String, result: (String?) -> Unit) = result(null)
    override fun find(query: String) = words.find(query)
    override fun findNext(forward: Boolean) = words.findNext(forward)
    override fun clearFind() = words.clearFind()
    override fun postToPage(bridge: String, text: String) {}
    override fun postToPage(bridge: String, bytes: ByteArray) {}
    override fun saveState(): Bundle? = null
    override fun restoreState(state: Bundle) {}
    override fun onPause() = words.clearSelection()
    override fun onResume() { paint(); pages.requestFocus() }
    override fun setDarkTheme(dark: Boolean) = paint()
    override fun destroy() { pages.dispose(); document.close() }

    private companion object {
        /** Negative like the other tabs without a WebView, in a range of its own. */
        val ids = AtomicInteger(-1_000_000)
    }
}
