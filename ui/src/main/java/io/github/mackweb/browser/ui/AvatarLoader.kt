package io.github.mackweb.browser.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import java.net.HttpURLConnection
import java.net.URL

/** When a profile's Google photo has to be fetched, and what size to ask for. Pure, unit-tested. */
object AvatarPolicy {
    fun needsDownload(a: GoogleAccount?, fileLength: Long) = a?.photoUrl?.startsWith("https://") == true && fileLength <= 0L
    /** Google photo URLs end in `=s96-c`; ask for 256 px. */
    fun sized(url: String) = url.replace(Regex("=s\\d+(-c)?$"), "=s256-c")
    fun plausible(bytes: ByteArray) = bytes.size in 200..2_000_000
}

/**
 * Downloads a profile's Google photo to `avatar_<id>.img`. A download that fails (offline, timeout) leaves no file, so [retryMissing] picks
 * it up again on the next launch and whenever the device gets a network ([watchNetwork]).
 */
class AvatarLoader(
    private val repo: ProfileRepository, private val log: (String) -> Unit = {},
    private val fetch: (String) -> ByteArray? = ::httpGet, private val valid: (ByteArray) -> Boolean = { AvatarPolicy.plausible(it) && android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) != null },
    private val runInBackground: (() -> Unit) -> Unit = { Thread(it).start() },
    private val onMain: (() -> Unit) -> Unit = { Handler(Looper.getMainLooper()).post(it) },
) {
    private val inFlight = HashSet<String>()

    fun download(id: String) {
        val url = repo.get(id)?.account?.photoUrl?.takeIf { it.startsWith("https://") } ?: return
        synchronized(inFlight) { if (!inFlight.add(id)) return }
        runInBackground {
            val ok = try {
                val bytes = fetch(AvatarPolicy.sized(url))
                if (bytes != null && valid(bytes)) { repo.avatarFile(id).writeBytes(bytes); true } else false
            } catch (e: Exception) { log("avatar download failed: ${e.javaClass.simpleName}"); false }
            synchronized(inFlight) { inFlight.remove(id) }
            if (ok) onMain { repo.avatarChanged?.invoke() } else log("avatar for profile ${id.take(4)} will be retried")
        }
    }

    /** Fetches every signed-in profile's photo that is missing on disk. */
    fun retryMissing() { repo.all().forEach { if (AvatarPolicy.needsDownload(it.account, repo.avatarFile(it.id).length())) download(it.id) } }

    private var watcher: ConnectivityManager.NetworkCallback? = null
    private var watching: ConnectivityManager? = null

    /** Retries missing photos whenever a network appears. Safe to call twice; pair it with [close]. */
    @android.annotation.SuppressLint("MissingPermission") // ACCESS_NETWORK_STATE is in the app manifest
    fun watchNetwork(context: Context) {
        if (watcher != null) return
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() { override fun onAvailable(network: Network) { onMain { retryMissing() } } }
        try { cm.registerDefaultNetworkCallback(cb); watcher = cb; watching = cm }
        catch (e: Exception) { log("network watch unavailable: ${e.javaClass.simpleName}") }
    }

    /** Unregisters the network callback so nothing outlives the activity. Idempotent. */
    fun close() {
        val cb = watcher ?: return
        watcher = null
        try { watching?.unregisterNetworkCallback(cb) } catch (_: Exception) { /* already gone */ }
        watching = null
    }

    companion object {
        fun httpGet(url: String): ByteArray? {
            val c = io.github.mackweb.browser.engine.NetRoute.open(URL(url))
            c.connectTimeout = 6000; c.readTimeout = 8000
            return if (c.responseCode in 200..299) c.inputStream.use { it.readBytes() } else null
        }
    }
}
