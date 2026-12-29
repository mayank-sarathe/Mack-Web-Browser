package io.github.mackweb.browser.ui

import android.app.AlertDialog
import android.content.Context
import android.net.Uri
import io.github.mackweb.browser.engine.BrowserEngine
import io.github.mackweb.browser.engine.ByteFormat
import io.github.mackweb.browser.engine.DataUrl
import io.github.mackweb.browser.engine.DownloadConsent
import io.github.mackweb.browser.engine.DownloadFlyoutText
import io.github.mackweb.browser.engine.DownloadLeftovers
import io.github.mackweb.browser.engine.DownloadNames
import io.github.mackweb.browser.engine.DownloadState
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.FileNames
import io.github.mackweb.browser.engine.SaveTarget
import io.github.mackweb.browser.engine.DownloadJob
import io.github.mackweb.browser.engine.DownloadNotifier
import io.github.mackweb.browser.engine.HostBackoff
import io.github.mackweb.browser.engine.HttpDownloadJob
import io.github.mackweb.browser.engine.HttpHops
import io.github.mackweb.browser.engine.LinkDownload
import io.github.mackweb.browser.engine.PageFetch
import io.github.mackweb.browser.engine.PlanState
import io.github.mackweb.browser.engine.Profiles
import io.github.mackweb.browser.engine.SegmentDownloader
import io.github.mackweb.browser.engine.SegmentView
import io.github.mackweb.browser.engine.ThreadPolicy
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Downloads with real controls. http(s) goes through [HttpDownloadJob] (resumable, carries the tab's profile cookies and user agent),
 * `data:` is decoded here, `blob:` is read out of the page by [BlobFetcher]. Every route ends the same way: a partial file in app storage,
 * then one copy into the public Downloads folder through [MediaSaver]. Private-tab downloads are listed only while a private tab of
 * their profile is in front, and forgotten when that private session ends.
 * Downloads run while the browser process lives, whatever happens to the Activity or the profile in use; after a restart unfinished
 * http downloads show as Paused and can be resumed.
 */
@android.annotation.SuppressLint("MissingPermission") // ACCESS_NETWORK_STATE is in the app manifest
class DownloadController(
    private val context: Context, private val engine: BrowserEngine, private val store: () -> BrowserStore, private val signals: UiSignals,
    private val saver: MediaSaver, private val dlPrefs: DownloadPrefs,
) {
    init { DownloadHub.controller = this }
    /** The controller of the Activity on screen now; a job started by an earlier one reports to it. */
    private fun current() = DownloadHub.controller ?: this
    private val netWatch = object : android.net.ConnectivityManager.NetworkCallback() {
        private fun changed() { if (DownloadHub.controller === this@DownloadController) signals.ui.post { networkChanged() } else stop() }
        fun stop() { runCatching { context.getSystemService(android.net.ConnectivityManager::class.java)?.unregisterNetworkCallback(this) } }
        override fun onAvailable(network: android.net.Network) = changed()
        override fun onLost(network: android.net.Network) = changed()
        override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) = changed()
    }
    init { runCatching { context.getSystemService(android.net.ConnectivityManager::class.java)?.registerDefaultNetworkCallback(netWatch) } }
    init {
        dlPrefs.onWifiOnlyChanged { signals.ui.post { current().networkChanged() } }   // the switch applies at once
        signals.ui.post { adopt() }   // posted: what [store] reads from is still being built
    }

    /** The tabs of the window on screen, so a private download is listed only while a private tab of its profile is in front. */
    private var tabs: TabsModel? = null
    fun watchTabs(model: TabsModel) { tabs = model }

    /** Takes over from an earlier Activity, and tidies up after an earlier run of the app. */
    private fun adopt() {
        // A blob: download is read out of a page. When that page's Activity is gone it can never finish.
        live.filter { (_, lv) -> lv.blob && !lv.saving && (lv.owner?.context as? android.app.Activity)?.isDestroyed == true }.keys.forEach { id ->
            update(id) { it.copy(state = DownloadState.FAILED.name, error = "Interrupted: download it again from the page") }; live.remove(id); dropPartial(id)
        }
        if (!swept) { swept = true; runCatching { sweep() }.onFailure { android.util.Log.w("MdxDl", "sweep failed: $it") } }
        adoptWaiting()
    }

    /** Partial files nothing lists any more: a private download the process died under, a row removed while it ran, older leftovers. */
    private fun sweep() {
        val dir = partDir
        val files = dir.list()?.toList().orEmpty()
        if (files.isEmpty()) return
        // Every profile's records. If they cannot be listed, nothing can be told apart, so nothing is deleted.
        val saved = File(context.dataDir, "shared_prefs").list() ?: return
        val known = HashSet<Long>(live.keys)
        privateRows.forEach { known += it.id }
        store().downloads().forEach { known += it.id }
        saved.filter { it.startsWith("browser_data") && it.endsWith(".xml") }.forEach { f ->
            BrowserStore(context, f.removePrefix("browser_data").removeSuffix(".xml")).downloads().forEach { known += it.id }
        }
        DownloadLeftovers.orphans(files, known).forEach { name -> File(dir, name).delete(); name.substringBefore('.').toLongOrNull()?.let { dlPrefs.forgetTarget(it) } }
    }

    /** Rows saved as "Waiting for ..." by an earlier run wait again, instead of saying so for good. */
    private fun adoptWaiting() {
        var any = false
        store().downloads().forEach { d ->
            if (d.kind == "http" && d.state == DownloadState.PAUSED.name && d.error?.startsWith("Waiting for") == true && d.id !in heldByNetwork) {
                live.getOrPut(d.id) { Live(d.profile) }; heldByNetwork += d.id; any = true
            }
        }
        if (any) signals.ui.post { networkChanged() }
    }

    private fun isOnline(): Boolean {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** The network changed: stop what may not run on it ("Wi-Fi only" on mobile data, or no network), continue what was waiting for it. */
    private fun networkChanged() {
        val online = isOnline(); val wifi = onWifi()
        if (io.github.mackweb.browser.engine.DownloadNetworkRules.mustHold(dlPrefs.wifiOnly, online, wifi)) {
            if (!online) return   // jobs fail by themselves when the connection is gone; onJobEnd turns that into "Waiting for network"
            val why = io.github.mackweb.browser.engine.DownloadNetworkRules.reason(dlPrefs.wifiOnly, online)
            // Only what is really running: one the user has just paused (its job not yet ended) must stay paused.
            live.filter { it.value.job != null && !it.value.blob && find(it.key)?.state == DownloadState.RUNNING.name }.keys.forEach { id -> pause(id); heldByNetwork += id; update(id) { it.copy(error = why) } }
            waiting.toList().forEach { id -> waiting.remove(id); heldByNetwork += id; update(id) { it.copy(state = DownloadState.PAUSED.name, error = why) } }   // queued ones wait too
            signals.renderPanel()
        } else {
            val ids = heldByNetwork.toList(); heldByNetwork.clear()
            ids.forEach { id -> if (find(id)?.state == DownloadState.PAUSED.name) run(id) }
            if (ids.isNotEmpty()) signals.renderPanel()
        }
    }
    /** The "Choose where to download" dialog and the floating "Downloading file..." pill; set by the composition root. */
    var prompt: DownloadPrompt? = null
    var flyout: DownloadsFlyout? = null
    /** What the list shows for one row: the saved record plus live progress. */
    class Row(val d: BrowserStore.Download, val state: DownloadState, val done: Long, val total: Long, val bytesPerSecond: Double,
              val segs: List<SegmentView> = emptyList(), val threads: Int = 0, val saving: Boolean = false) {
        val stage get() = io.github.mackweb.browser.engine.DownloadStages.of(state, done, total, bytesPerSecond, saving)
        /** The saved link has expired (403/410): offer "Refresh link". */
        val linkExpired get() = state == DownloadState.FAILED && d.kind == "http" && (d.error?.contains("expired", true) == true || d.error?.contains("HTTP 40") == true && d.error?.let { Regex("HTTP (401|403|410)").containsMatchIn(it) } == true)
    }

    /** [profile] is the engine profile of the download, which says whose records it belongs to when another profile is in use. */
    private class Live(val profile: String) {
        @Volatile var done = 0L; @Volatile var total = -1L; @Volatile var speed = 0.0; @Volatile var saving = false
        val meter = io.github.mackweb.browser.engine.SpeedMeter(); @Volatile var job: DownloadJob? = null; @Volatile var resumeWanted = false; @Volatile var blob = false
        /** For a blob: download, the controller whose page is being read. */
        var owner: DownloadController? = null
        var fetcher: BlobFetcher? = null
        var lastT = 0L; var lastDone = 0L
    }

    /** Stores of profiles other than the one in use, for downloads that outlive a profile switch. */
    private val otherStores = HashMap<String, BrowserStore>()
    /** When each site in each tab last started a download without being asked about it. */
    private val automatic = HashMap<String, Long>()
    /** Download questions open for each tab: a page cannot pile up more than [MAX_QUESTIONS] of them. */
    private val asking = HashMap<Int, Int>()
    private var tidying = false
    private val ui get() = signals.ui
    private fun toast(t: String) = signals.toast(t)
    private val partDir get() = File(context.getExternalFilesDir(null) ?: context.cacheDir, "partial").also { it.mkdirs() }
    private fun partOf(id: Long) = File(partDir, "$id.part")
    private fun planOf(id: Long) = File(partDir, "$id.seg")
    /** Exists while the part file is the whole download and only the copy into Downloads is left. */
    private fun doneOf(id: Long) = File(partDir, "$id.done")
    private fun dropPartial(id: Long) { partOf(id).delete(); planOf(id).delete(); doneOf(id).delete(); File(partDir, "$id.seg.tmp").delete() }

    // ---- list ----

    /** What may be listed now: this profile's downloads, and a private one only while a private tab of its profile is in front. */
    fun rows(): List<Row> = allRows().filter { visible(it.d) }

    /** This profile's downloads and every private one, whoever is looking: for the download rules, and for the Start Pages, which filter per tab. */
    fun allRows(): List<Row> {
        tidyLater()
        return (privateRows.filter { it.id !in ended } + store().downloads()).map { row(it) }
    }

    /** True while there are private downloads, listed or not: what shows them has to look again when the tab in front changes. */
    fun hasPrivate() = privateRows.isNotEmpty()

    private fun visible(d: BrowserStore.Download): Boolean {
        val front = tabs?.current
        return DownloadScope.visible(d.priv, d.profile, front?.isPrivate == true, front?.profile, store().suffix == "_guest")
    }

    // ---- the end of a private session ----

    private fun tidyLater() {
        if (tidying) return
        tidying = true
        ui.post { tidying = false; endPrivateSessions(); adoptWaiting() }
    }

    private fun endPrivateSessions() {
        val model = tabs ?: return
        if (privateRows.isEmpty()) return
        val inUse = model.tabs.filter { it.isPrivate }.mapTo(HashSet()) { it.profile }
        val guest = store().suffix == "_guest"
        privateRows.map { it.profile }.distinct().filter { DownloadScope.sessionOver(it, inUse, guest, dlPrefs.privateLockOn) }.forEach { privateSessionEnded(it) }
    }

    /**
     * The private session of engine profile [profile] is over: its downloads leave the list for good. Saved files stay. A transfer
     * that is under way finishes first, as the file was asked for; what was only partly there is deleted.
     */
    fun privateSessionEnded(profile: String) {
        privateRows.filter { it.profile == profile }.forEach { ended += it.id }
        forgetEnded()
    }

    private fun forgetEnded() {
        privateRows.filter { it.id in ended }.forEach { d ->
            val lv = live[d.id]
            // A blob: download cannot finish without its page, so only its save is waited for.
            if (lv != null && (lv.saving || !lv.blob && (d.id in waiting || lv.job != null && d.state != DownloadState.PAUSED.name))) return@forEach
            heldByNetwork.remove(d.id); waiting.remove(d.id); stopTransfer(lv); live.remove(d.id); dropPartial(d.id)
            remove(d); ended.remove(d.id)
        }
    }

    private fun row(d: BrowserStore.Download): Row {
        val lv = live[d.id]
        var state = runCatching { DownloadState.valueOf(d.state) }.getOrDefault(DownloadState.FAILED)
        if (state.isActive && lv == null) state = if (d.kind == "http") DownloadState.PAUSED else DownloadState.FAILED // the process died under it
        if (lv?.job != null) return Row(d, state, lv.done, lv.total.takeIf { it > 0 } ?: d.total, lv.speed, lv.job?.segments().orEmpty(), lv.job?.activeThreads ?: 0, lv.saving)
        val saved = if (d.kind == "http" && state != DownloadState.COMPLETED) PlanState.load(planOf(d.id)) else null
        val kept = saved?.segments?.sumOf { it.written - it.start } ?: lv?.done ?: d.done
        return Row(d, state, kept, lv?.total?.takeIf { it > 0 } ?: saved?.total ?: d.total, lv?.speed ?: 0.0, saved?.segments.orEmpty(), 0, lv?.saving ?: false)
    }

    /** A download of another profile is found too while it is running, queued, held or paused since this run began. */
    /** A profile is being deleted or cleared: its transfers stop and what was only partly there goes. Saved files stay. Before its store is wiped. */
    fun profileWiped(profile: String) {
        val names = setOf(profile, Profiles.privateFor(profile))
        val ids = live.filterValues { it.profile in names }.keys + storeFor(profile).downloads().map { it.id } + privateRows.filter { it.profile in names }.map { it.id }
        ids.toSet().forEach { id ->
            heldByNetwork.remove(id); waiting.remove(id); ended.remove(id); stopTransfer(live.remove(id)); dropPartial(id); dlPrefs.forgetTarget(id); referers.remove(id)
        }
        privateRows.removeAll { it.profile in names }
        startNext()
        signals.renderPanel()
    }

    /** Stops whatever is reading this download: the http job, or the page handing over a blob. */
    private fun stopTransfer(lv: Live?) { lv?.job?.cancel(); lv?.fetcher?.abort() }

    fun find(id: Long): BrowserStore.Download? = privateRows.firstOrNull { it.id == id } ?: store().downloads().firstOrNull { it.id == id }
        ?: live[id]?.profile?.takeUnless { Profiles.isPrivate(it) }?.let { p -> storeFor(p).downloads().firstOrNull { it.id == id } }

    private fun storeFor(profile: String): BrowserStore {
        val suffix = DownloadScope.suffix(profile)
        val inUse = store()
        return if (inUse.suffix == suffix) inUse else otherStores.getOrPut(suffix) { BrowserStore(context.applicationContext, suffix) }
    }

    private fun put(d: BrowserStore.Download) {
        if (d.priv) { val i = privateRows.indexOfFirst { it.id == d.id }; if (i >= 0) privateRows[i] = d else privateRows.add(0, d) }
        else storeFor(d.profile).putDownload(d)
    }

    /** Changes a row that exists; one that was removed (or whose profile was deleted) is not brought back. */
    private fun update(id: Long, f: (BrowserStore.Download) -> BrowserStore.Download) { find(id)?.let { put(f(it)) } }

    private fun remove(d: BrowserStore.Download) {
        dlPrefs.forgetTarget(d.id); referers.remove(d.id)
        if (d.priv) privateRows.removeAll { it.id == d.id } else storeFor(d.profile).removeDownload(d.id)
    }

    private fun newId() = System.currentTimeMillis() * 1000 + (System.nanoTime() % 1000)

    // ---- starting ----

    /** A blob: download is being read out of [tab]'s page. */
    fun fetchingFrom(tab: EngineTab) = live.values.any { it.blob && it.fetcher?.reading(tab) == true }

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

    /**
     * "Download link" on a long-press. The address alone often names a file badly, so the server is asked for its name and type
     * first; unlike [probeSize] with the tab's cookies, as the user has asked for this file. That holds for a tab that blocks
     * third-party cookies too, and on every redirect: an explicit download must reach a file behind a sign-in on another site.
     * ("Share image" does not: see [io.github.mackweb.browser.engine.ImageShare.cookies].)
     */
    fun requestLink(tab: EngineTab, url: String) {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return
        val userAgent = tab.userAgent; val page = tab.url; val profile = tab.profile
        toast(context.getString(R.string.preparing_download))
        pool.execute {
            val info = PageFetch(userAgent, page, { u -> cookiesOnMain(u, profile) }, timeoutMs = 8_000).head(url)
            // Closed or locked meanwhile: nothing is started for a tab that is gone.
            ui.post { if (tabs?.tabs?.contains(tab) != false) request(tab, url, userAgent, LinkDownload.disposition(url, info), info?.mime, info?.length ?: -1) }
        }
    }

    private fun dispatch(tab: EngineTab, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?, contentLength: Long) {
        val scheme = url.substringBefore(':').lowercase()
        when (scheme) {
            "http", "https" -> ask(DownloadNames.resolve(url, contentDisposition, mimeType), contentLength, url, tab) { name, to -> startHttp(tab, url, name, mimeType, userAgent, to) }
            "data" -> {
                val data = DataUrl.decode(url) ?: return toast(context.getString(R.string.download_unreadable))
                val name = DownloadNames.resolve(url, contentDisposition, mimeType ?: data.mime)
                ask(name, data.bytes.size.toLong(), null, tab) { n, to -> saveData(tab, n, data, to) }
            }
            "blob" -> ask(DownloadNames.resolve(url, contentDisposition, mimeType), contentLength, null, tab) { name, to -> startBlob(tab, url, name, mimeType, to) }
            else -> toast(context.getString(R.string.download_unsupported))
        }
    }

    /**
     * "Choose where to download" (when Settings > Downloads > Ask where to save files is on), otherwise straight to the last chosen folder.
     * With the setting off it still asks for a tab that is not on screen, and for a site that just started one unasked ([DownloadConsent]).
     * The dialog opens at once; an unknown size of an http file is asked for with a quick HEAD request while it is open.
     */
    private fun ask(name: String, size: Long, probeUrl: String?, tab: EngineTab, go: (String, SaveTarget) -> Unit) {
        val p = prompt
        val start = { n: String, t: SaveTarget -> go(finalName(n, t), t) }
        val model = tabs
        val inFront = model == null || model.current === tab || model.split === tab
        val site = HttpHops.referer(tab.url, tab.url).orEmpty()
        val key = "${tab.id} $site"
        val now = android.os.SystemClock.elapsedRealtime()
        if (p == null || !DownloadConsent.mustAsk(dlPrefs.askWhere, inFront, automatic[key], now, tab.usedRecently)) { automatic[key] = now; start(FileNames.sanitize(name), dlPrefs.target); return }
        val open = asking[tab.id] ?: 0
        if (open >= MAX_QUESTIONS) return toast(context.getString(R.string.downloads_blocked))
        asking[tab.id] = open + 1
        val userAgent = tab.userAgent
        p.show(name, size, probeUrl?.takeIf { inFront && size <= 0 }?.let { u -> { cb: (Long) -> Unit -> probeSize(u, userAgent, cb) } },
            from = site.substringAfter("://").trimEnd('/').takeIf { !dlPrefs.askWhere || !inFront }, closed = { asking[tab.id] = ((asking[tab.id] ?: 1) - 1).coerceAtLeast(0) }, go = start)
    }

    /** The size for the dialog, asked without cookies or the page's address: the user has not said yes to anything yet. */
    private fun probeSize(url: String, userAgent: String, cb: (Long) -> Unit) = pool.execute {
        val total = try {
            SegmentDownloader(url, File(context.cacheDir, "probe.part"), File(context.cacheDir, "probe.seg"), userAgent, null,
                { null }, { _, _ -> }, 1, backoff).check().total
        } catch (_: Exception) { -1L }
        ui.post { cb(total) }
    }

    /** [name] made unique in the target folder (and among downloads still running into it): `file (1).dat`. */
    private fun finalName(name: String, target: SaveTarget): String {
        // Downloads of other profiles and hidden private ones write to the same folder too.
        val busy = (allRows() + live.keys.mapNotNull { id -> find(id)?.let { row(it) } })
            .filter { !it.state.isFinished() && dlPrefs.targetOf(it.d.id) == target }.map { it.d.name }.distinct()
        val unique = FileNames.unique(name, saver.existingNames(target) + busy)
        if (unique != name) toast(context.getString(R.string.file_exists_using, name, unique))
        return unique
    }
    private fun DownloadState.isFinished() = this == DownloadState.COMPLETED || this == DownloadState.FAILED || this == DownloadState.CANCELED

    private fun base(tab: EngineTab, url: String, name: String, mime: String?, kind: String, ua: String?) =
        BrowserStore.Download(newId(), name, if (kind == "http") url else tab.url, kind, mime, DownloadState.QUEUED.name, 0, -1, null, null,
            tab.profile, ua ?: tab.userAgent, null, tab.isPrivate)

    private fun startHttp(tab: EngineTab, url: String, name: String, mime: String?, ua: String?, to: SaveTarget) {
        val d = base(tab, url, name, mime, "http", ua)
        dlPrefs.setTargetOf(d.id, to)
        live[d.id] = Live(d.profile); put(d); HttpHops.referer(tab.url, tab.url)?.let { referers[d.id] = it }; flyout?.onDownloadStarted(); run(d.id); signals.renderPanel()
    }

    private fun saveData(tab: EngineTab, name: String, data: DataUrl, to: SaveTarget) {
        val d = base(tab, "", name, data.mime, "data", null).copy(done = data.bytes.size.toLong(), total = data.bytes.size.toLong())
        dlPrefs.setTargetOf(d.id, to); flyout?.onDownloadStarted()
        val lv = Live(d.profile); lv.saving = true; live[d.id] = lv; put(d); signals.renderPanel()
        pool.execute {
            try {
                val p = saver.saveDownload(data.bytes, name, data.mime, dlPrefs.targetOf(d.id))
                ui.post { current().finishSaved(d.id, p.uri?.toString(), if (p.uri == null) "Android would not save the file" else null, p.fellBack) }
            } catch (t: Throwable) { android.util.Log.w("MdxDl", "save failed: $t"); ui.post { current().finishSaved(d.id, null, "Could not save the file") } }
        }
    }

    private fun startBlob(tab: EngineTab, url: String, name: String, mime: String?, to: SaveTarget) {
        val d = base(tab, url, name, mime, "blob", null)
        dlPrefs.setTargetOf(d.id, to)
        val lv = Live(d.profile); lv.blob = true; lv.owner = this; live[d.id] = lv; put(d.copy(state = DownloadState.RUNNING.name)); flyout?.onDownloadStarted(); signals.renderPanel()
        val fetcher = BlobFetcher(tab, url, partOf(d.id), ui,
            onProgress = { done, total -> track(d.id, done, total) },
            onDone = { m -> current().let { c -> c.update(d.id) { it.copy(mime = m ?: it.mime) }; c.saveFromPart(d.id) } },
            onError = { msg -> current().let { c -> live[d.id]?.let { it.speed = 0.0 }; c.update(d.id) { it.copy(state = DownloadState.FAILED.name, error = msg) }; c.signals.renderPanel() } })
        lv.fetcher = fetcher; fetcher.start()
    }

    // ---- http job ----

    private fun cookiesOnMain(url: String, profile: String): String? = engine.cookiesFromWorker(ui, url, profile)

    private fun track(id: Long, done: Long, total: Long) {
        val lv = live[id] ?: return; val now = System.currentTimeMillis()
        lv.done = done; lv.total = total
        lv.speed = lv.meter.add(now, done).let { if (it > 0.0) it else lv.speed }
        if (now - lv.lastT >= 5_000) { lv.lastT = now; android.util.Log.i("MdxDl", "speed: done=$done shown=${lv.speed.toLong()} B/s") }
    }

    private fun run(id: Long) {
        val d = find(id) ?: return; val lv = live.getOrPut(id) { Live(d.profile) }
        if (lv.job != null) { lv.resumeWanted = true; return }
        if (lv.saving) return
        // All the bytes are here and only the copy into Downloads failed (or the process died first): nothing to fetch again.
        if (doneOf(id).exists() && partOf(id).exists()) {
            heldByNetwork.remove(id); waiting.remove(id); update(id) { it.copy(state = DownloadState.RUNNING.name, error = null) }; saveFromPart(id); return
        }
        if (dlPrefs.wifiOnly && !onWifi()) {
            toast(context.getString(R.string.waiting_wifi_toast))
            heldByNetwork += id   // continues by itself when Wi-Fi is back
            update(id) { it.copy(state = DownloadState.PAUSED.name, error = "Waiting for Wi-Fi") }; signals.renderPanel(); return
        }
        if (runningCount() >= dlPrefs.maxConcurrent) {
            if (!waiting.contains(id)) waiting.add(id)
            update(id) { it.copy(state = DownloadState.QUEUED.name, error = null) }; signals.renderPanel(); return
        }
        start(id, d, lv)
    }

    private fun runningCount() = live.values.count { it.job != null }

    private fun onWifi(): Boolean {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun askNotifications() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && !dlPrefs.notifAsked && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            dlPrefs.notifAsked = true
            (context as? android.app.Activity)?.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4107)
        }
    }

    private fun start(id: Long, d: BrowserStore.Download, lv: Live) {
        heldByNetwork.remove(id)
        askNotifications(); DownloadService.ensure(context)
        update(id) { it.copy(state = DownloadState.RUNNING.name, error = null) }
        val part = partOf(id); val plan = planOf(id)
        val saved = PlanState.load(plan)
        val threads = dlPrefs.effectiveThreads
        val legacyPartial = part.exists() && part.length() > 0 && !plan.exists()   // a single-stream partial from an older build: keep and finish it that way
        val segmented = plan.exists() || (threads > 1 && !legacyPartial)
        lv.done = saved?.segments?.sumOf { it.written - it.start } ?: if (segmented) 0L else part.length(); lv.meter.reset(); lv.speed = 0.0
        val cookies = { u: String -> cookiesOnMain(u, d.profile) }
        val progress = { done: Long, total: Long -> track(id, done, total) }
        val from = referers[id] ?: d.url   // the jobs send only the origin, and nothing from https to http
        val job: DownloadJob = if (segmented) SegmentDownloader(d.url, part, plan, d.ua, from, cookies, progress, threads.coerceAtLeast(2).let { if (dlPrefs.threads == 1) 1 else it }, backoff, d.etag, d.total, log = { android.util.Log.i("MdxDl", it) })
        else HttpDownloadJob(d.url, part, d.ua, cookies, progress, d.etag, d.total, from)
        lv.job = job
        pool.execute {
            // run() reports network trouble as a FAILED result; anything else it throws must also end as a failed row, not a dead app
            val r = try { job.run() } catch (t: Throwable) { android.util.Log.w("MdxDl", "job died: $t"); HttpDownloadJob.Result(HttpDownloadJob.Outcome.FAILED, "Download failed") }
            ui.post { current().onJobEnd(id, job, r) }
        }
    }

    /** Starts waiting downloads while there is room. */
    private fun startNext() {
        while (runningCount() < dlPrefs.maxConcurrent) {
            val next = waiting.poll() ?: return
            val d = find(next) ?: continue
            if (DownloadState.valueOf(d.state) != DownloadState.QUEUED) continue
            // A queued download must obey "Wi-Fi only" and a missing network too: it used to start on mobile data when its turn came.
            val online = isOnline()
            if (io.github.mackweb.browser.engine.DownloadNetworkRules.mustHold(dlPrefs.wifiOnly, online, onWifi())) {
                heldByNetwork += next
                update(next) { it.copy(state = DownloadState.PAUSED.name, error = io.github.mackweb.browser.engine.DownloadNetworkRules.reason(dlPrefs.wifiOnly, online)) }
                continue
            }
            val lv = live.getOrPut(next) { Live(d.profile) }
            if (lv.job == null) start(next, d, lv)
        }
    }

    private fun onJobEnd(id: Long, job: DownloadJob, r: HttpDownloadJob.Result) {
        // The row was deleted while its job ran: there is nothing to update, but the job may have written its files again on the way
        // out (the plan holds the address), and a queued download may now start.
        if (live[id] == null) dropPartial(id)
        val lv = live[id] ?: run { startNext(); signals.renderPanel(); return }
        lv.job = null; lv.speed = 0.0
        if (find(id) == null) { live.remove(id); dropPartial(id); startNext(); signals.renderPanel(); return }   // its profile was deleted
        val part = partOf(id)
        when (r.outcome) {
            HttpDownloadJob.Outcome.PAUSED -> {
                // a pause by the user clears any "Waiting for ..." note; a pause by the network watcher keeps it
                update(id) { it.copy(state = DownloadState.PAUSED.name, done = lv.done, total = job.total, etag = job.validator, error = if (id in heldByNetwork) it.error else null) }
                if (lv.resumeWanted) { lv.resumeWanted = false; run(id) }
            }
            HttpDownloadJob.Outcome.CANCELED -> { dropPartial(id); heldByNetwork.remove(id); update(id) { it.copy(state = DownloadState.CANCELED.name, done = 0) }; live.remove(id) }
            // The connection dropped: that is a wait, not a failure. The bytes are kept and it continues when the network is back.
            HttpDownloadJob.Outcome.FAILED -> if (!isOnline()) { heldByNetwork += id; update(id) { it.copy(state = DownloadState.PAUSED.name, error = "Waiting for network", done = lv.done, total = job.total, etag = job.validator) } }
                else update(id) { it.copy(state = DownloadState.FAILED.name, error = r.message, done = lv.done, total = job.total, etag = job.validator) }
            HttpDownloadJob.Outcome.COMPLETED -> { update(id) { it.copy(done = part.length(), total = part.length(), etag = job.validator) }; runCatching { doneOf(id).createNewFile() }; saveFromPart(id) }
        }
        forgetEnded()
        startNext()
        signals.renderPanel()
    }

    // ---- service and notification hooks ----

    /** Totals over what is moving right now, for the notification. Safe to call from the main thread. */
    fun liveSummary(): DownloadNotifier.Summary {
        val running = live.values.filter { it.job != null }
        val withSize = running.filter { it.total > 0 }
        return DownloadNotifier.Summary(running.size, waiting.size, withSize.sumOf { it.done }, withSize.sumOf { it.total }, running.sumOf { it.speed },
            running.sumOf { it.job?.activeThreads ?: 0 }, running.size)
    }

    fun pauseAll() {
        val held = heldByNetwork.toList()
        heldByNetwork.clear()   // also covers those only waiting for the network
        live.values.forEach { it.resumeWanted = false }
        held.forEach { h -> update(h) { it.copy(error = null) } }
        waiting.toList().forEach { w -> waiting.remove(w); update(w) { it.copy(state = DownloadState.PAUSED.name) } }
        live.forEach { (id, lv) -> lv.job?.let { job -> job.pause(); update(id) { it.copy(state = DownloadState.PAUSED.name) } } }
    }

    fun cancelAll() {
        waiting.toList().forEach { cancel(it) }
        // What is running, held or paused. A finished or failed row, and a file being saved, are left as they are.
        live.filter { (id, lv) -> !lv.saving && find(id)?.state.let { it == DownloadState.RUNNING.name || it == DownloadState.QUEUED.name || it == DownloadState.PAUSED.name } }
            .keys.toList().forEach { cancel(it) }
    }

    /** Swaps in a fresh link for a failed/expired download when it serves the same file, then continues from the saved bytes. */
    fun refreshLink(id: Long, newUrl: String, done: (String?) -> Unit) {
        val d = find(id) ?: return done(context.getString(R.string.download_not_found))
        if (!newUrl.startsWith("http://") && !newUrl.startsWith("https://")) return done(context.getString(R.string.paste_full_link))
        pool.execute {
            val msg: String? = try {
                val probe = SegmentDownloader(newUrl, partOf(id), planOf(id), d.ua, referers[id], { u -> cookiesOnMain(u, d.profile) }, { _, _ -> }, 1, backoff)
                val info = probe.check()
                val saved = PlanState.load(planOf(id))
                val knownTotal = saved?.total ?: d.total
                val knownTag = saved?.validator ?: d.etag
                if (knownTotal > 0 && info.total > 0 && !ThreadPolicy.sameFile(knownTotal, knownTag, info.total, info.validator)) context.getString(R.string.link_different_file)
                else {
                    saved?.let { PlanState.save(planOf(id), PlanState(newUrl, it.total, it.validator ?: info.validator, it.segments)) }
                    ui.post { current().let { c -> c.update(id) { it.copy(url = newUrl, state = DownloadState.PAUSED.name, error = null, etag = it.etag ?: info.validator) }; c.run(id); c.signals.renderPanel() } }
                    null
                }
            } catch (e: Exception) { DownloadFlyoutText.friendlyError(e.message) ?: context.getString(R.string.link_unreachable) }
            ui.post { done(msg) }
        }
    }

    private fun saveFromPart(id: Long) {
        val d = find(id) ?: return; val part = partOf(id)
        // A blob download has no job to stop, so it can finish after Cancel deleted its part file: there is nothing to save then.
        if (d.state == DownloadState.CANCELED.name || !part.exists()) { live.remove(id); signals.renderPanel(); return }
        live.getOrPut(id) { Live(d.profile) }.saving = true; signals.renderPanel()
        pool.execute {
            // Anything thrown here (file gone, provider refused, storage full) must end as a failed row, never as a dead app.
            try {
                val t0 = System.currentTimeMillis(); val len = part.length()
                val p = saver.saveDownload(part, d.name, d.mime, dlPrefs.targetOf(id))
                android.util.Log.i("MdxDl", "published ${len} bytes in ${System.currentTimeMillis() - t0} ms")
                if (p.uri != null) { part.delete(); doneOf(id).delete() }
                ui.post { current().finishSaved(id, p.uri?.toString(), if (p.uri == null) "Android would not save the file" else null, p.fellBack) }
            } catch (t: Throwable) {
                android.util.Log.w("MdxDl", "save failed: $t")
                ui.post { current().finishSaved(id, null, "Could not save the file") }
            }
        }
    }

    private fun finishSaved(id: Long, uri: String?, error: String?, fellBack: Boolean = false) {
        val lv = live[id]
        update(id) {
            val size = maxOf(it.total, it.done, lv?.done ?: 0, lv?.total ?: 0)
            it.copy(state = (if (uri != null) DownloadState.COMPLETED else DownloadState.FAILED).name, uri = uri, error = error, done = size, total = size)
        }
        val d = find(id)
        live.remove(id)
        if (fellBack) {
            toast(context.getString(R.string.folder_gone_saved))
            (dlPrefs.target as? SaveTarget.Tree)?.let { saver.forgetTree(it.uri); dlPrefs.target = SaveTarget.Downloads("") }   // the next download starts on Downloads, not on a dead folder
        }
        // The name of a private download is not shown over a normal tab.
        if (uri != null && d != null && visible(d) && d.id !in ended && flyout?.isShowing != true) signals.showPill(context.getString(R.string.saved_named, d.name), listOf(context.getString(R.string.open) to { saver.open(uri, d.mime) }, context.getString(R.string.share) to { saver.share(uri, d.mime) }))
        forgetEnded()
        signals.renderPanel()
    }

    // ---- controls ----

    fun pause(id: Long) { heldByNetwork.remove(id); waiting.remove(id); live[id]?.resumeWanted = false; live[id]?.job?.pause(); update(id) { it.copy(state = DownloadState.PAUSED.name, error = null) }; live[id]?.speed = 0.0 }
    fun resume(id: Long) { val d = find(id) ?: return; if (d.kind == "http") run(id) }
    fun cancel(id: Long) {
        val lv = live[id]
        heldByNetwork.remove(id); waiting.remove(id)
        if (lv?.job != null) lv.job?.cancel() else { lv?.fetcher?.abort(); dropPartial(id); update(id) { it.copy(state = DownloadState.CANCELED.name, done = 0) }; live.remove(id) }
    }
    fun retry(id: Long) {
        val d = find(id) ?: return; if (d.kind != "http") return
        if (d.state == DownloadState.CANCELED.name) { dropPartial(id); update(id) { it.copy(done = 0, total = -1, etag = null) } }
        run(id)
    }
    fun open(id: Long) { val d = find(id) ?: return; if (!d.uri.isNullOrBlank() && saver.exists(d.uri)) { if (!saver.open(d.uri, d.mime)) toast(context.getString(R.string.no_app_for_file)) } else toast(context.getString(R.string.file_gone)) }
    fun share(id: Long) { val d = find(id) ?: return; if (!d.uri.isNullOrBlank() && saver.exists(d.uri)) saver.share(d.uri, d.mime) else toast(context.getString(R.string.file_gone)) }

    /** Removes the entry. For a finished download this also deletes the saved file; for a running one it stops it first. */
    fun delete(id: Long) {
        val d = find(id) ?: return
        heldByNetwork.remove(id); waiting.remove(id); stopTransfer(live.remove(id)); dropPartial(id)
        if (d.state == DownloadState.COMPLETED.name) saver.delete(d.uri)
        remove(d)
    }

    /**
     * "Clear finished" (all = false) drops completed, failed and canceled rows and leaves running and paused ones alone; "Clear all" also cancels those.
     * Files already saved are kept unless [deleteFiles]. Returns how many rows went.
     */
    fun clear(all: Boolean, deleteFiles: Boolean, only: (BrowserStore.Download) -> Boolean = { true }): Int {
        var n = 0
        rows().filter { io.github.mackweb.browser.engine.DownloadClear.removes(it.state, all) && only(it.d) }.forEach { r ->
            val d = r.d; val id = d.id
            heldByNetwork.remove(id); waiting.remove(id); stopTransfer(live.remove(id)); dropPartial(id)
            if (deleteFiles && d.state == DownloadState.COMPLETED.name) saver.delete(d.uri)
            remove(d)
            n++
        }
        return n
    }

    /** Pre-Step-4 ContextMenu hook kept for callers that only know a URL. */
    fun exists(d: BrowserStore.Download) = saver.exists(d.uri)

    /** What outlives a rebuilt Activity: the transfers go on, and the controller of the new one takes them over. */
    private companion object {
        const val MAX_QUESTIONS = 5
        val live = ConcurrentHashMap<Long, Live>()
        val privateRows = CopyOnWriteArrayList<BrowserStore.Download>()
        /** Private downloads whose session is over, listed nowhere and removed as soon as their transfer ends. */
        val ended: MutableSet<Long> = ConcurrentHashMap.newKeySet()
        /** Downloads stopped because the network went away or became metered; they continue by themselves when it is back. */
        val heldByNetwork: MutableSet<Long> = ConcurrentHashMap.newKeySet()
        val waiting = java.util.concurrent.ConcurrentLinkedQueue<Long>()
        val referers = ConcurrentHashMap<Long, String>()
        val pool = Executors.newCachedThreadPool()
        val backoff = HostBackoff()
        /** The clean-up of leftover files has run in this process. */
        var swept = false
    }
}
