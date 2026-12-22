package io.github.mackdex.browser.ui

import android.app.AlertDialog
import android.content.Context
import android.net.Uri
import io.github.mackdex.browser.engine.BrowserEngine
import io.github.mackdex.browser.engine.ByteFormat
import io.github.mackdex.browser.engine.DataUrl
import io.github.mackdex.browser.engine.DownloadNames
import io.github.mackdex.browser.engine.DownloadState
import io.github.mackdex.browser.engine.EngineTab
import io.github.mackdex.browser.engine.HttpDownloadJob
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Downloads with real controls. http(s) goes through [HttpDownloadJob] (resumable, carries the tab's profile cookies and user agent),
 * `data:` is decoded here, `blob:` is read out of the page by [BlobFetcher]. Every route ends the same way: a partial file in app storage,
 * then one copy into the public Downloads folder through [MediaSaver]. Private-tab downloads are listed for this session only.
 * Downloads run while the browser process lives; after a restart unfinished http downloads show as Paused and can be resumed.
 */
class DownloadController(
    private val context: Context, private val engine: BrowserEngine, private val store: () -> BrowserStore, private val signals: UiSignals,
    private val saver: MediaSaver,
) {
    /** What the list shows for one row: the saved record plus live progress. */
    class Row(val d: BrowserStore.Download, val state: DownloadState, val done: Long, val total: Long, val bytesPerSecond: Double)

    private class Live(val store: BrowserStore?) {
        @Volatile var done = 0L; @Volatile var total = -1L; @Volatile var speed = 0.0
        @Volatile var job: HttpDownloadJob? = null; @Volatile var resumeWanted = false; @Volatile var blob = false
        var lastT = 0L; var lastDone = 0L
    }

    private val live = ConcurrentHashMap<Long, Live>()
    private val privateRows = CopyOnWriteArrayList<BrowserStore.Download>()
    private val pool = Executors.newFixedThreadPool(3)
    private val ui get() = signals.ui
    private fun toast(t: String) = signals.toast(t)
    private val partDir get() = File(context.getExternalFilesDir(null) ?: context.cacheDir, "partial").also { it.mkdirs() }
    private fun partOf(id: Long) = File(partDir, "$id.part")

    // ---- list ----

    fun rows(): List<Row> = (privateRows.toList() + store().downloads()).map { row(it) }

    private fun row(d: BrowserStore.Download): Row {
        val lv = live[d.id]
        var state = runCatching { DownloadState.valueOf(d.state) }.getOrDefault(DownloadState.FAILED)
        if (state.isActive && lv == null) state = if (d.kind == "http") DownloadState.PAUSED else DownloadState.FAILED // the process died under it
        return Row(d, state, lv?.done ?: d.done, lv?.total ?: d.total, lv?.speed ?: 0.0)
    }

    fun find(id: Long): BrowserStore.Download? = privateRows.firstOrNull { it.id == id } ?: store().downloads().firstOrNull { it.id == id }

    private fun put(d: BrowserStore.Download, to: BrowserStore?) {
        if (d.priv) { val i = privateRows.indexOfFirst { it.id == d.id }; if (i >= 0) privateRows[i] = d else privateRows.add(0, d) }
        else (to ?: store()).putDownload(d)
    }

    private fun update(id: Long, f: (BrowserStore.Download) -> BrowserStore.Download) {
        val lv = live[id]; val d = find(id) ?: return
        put(f(d), lv?.store ?: store())
    }

    private fun newId() = System.currentTimeMillis() * 1000 + (System.nanoTime() % 1000)

    // ---- starting ----

    /** Entry point from the engine. blob: and data: downloads lose the page's `download="name"`, so it is asked back from the page first. */
    fun request(tab: EngineTab, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?, contentLength: Long) {
        if (url.startsWith("blob:") || url.startsWith("data:")) {
            tab.evaluate("((Date.now()-(window.__mdxDlAt||0))<8000)?(window.__mdxDl||''):''") { r ->
                val n = try { org.json.JSONTokener(r ?: "\"\"").nextValue() as? String } catch (_: Exception) { null }
                val cd = if (contentDisposition?.contains("filename", true) == true || n.isNullOrBlank()) contentDisposition else "attachment; filename=\"" + n.replace("\"", "") + "\""
                dispatch(tab, url, userAgent, cd, mimeType, contentLength)
            }
        } else dispatch(tab, url, userAgent, contentDisposition, mimeType, contentLength)
    }

    private fun dispatch(tab: EngineTab, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?, contentLength: Long) {
        val scheme = url.substringBefore(':').lowercase()
        when (scheme) {
            "http", "https" -> confirm(DownloadNames.resolve(url, contentDisposition, mimeType), contentLength, Uri.parse(url).host.orEmpty()) { name -> startHttp(tab, url, name, mimeType, userAgent) }
            "data" -> {
                val data = DataUrl.decode(url) ?: return toast("This download could not be read")
                val name = DownloadNames.resolve(url, contentDisposition, mimeType ?: data.mime)
                confirm(name, data.bytes.size.toLong(), "this page") { n -> saveData(tab, n, data) }
            }
            "blob" -> confirm(DownloadNames.resolve(url, contentDisposition, mimeType), contentLength, Uri.parse(url.removePrefix("blob:")).host.orEmpty().ifBlank { "this page" }) { name -> startBlob(tab, url, name, mimeType) }
            else -> toast("This download type is not supported")
        }
    }

    private fun confirm(name: String, size: Long, from: String, go: (String) -> Unit) {
        val sz = if (size > 0) " (${ByteFormat.size(size)})" else ""
        AlertDialog.Builder(context).setTitle("Download file?").setMessage("$name$sz\nfrom $from")
            .setNegativeButton("Cancel", null).setPositiveButton("Download") { _, _ -> go(name) }.show()
    }

    private fun base(tab: EngineTab, url: String, name: String, mime: String?, kind: String, ua: String?) =
        BrowserStore.Download(newId(), name, if (kind == "http") url else tab.url, kind, mime, DownloadState.QUEUED.name, 0, -1, null, null,
            tab.profile, ua ?: tab.userAgent, null, tab.isPrivate)

    private fun startHttp(tab: EngineTab, url: String, name: String, mime: String?, ua: String?) {
        val d = base(tab, url, name, mime, "http", ua)
        live[d.id] = Live(if (tab.isPrivate) null else store()); put(d, live[d.id]?.store); toast("Downloading $name"); run(d.id)
    }

    private fun saveData(tab: EngineTab, name: String, data: DataUrl) {
        val d = base(tab, "", name, data.mime, "data", null).copy(done = data.bytes.size.toLong(), total = data.bytes.size.toLong())
        val lv = Live(if (tab.isPrivate) null else store()); live[d.id] = lv; put(d, lv.store)
        pool.execute {
            val uri = saver.saveDownload(data.bytes, name, data.mime)
            ui.post { finishSaved(d.id, uri?.toString(), if (uri == null) "Android would not save the file" else null) }
        }
    }

    private fun startBlob(tab: EngineTab, url: String, name: String, mime: String?) {
        val d = base(tab, url, name, mime, "blob", null)
        val lv = Live(if (tab.isPrivate) null else store()); lv.blob = true; live[d.id] = lv; put(d.copy(state = DownloadState.RUNNING.name), lv.store); toast("Downloading $name")
        BlobFetcher(tab, url, partOf(d.id), ui,
            onProgress = { done, total -> track(d.id, done, total) },
            onDone = { m -> update(d.id) { it.copy(mime = m ?: it.mime) }; saveFromPart(d.id) },
            onError = { msg -> live[d.id]?.let { it.speed = 0.0 }; update(d.id) { it.copy(state = DownloadState.FAILED.name, error = msg) }; signals.renderPanel() }).start()
    }

    // ---- http job ----

    /** The WebView cookie jar may only be touched on the main thread; the download thread waits for it (a few milliseconds). */
    private fun cookiesOnMain(url: String, profile: String): String? {
        var out: String? = null; val latch = java.util.concurrent.CountDownLatch(1)
        ui.post { try { out = engine.cookiesFor(url, profile) } catch (_: Exception) {} finally { latch.countDown() } }
        latch.await(3, java.util.concurrent.TimeUnit.SECONDS)
        return out
    }

    private fun track(id: Long, done: Long, total: Long) {
        val lv = live[id] ?: return; val now = System.currentTimeMillis()
        lv.done = done; lv.total = total
        if (lv.lastT == 0L) { lv.lastT = now; lv.lastDone = done }
        else if (now - lv.lastT >= 700) { val inst = (done - lv.lastDone) * 1000.0 / (now - lv.lastT); lv.speed = if (lv.speed == 0.0) inst else lv.speed * .6 + inst * .4; lv.lastT = now; lv.lastDone = done }
    }

    private fun run(id: Long) {
        val d = find(id) ?: return; val lv = live.getOrPut(id) { Live(if (d.priv) null else store()) }
        if (lv.job != null) { lv.resumeWanted = true; return }
        update(id) { it.copy(state = DownloadState.RUNNING.name, error = null) }
        val part = partOf(id); lv.done = part.length(); lv.lastT = 0L; lv.speed = 0.0
        val job = HttpDownloadJob(d.url, part, d.ua, { u -> cookiesOnMain(u, d.profile) }, { done, total -> track(id, done, total) }, d.etag, d.total)
        lv.job = job
        pool.execute { val r = job.run(); ui.post { onJobEnd(id, job, r) } }
    }

    private fun onJobEnd(id: Long, job: HttpDownloadJob, r: HttpDownloadJob.Result) {
        val lv = live[id] ?: return; lv.job = null; lv.speed = 0.0
        val part = partOf(id)
        when (r.outcome) {
            HttpDownloadJob.Outcome.PAUSED -> {
                update(id) { it.copy(state = DownloadState.PAUSED.name, done = part.length(), total = job.total, etag = job.validator) }
                if (lv.resumeWanted) { lv.resumeWanted = false; run(id) }
            }
            HttpDownloadJob.Outcome.CANCELED -> { part.delete(); update(id) { it.copy(state = DownloadState.CANCELED.name, done = 0) }; live.remove(id) }
            HttpDownloadJob.Outcome.FAILED -> update(id) { it.copy(state = DownloadState.FAILED.name, error = r.message, done = part.length(), total = job.total, etag = job.validator) }
            HttpDownloadJob.Outcome.COMPLETED -> { update(id) { it.copy(done = part.length(), total = part.length(), etag = job.validator) }; saveFromPart(id) }
        }
        signals.renderPanel()
    }

    private fun saveFromPart(id: Long) {
        val d = find(id) ?: return; val part = partOf(id)
        pool.execute {
            val uri = saver.saveDownload(part, d.name, d.mime)
            if (uri != null) part.delete()
            ui.post { finishSaved(id, uri?.toString(), if (uri == null) "Android would not save the file" else null) }
        }
    }

    private fun finishSaved(id: Long, uri: String?, error: String?) {
        val lv = live.remove(id)
        update(id) {
            val size = maxOf(it.total, it.done, lv?.done ?: 0, lv?.total ?: 0)
            it.copy(state = (if (uri != null) DownloadState.COMPLETED else DownloadState.FAILED).name, uri = uri, error = error, done = size, total = size)
        }
        val d = find(id)
        if (uri != null && d != null) signals.showPill("Saved ${d.name}", listOf("Open" to { saver.open(uri, d.mime) }, "Share" to { saver.share(uri, d.mime) }))
        signals.renderPanel()
    }

    // ---- controls ----

    fun pause(id: Long) { live[id]?.job?.pause(); update(id) { it.copy(state = DownloadState.PAUSED.name) }; live[id]?.speed = 0.0 }
    fun resume(id: Long) { val d = find(id) ?: return; if (d.kind == "http") run(id) }
    fun cancel(id: Long) {
        val lv = live[id]
        if (lv?.job != null) lv.job?.cancel() else { partOf(id).delete(); live.remove(id); update(id) { it.copy(state = DownloadState.CANCELED.name, done = 0) } }
    }
    fun retry(id: Long) {
        val d = find(id) ?: return; if (d.kind != "http") return
        if (d.state == DownloadState.CANCELED.name) { partOf(id).delete(); update(id) { it.copy(done = 0, total = -1, etag = null) } }
        run(id)
    }
    fun open(id: Long) { val d = find(id) ?: return; if (!d.uri.isNullOrBlank() && saver.exists(d.uri)) { if (!saver.open(d.uri, d.mime)) toast("No app can open this file") } else toast("The file is gone") }
    fun share(id: Long) { val d = find(id) ?: return; if (!d.uri.isNullOrBlank() && saver.exists(d.uri)) saver.share(d.uri, d.mime) else toast("The file is gone") }

    /** Removes the entry. For a finished download this also deletes the saved file; for a running one it stops it first. */
    fun delete(id: Long) {
        val d = find(id) ?: return
        live[id]?.job?.cancel(); live.remove(id); partOf(id).delete()
        if (d.state == DownloadState.COMPLETED.name) saver.delete(d.uri)
        if (d.priv) privateRows.removeAll { it.id == id } else store().removeDownload(id)
    }

    /** Pre-Step-4 ContextMenu hook kept for callers that only know a URL. */
    fun exists(d: BrowserStore.Download) = saver.exists(d.uri)
}
