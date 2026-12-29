package io.github.mackweb.browser.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.ParcelFileDescriptor
import android.system.Os
import androidx.core.content.edit
import io.github.mackweb.browser.engine.BrowserEngine
import io.github.mackweb.browser.engine.DownloadNames
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.PdfFetch
import io.github.mackweb.browser.engine.PdfRouting
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Opens a PDF a page links to in a [PdfTab] instead of downloading it. Anything that goes wrong ends in the download prompt the
 * link would have had. A private tab's PDF is held in memory only; a normal tab's is a cache file that is deleted as soon as it
 * is open, so it is gone when the tab closes. Nothing is added to the Downloads list or the history.
 */
class PdfViewerHost(
    private val context: Context, private val theme: ChromeTheme, private val model: TabsModel, private val tabs: TabController,
    private val engine: BrowserEngine, private val prefs: SharedPreferences, private val downloads: DownloadController,
    private val signals: UiSignals,
) {
    /** Set by the tab listener: find in page reports to the find bar. */
    var onFindResult: (EngineTab, Int, Int) -> Unit = { _, _, _ -> }
    /** Set by the composition root: true while this private tab is locked ([PrivateTabLock.hides]). */
    var hidden: (EngineTab) -> Boolean = { false }

    var enabled: Boolean
        get() = prefs.getBoolean(PrefKeys.PDF_IN_MACK, true)
        set(v) { prefs.edit { putBoolean(PrefKeys.PDF_IN_MACK, v) } }

    private val pool = Executors.newCachedThreadPool()
    /** The tabs a PDF is being fetched for: WebView may report one download twice. */
    private val pending = HashSet<Int>()
    private val dir = File(context.cacheDir, "pdf")

    init { dir.listFiles()?.forEach { it.delete() } } // left by a process that was killed during a fetch

    private fun there(tab: EngineTab) = tab in model.tabs && !hidden(tab)

    /** True when the viewer takes this download over; false leaves it to the download prompt. */
    fun offer(tab: EngineTab, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?, contentLength: Long): Boolean {
        if (!PdfRouting.opensInMack(enabled, url, contentDisposition, mimeType, contentLength)) return false
        if (tab !== model.current || !there(tab)) return false // only the tab in front may open a tab; a locked one never does
        if (!pending.add(tab.id)) return true
        val private = tab.isPrivate
        val profile = tab.profile
        val agent = userAgent ?: tab.userAgent
        val name = DownloadNames.resolve(url, contentDisposition, "application/pdf")
        val origin = runCatching { val u = java.net.URI(url); "${u.scheme}://${u.rawAuthority.substringAfterLast('@')}/" }.getOrNull()
        val fetch = PdfFetch(url, agent, { u -> cookiesOnMain(u, profile) }, origin)
        fun prompt() { if (there(tab)) downloads.request(tab, url, userAgent, contentDisposition, mimeType, contentLength) }
        signals.showPillFor(context.getString(R.string.opening_pdf), listOf(context.getString(R.string.cancel) to { fetch.canceled = true }, context.getString(R.string.download) to { fetch.canceled = true; prompt() }), 4000)
        pool.execute {
            val document = PdfDocumentClient(context)
            val sizes = try {
                fetched(fetch, private)?.let { document.open(it) }.orEmpty()
            } catch (e: Exception) { android.util.Log.w("MdxPdf", "could not open a PDF: ${e.javaClass.simpleName}"); emptyList() } // never the address
            signals.ui.post {
                pending.remove(tab.id)
                when {
                    fetch.canceled || tabs.disposed || !there(tab) || tab.profile != profile -> document.close()
                    sizes.isEmpty() || !show(tab, url, name, agent, private, profile, document, sizes) -> { document.close(); prompt() }
                }
            }
        }
        return true
    }

    /** The fetched file, open for reading, or null. */
    private fun fetched(fetch: PdfFetch, private: Boolean): ParcelFileDescriptor? {
        if (private) {
            val memory: FileDescriptor = Os.memfd_create("pdf", 0)
            try {
                // The stream borrows the descriptor: closing it would not close a descriptor it did not open.
                return if (fetch.run(FileOutputStream(memory))) ParcelFileDescriptor.dup(memory) else null
            } finally { Os.close(memory) }
        }
        dir.mkdirs()
        val file = File.createTempFile("view", ".pdf", dir)
        try {
            val whole = FileOutputStream(file).use { fetch.run(it) }
            return if (whole) ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) else null
        } finally { file.delete() }
    }

    /** The WebView cookie jar may only be touched on the main thread. */
    private fun cookiesOnMain(url: String, profile: String): String? {
        var out: String? = null
        val latch = CountDownLatch(1)
        signals.ui.post { try { out = engine.cookiesFor(url, profile) } catch (_: Exception) {} finally { latch.countDown() } }
        latch.await(3, TimeUnit.SECONDS)
        return out
    }

    /**
     * Puts the viewer beside [from]. A tab that was opened only for the PDF (a new window, a typed address) has no page of its own
     * and is replaced. False at the tab limit.
     */
    private fun show(from: EngineTab, url: String, name: String, agent: String, private: Boolean, profile: String, document: PdfDocumentClient, sizes: List<Pair<Int, Int>>): Boolean {
        val replace = !from.hasOwnPage
        val tab = PdfTab(context, theme, url, name, profile, private, agent, document, sizes,
            openerId = if (replace) 0 else from.id, opener = { model.byId(from.id) }, show = tabs::select, closeTab = tabs::closeTab,
            leave = ::leave, download = { downloads.request(it, it.url, it.userAgent, null, "application/pdf", -1L) },
            found = { viewer, at, total -> onFindResult(viewer, at, total) }, toast = signals::toast, openLink = ::openLink)
        val at = model.tabs.indexOf(from)
        val pin = model.isPinned(from)
        if (!tabs.adopt(tab, at + 1, select = model.current === from, replacing = replace, place = { tabs.sameHome(it, from) })) return false
        if (replace) {
            if (pin) model.pin(tab)
            tabs.discard(from) // not a closed tab to reopen: it never showed anything
        }
        signals.refreshStrip(); signals.sessionChanged()
        return true
    }

    /** A link tapped inside the PDF: a new tab beside it, private if the viewer is. */
    private fun openLink(from: PdfTab, url: String) {
        if (!there(from) || from !== model.current) return
        tabs.openTab(url, private = from.isPrivate, insertAt = model.tabs.indexOf(from) + 1)
    }

    /** An address typed over the viewer: a normal tab in its place. */
    private fun leave(tab: PdfTab, url: String?) {
        val at = model.tabs.indexOf(tab)
        if (at < 0) return
        tabs.openTab(url, private = tab.isPrivate, insertAt = at + 1, replacing = true, place = { tabs.sameHome(it, tab) })
        tabs.closeTab(tab)
    }
}
