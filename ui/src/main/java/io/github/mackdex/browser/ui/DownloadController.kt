package io.github.mackdex.browser.ui

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.ScrollView
import android.widget.EditText
import android.widget.Switch
import android.widget.ProgressBar
import android.app.DownloadManager
import android.content.Intent
import android.net.Uri
import android.Manifest
import android.os.Environment
import android.webkit.URLUtil
import android.widget.ArrayAdapter
import android.widget.AdapterView
import android.widget.Spinner
import io.github.mackdex.browser.engine.BrowserEngine
import io.github.mackdex.browser.engine.MediaKind
import io.github.mackdex.browser.shields.ShieldsMode
import android.view.inputmethod.EditorInfo
import io.github.mackdex.browser.engine.BookmarkIO
import io.github.mackdex.browser.engine.HistoryLogic
import io.github.mackdex.browser.userscripts.UserscriptStore
import io.github.mackdex.browser.screenshare.FrameClient
import androidx.core.view.isVisible
import io.github.mackdex.browser.engine.EngineTab
import io.github.mackdex.browser.engine.TabGroupLogic
import io.github.mackdex.browser.engine.UrlPolicy
import io.github.mackdex.browser.shields.ShieldsRequestFilter



/** Starts downloads through Android's DownloadManager and reports their progress. Private tabs are never listed. */
class DownloadController(
    private val context: Context, private val engine: BrowserEngine, private val store: () -> BrowserStore, private val signals: UiSignals,
) {
    class Status(val status: Int, val done: Long, val total: Long)

    private val dm get() = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    private fun toast(t: String) = signals.toast(t)

    fun status(id: Long): Status {
        var status = -1; var done = 0L; var total = 0L
        try {
            dm.query(DownloadManager.Query().setFilterById(id)).use { c ->
                if (c.moveToFirst()) {
                    status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                }
            }
        } catch (_: Exception) {}
        return Status(status, done, total)
    }

    fun open(d: BrowserStore.Download) {
        val uri = dm.getUriForDownloadedFile(d.id) ?: run { toast("The file is gone"); return }
        val mime = dm.getMimeTypeForDownloadedFile(d.id)
        try { context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
        catch (_: Exception) { toast("No app can open this file") }
    }

    fun remove(d: BrowserStore.Download) { dm.remove(d.id); store().removeDownload(d.id) }

    fun request(tab: EngineTab, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?, contentLength: Long) {
        if (!UrlPolicy.isNavigable(url)) { toast("This download type is not supported"); return }
        val name = URLUtil.guessFileName(url, contentDisposition, mimeType).replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").trimStart('.').take(120).ifBlank { "download" }
        val size = if (contentLength > 0) " (${contentLength / 1024} KB)" else ""
        AlertDialog.Builder(context)
            .setTitle("Download file?")
            .setMessage("$name$size\nfrom ${Uri.parse(url).host.orEmpty()}")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Download") { _, _ ->
                try {
                    val req = DownloadManager.Request(Uri.parse(url)).setTitle(name).setMimeType(mimeType)
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                    userAgent?.let { req.addRequestHeader("User-Agent", it) }
                    engine.cookiesFor(url, tab.profile)?.let { req.addRequestHeader("Cookie", it) }
                    val id = dm.enqueue(req)
                    if (!tab.isPrivate) store().addDownload(id, name, url)
                    toast("Downloading $name")
                } catch (e: Exception) { toast("Could not start the download") }
            }.show()
    }
}
