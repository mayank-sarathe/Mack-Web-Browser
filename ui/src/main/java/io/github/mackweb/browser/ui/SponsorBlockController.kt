package io.github.mackweb.browser.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.NetRoute
import io.github.mackweb.browser.engine.SponsorBlock
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Optional SponsorBlock for YouTube. Off by default; while off, no request is made and no script is injected.
 * When on, a watch page triggers one lookup by SHA-256 prefix (never the video id) and the page-side skipper seeks past the chosen categories.
 */
class SponsorBlockController private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("sponsorblock", Context.MODE_PRIVATE)
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "mdx-sponsorblock").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LinkedHashMap<String, List<SponsorBlock.Segment>>(32, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, List<SponsorBlock.Segment>>?) = size > 64 }
    private val asked = HashSet<String>()

    var enabled: Boolean
        get() = prefs.getBoolean("on", SponsorBlock.DEFAULT_ON)
        set(v) { prefs.edit().putBoolean("on", v).apply(); if (!v) synchronized(cache) { cache.clear(); asked.clear() } }

    var categories: Set<String>
        get() = prefs.getStringSet("cats", SponsorBlock.DEFAULT_CATEGORIES)!!.filter { it in SponsorBlock.CATEGORIES }.toSet().ifEmpty { SponsorBlock.DEFAULT_CATEGORIES }
        set(v) { prefs.edit().putStringSet("cats", v.filter { it in SponsorBlock.CATEGORIES }.toSet().ifEmpty { SponsorBlock.DEFAULT_CATEGORIES }).apply(); synchronized(cache) { cache.clear(); asked.clear() } }

    /** Called when a tab's URL or load progress changes. Cheap when off or when the page is not a YouTube video. */
    fun onPage(tab: EngineTab, url: String) {
        if (!enabled) return
        val id = SponsorBlock.videoIdOf(url) ?: return
        tab.runScript(SponsorBlock.SCRIPT)
        val cats = categories
        val key = id + cats.sorted().joinToString()
        val hit = synchronized(cache) { cache[key] }
        if (hit != null) { tab.runScript(SponsorBlock.deliver(id, hit)); return }
        if (!synchronized(cache) { asked.add(key) }) return
        io.execute {
            // The reply comes from someone else's server: nothing it sends may end the process. An Error keeps the key in `asked`,
            // so the same reply is not fetched again; an ordinary failure (network, HTTP) is retried later.
            val segs = try { fetch(id, cats) }
            catch (_: Exception) { synchronized(cache) { asked.remove(key) }; return@execute }
            catch (_: OutOfMemoryError) { return@execute }
            catch (_: StackOverflowError) { return@execute }
            synchronized(cache) { cache[key] = segs }
            main.post { if (enabled) tab.runScript(SponsorBlock.deliver(id, segs)) }
        }
    }

    private fun fetch(id: String, cats: Set<String>): List<SponsorBlock.Segment> {
        val c = NetRoute.open(URL(SponsorBlock.requestUrl(id, cats)))
        c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "MackWebBrowser-SponsorBlock")
        try {
            return when (c.responseCode) {
                200 -> c.inputStream.use(SponsorBlock::readReply)?.let { SponsorBlock.segmentsFor(id, cats, it) } ?: emptyList() // too large: ignored
                404 -> emptyList() // no segments for any video with this prefix
                else -> throw java.io.IOException("HTTP ${c.responseCode}")
            }
        } finally { c.disconnect() }
    }

    companion object {
        @Volatile private var inst: SponsorBlockController? = null
        fun of(context: Context): SponsorBlockController = inst ?: synchronized(this) { inst ?: SponsorBlockController(context.applicationContext).also { inst = it } }
    }
}
