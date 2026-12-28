package io.github.mackweb.browser.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import com.github.luben.zstd.ZstdInputStream
import io.github.mackweb.browser.engine.TranslateModels
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * The language models on the device, and their download from Mozilla: only from the address [TranslateModels] allows, checked
 * against the pinned size and SHA-256 before and after unpacking. One download at a time.
 */
internal class TranslationModelStore(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.filesDir, "translate-models")
    private val main = Handler(Looper.getMainLooper())

    enum class Outcome { DONE, STOPPED, NOT_ON_WIFI, NO_SPACE, FAILED }

    private companion object {
        /** Shared, so a second window queues behind the first and no thread is left over from a closed one. */
        val worker by lazy { Executors.newSingleThreadExecutor() }
    }

    fun file(folder: String, name: String) = File(File(root, folder), name)

    fun has(model: TranslateModels.Model) = model.files.all { file(model.folder, it.name).length() == it.rawSize }

    fun delete(model: TranslateModels.Model) { File(root, model.folder).deleteRecursively() }

    @android.annotation.SuppressLint("MissingPermission") // ACCESS_NETWORK_STATE is in the app manifest
    fun onWifi(): Boolean {
        val network = app.getSystemService(ConnectivityManager::class.java) ?: return false
        return network.getNetworkCapabilities(network.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    /** Fetches [models]. [progress] (bytes fetched so far) and [done] arrive on the main thread; [stopped] is asked on another. */
    fun download(models: List<TranslateModels.Model>, wifiOnly: Boolean, stopped: () -> Boolean, progress: (Long) -> Unit, done: (Outcome) -> Unit) {
        worker.execute {
            val outcome = fetchAll(models, wifiOnly, stopped) { bytes -> main.post { progress(bytes) } }
            main.post { done(outcome) }
        }
    }

    private fun fetchAll(models: List<TranslateModels.Model>, wifiOnly: Boolean, stopped: () -> Boolean, progress: (Long) -> Unit): Outcome {
        var before = 0L
        var reported = 0L
        var offWifi = false
        try {
            if (app.filesDir.usableSpace < models.sumOf { it.downloadSize + it.diskSize }) return Outcome.NO_SPACE
            for (model in models) {
                for (file in model.files) {
                    val target = file(model.folder, file.name)
                    if (target.length() != file.rawSize) {
                        if (wifiOnly && !onWifi()) return Outcome.NOT_ON_WIFI
                        val ok = fetch(file, target, { stopped() || offWifi }) { bytes ->
                            // About once a megabyte: the bar is updated, and a Wi-Fi only download leaves mobile data alone.
                            if (before + bytes - reported >= 1_000_000) {
                                reported = before + bytes
                                progress(reported)
                                if (wifiOnly && !onWifi()) offWifi = true
                            }
                        }
                        if (!ok) return if (offWifi) Outcome.NOT_ON_WIFI else if (stopped()) Outcome.STOPPED else Outcome.FAILED
                    }
                    before += file.size
                }
            }
        } catch (_: IOException) {
            return Outcome.FAILED
        }
        return Outcome.DONE
    }

    private fun fetch(file: TranslateModels.ModelFile, target: File, stopped: () -> Boolean, progress: (Long) -> Unit): Boolean {
        val url = TranslateModels.url(file)
        if (!TranslateModels.allowed(url)) return false
        val folder = target.parentFile ?: return false
        if (!folder.isDirectory && !folder.mkdirs()) return false
        val packed = File(folder, "${target.name}.zst.part")
        val unpacked = File(folder, "${target.name}.part")
        var connection: HttpURLConnection? = null
        try {
            connection = io.github.mackweb.browser.engine.NetRoute.open(URL(url)).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 30_000
                useCaches = false
                setRequestProperty("User-Agent", "Mack") // the default one names the device and its Android version
                setRequestProperty("Accept-Encoding", "identity")
            }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return false
            val downloaded = connection.inputStream.use { input ->
                packed.outputStream().use { TranslateModels.copyVerified(input, it, file.size, file.sha256, stopped, progress) }
            }
            if (!downloaded) return false
            val whole = ZstdInputStream(packed.inputStream()).use { input ->
                unpacked.outputStream().use { TranslateModels.copyVerified(input, it, file.rawSize, file.rawSha256, stopped) }
            }
            return whole && unpacked.renameTo(target)
        } finally {
            connection?.disconnect()
            packed.delete()
            unpacked.delete()
        }
    }
}
