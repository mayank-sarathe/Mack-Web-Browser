package io.github.mackweb.browser.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.LruCache
import android.widget.ImageView
import io.github.mackweb.browser.engine.FaviconCache
import io.github.mackweb.browser.engine.FaviconFetcher
import io.github.mackweb.browser.engine.IconHttp
import io.github.mackweb.browser.engine.IconRank
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Site icons for bookmarks, shortcuts, favourites, history and custom search engines. Icons the pages report are kept as they arrive; the rest are
 * fetched in the background from the site itself (apple-touch-icon, icon link, /favicon.ico) and, if the user allows it, from DuckDuckGo's icon
 * service. Everything lives under `filesDir/favicons/` (see [FaviconCache]). A letter monogram shows only while nothing is available.
 */
class FaviconStore(private val context: Context, private val prefs: android.content.SharedPreferences) : MyIcons {
    private val cache = FaviconCache(java.io.File(context.filesDir, "favicons"))
    private val bitmaps = LruCache<String, Bitmap>(96)
    private val pool = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())
    private val inFlight = HashSet<String>()
    private val upgraded = HashSet<String>()
    private val bound = ArrayList<Pair<WeakReference<ImageView>, String>>()
    /** Called on the main thread when [host] has a new icon (the start page uses it to refresh its tiles). */
    var onIcon: ((String) -> Unit)? = null

    /** "Use an icon service when a site gives none": off means only the site itself is ever contacted. */
    var allowService: Boolean
        get() = prefs.getBoolean(PrefKeys.FAVICON_SERVICE, true)
        set(v) { prefs.edit().putBoolean(PrefKeys.FAVICON_SERVICE, v).apply() }

    private val fetcher = FaviconFetcher(IconHttp { url, max -> download(url, max) })

    fun hostOf(url: String?): String? = url?.let { io.github.mackweb.browser.shields.ShieldsRequestFilter.hostOf(it) }?.removePrefix("www.")?.takeIf { it.isNotEmpty() }

    /** The cached icon, or null. Never touches the network. */
    fun bitmap(host: String): Bitmap? {
        val k = cache.key(host)
        bitmaps.get(k)?.let { return it }
        val b = cache.peek(host)?.let { decode(it) } ?: return null
        bitmaps.put(k, b); return b
    }

    /** Starts a background fetch when there is no good icon yet. Safe to call often. */
    fun request(host: String) {
        val k = cache.key(host)
        if (k.isEmpty()) return
        val rank = cache.rank(host)
        if (rank != null && (rank != IconRank.TAB || k in upgraded)) return
        if (rank == null && cache.recentlyMissed(host)) return
        synchronized(inFlight) { if (!inFlight.add(k)) return }
        if (rank != null) upgraded += k
        val since = cache.age
        pool.execute {
            try {
                val found = fetcher.fetch(host, allowService)
                if (found != null) { if (cache.put(host, found.bytes, found.rank, since)) { bitmaps.remove(k); main.post { changed(host) } } }
                else if (rank == null) cache.markMissed(host, since)
            } catch (_: Exception) { if (rank == null) cache.markMissed(host, since) } finally { synchronized(inFlight) { inFlight.remove(k) } }
        }
    }

    /** An icon the page itself reported (`onReceivedIcon`). It never replaces a better one fetched from the site. */
    fun capture(url: String?, icon: Bitmap?) {
        val host = hostOf(url) ?: return
        if (icon == null || icon.width < 8 || !io.github.mackweb.browser.engine.UrlPolicy.isNavigable(url ?: return)) return
        val since = cache.age
        pool.execute {
            val out = ByteArrayOutputStream().also { icon.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (cache.put(host, out.toByteArray(), IconRank.TAB, since)) { bitmaps.remove(cache.key(host)); main.post { changed(host) } }
        }
    }

    /** `data:` URL of the cached icon for the start page, or null. */
    fun dataUrl(host: String): String? = cache.peek(host)?.let { "data:image/png;base64," + Base64.encodeToString(it, Base64.NO_WRAP) }

    /** Cached icons of [hosts] as `{host: dataUrl}`; the ones still missing are requested and arrive later through [onIcon]. */
    override fun iconsJson(hosts: Collection<String>): org.json.JSONObject = org.json.JSONObject().also { o ->
        hosts.map { it.removePrefix("www.") }.filter { it.isNotEmpty() }.distinct().forEach { h -> dataUrl(h)?.let { o.put(h, it) }; request(h) }
    }

    /** Binds [view] to the icon of [host]: the letter now, the real icon as soon as it exists. */
    fun bind(view: ImageView, host: String, letterDrawable: android.graphics.drawable.Drawable) {
        val h = host.removePrefix("www.")
        val bmp = bitmap(h)
        if (bmp != null) { view.setImageBitmap(bmp); return }
        view.setImageDrawable(letterDrawable)
        if (h.isEmpty()) return
        synchronized(bound) { bound.removeAll { it.first.get() == null }; bound += WeakReference(view) to cache.key(h) }
        request(h)
    }

    private fun changed(host: String) {
        val k = cache.key(host)
        val bmp = bitmap(host)
        synchronized(bound) { bound.removeAll { it.first.get() == null } ; bound.filter { it.second == k }.forEach { p -> p.first.get()?.let { v -> if (bmp != null) v.setImageBitmap(bmp) } } }
        onIcon?.invoke(host)
    }

    /** Hosts whose icons stay: what the user saved (bookmarks, Start Page tiles, own search engines) and what is still in history. Set by the composition root. */
    var saved: () -> Collection<String> = { emptyList() }

    /** History was cleared: every icon but those of [saved] is deleted, so no cleared host name stays on disk. */
    fun forgetVisited() { cache.keepOnly(saved()); dropped() }

    /** "Forget this site": the icons of [site] and its subdomains. */
    fun forgetSite(site: String) { cache.forgetSite(site, saved()); dropped() }

    private fun dropped() { bitmaps.evictAll(); upgraded.clear() }

    private fun decode(b: ByteArray): Bitmap? = try { BitmapFactory.decodeByteArray(b, 0, b.size) } catch (_: Exception) { null }

    private fun download(url: String, max: Int): ByteArray? {
        if (!url.startsWith("https://")) return null
        return try {
            val c = io.github.mackweb.browser.engine.NetRoute.open(URL(url))
            c.connectTimeout = 6000; c.readTimeout = 6000; c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "MackWebBrowser/1.0"); c.setRequestProperty("Accept", "text/html,image/*,*/*;q=0.5")
            try {
                if (c.responseCode !in 200..299) return null
                val out = ByteArrayOutputStream()
                c.inputStream.use { ins -> val buf = ByteArray(8192); while (true) { val n = ins.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > max) return null } }
                out.toByteArray()
            } finally { c.disconnect() }
        } catch (_: Exception) { null }
    }

    companion object {
        /** Set once by the composition root so any [Kit] can build icon views without extra constructor arguments. */
        @Volatile var shared: FaviconStore? = null
    }
}
