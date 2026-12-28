package io.github.mackweb.browser.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import io.github.mackweb.browser.engine.BrowserEngine
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.ImageShare
import io.github.mackweb.browser.engine.PageFetch
import java.io.File
import java.util.concurrent.Executors

/**
 * "Share image" on a long-press: the picture itself, not its address. It is fetched as the tab would ([PageFetch]), kept in Mack's
 * cache and handed to the app the user picks through a read grant for that one file. One image is kept at a time: the folder is
 * emptied before each share, at a start, and with the private session when the image came from a private tab.
 */
class ShareImage(
    private val context: Context, private val engine: BrowserEngine, private val model: TabsModel, private val signals: UiSignals,
    private val inFront: () -> Boolean, private val hidden: (EngineTab) -> Boolean,
) {
    private val root = File(context.cacheDir, "shared").also { it.deleteRecursively() }
    /** The request in progress; an older one still running is stopped and its file dropped. */
    @Volatile private var latest = 0
    private var holdsPrivate = false
    private val pool = Executors.newCachedThreadPool()

    init {
        (context as? LifecycleOwner)?.lifecycle?.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) { latest++; if (holdsPrivate) root.deleteRecursively(); pool.shutdown() }
        })
    }

    fun privateSessionEnded() {
        if (!holdsPrivate) return
        latest++; holdsPrivate = false; root.deleteRecursively()
    }

    fun share(tab: EngineTab, url: String) {
        val id = ++latest
        root.deleteRecursively(); holdsPrivate = tab.isPrivate
        val folder = File(root, "$id")
        val userAgent = tab.userAgent; val page = tab.url; val profile = tab.profile
        if (!url.startsWith("data:", true)) signals.toast("Getting the image\u2026")
        pool.execute {
            try {
                folder.mkdirs()
                val part = File(folder, "part")
                val mime = if (url.startsWith("data:", true)) {
                    val data = ImageShare.fromData(url) ?: throw PageFetch.Refused("This image could not be read")
                    part.writeBytes(data.bytes)
                    data.mime
                } else part.outputStream().use { out ->
                    PageFetch(userAgent, page, { u -> engine.cookiesFromWorker(signals.ui, u, profile) }).image(url, out, stop = { id != latest })
                }
                val file = File(folder, ImageShare.fileName(url, mime))
                if (!part.renameTo(file)) throw PageFetch.Refused("This image could not be saved")
                signals.ui.post { deliver(tab, id, file, mime) }
            } catch (e: Exception) {
                folder.deleteRecursively()
                signals.ui.post { if (id == latest) signals.toast((e as? PageFetch.Refused)?.message ?: "Couldn't get the image") }
            }
        }
    }

    private fun deliver(tab: EngineTab, id: Int, file: File, mime: String) {
        // Closed, locked or left meanwhile: no share sheet appears over whatever is there now.
        if (id != latest || tab !in model.tabs || hidden(tab) || !inFront()) { file.parentFile?.deleteRecursively(); return }
        try {
            val uri = MackFileProvider.uriFor(context, file)
            val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = ClipData.newRawUri(file.name, uri)
            context.startActivity(Intent.createChooser(send, "Share image"))
        } catch (_: Exception) { signals.toast("No app can share this image") }
    }
}

/** The WebView cookie jar may only be touched on the main thread: a worker asks there and waits the few milliseconds it takes. */
internal fun BrowserEngine.cookiesFromWorker(ui: android.os.Handler, url: String, profile: String): String? {
    var out: String? = null
    val latch = java.util.concurrent.CountDownLatch(1)
    ui.post { try { out = cookiesFor(url, profile) } catch (_: Exception) {} finally { latch.countDown() } }
    latch.await(3, java.util.concurrent.TimeUnit.SECONDS)
    return out
}
