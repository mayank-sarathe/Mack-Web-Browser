package io.github.mackweb.browser.ui

import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import io.github.mackweb.browser.engine.PdfRouting

/**
 * Draws one PDF with Android's [PdfRenderer] in an isolated process: no permissions, no app files, no network. The browser hands
 * it an open file and gets back page sizes, page pictures and, where Android can ([PdfPageText]), search matches, selected text
 * and links, so a hostile file can at worst take down this process.
 * The manifest must keep `android:isolatedProcess="true"`; each document gets its own instance.
 */
class PdfRenderService : Service() {
    private var document: PdfRenderer? = null
    /** A second descriptor of the file, kept where the page text is read through another class than the drawing (API 31 to 34). */
    private var spare: ParcelFileDescriptor? = null
    private var textPages: PdfPageText? = null

    private val binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code < OPEN || code > LINKS) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(TOKEN)
            val out = reply ?: return false
            synchronized(this@PdfRenderService) {
                when (code) {
                    OPEN -> open(ParcelFileDescriptor.CREATOR.createFromParcel(data), out)
                    RENDER -> out.writeTypedObject(render(data.readInt(), data.readInt()), 0)
                    SEARCH -> out.writeMatches(search(data.readInt(), data.readString().orEmpty(), data.readInt() != 0))
                    SELECT -> out.writeSelected(select(data.readInt(), data.readEdge(), data.readEdge()))
                    else -> out.writeLinks(links(data.readInt()))
                }
            }
            return true
        }
    }

    /** Writes the page count and each page's size, or 0 for a file that cannot be shown (damaged, or it needs a password). */
    private fun open(file: ParcelFileDescriptor, out: Parcel) {
        if (Build.VERSION.SDK_INT in 31..34) spare = runCatching { file.dup() }.getOrNull()
        val sizes = try {
            val pdf = PdfRenderer(file).also { document = it }
            if (pdf.pageCount > PdfRouting.MAX_PAGES) emptyList()
            else List(pdf.pageCount) { i -> pdf.openPage(i).use { it.width to it.height } }
        } catch (_: Exception) { runCatching { file.close() }; emptyList() }
        out.writeInt(sizes.size)
        sizes.forEach { out.writeInt(it.first); out.writeInt(it.second) }
    }

    private fun render(index: Int, width: Int): Bitmap? = try {
        document?.openPage(index)?.use { page ->
            val (w, h) = PdfRouting.renderSize(page.width, page.height, width)
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                it.eraseColor(Color.WHITE)
                page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        }
    } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }

    /** The way to the page text, made on first use; null where Android has none or it cannot open this file. */
    @SuppressLint("NewApi") // [pdfTextUnavailable] is the check
    private fun text(): PdfPageText? = textPages ?: try {
        when {
            pdfTextUnavailable() != null -> null
            Build.VERSION.SDK_INT >= 35 -> document?.let { PlatformPageText(it) }
            else -> spare?.let { PreVPageText(it) }
        }.also { textPages = it }
    } catch (_: Exception) { null } catch (_: LinkageError) { null }

    private fun <T> onText(failed: T, ask: (PdfPageText) -> T): T = try {
        text()?.let(ask) ?: failed
    } catch (_: Exception) { failed } catch (_: OutOfMemoryError) { failed }

    private fun search(page: Int, query: String, wantText: Boolean) = onText(PdfMatches(emptyList(), false)) {
        val found = it.search(page, query)
        PdfMatches(found, found.isEmpty() && wantText && it.hasText(page))
    }

    private fun select(page: Int, from: PdfEdge, to: PdfEdge) = onText(PdfSelected(null, true)) {
        val found = it.select(page, from, to)
        PdfSelected(found, found != null || it.hasText(page))
    }

    private fun links(page: Int) = onText(emptyList<PdfLink>()) { it.links(page) }

    override fun onBind(intent: Intent?): IBinder = binder

    companion object {
        const val TOKEN = "io.github.mackweb.browser.ui.PdfRenderService"
        const val OPEN = IBinder.FIRST_CALL_TRANSACTION
        const val RENDER = IBinder.FIRST_CALL_TRANSACTION + 1
        const val SEARCH = IBinder.FIRST_CALL_TRANSACTION + 2
        const val SELECT = IBinder.FIRST_CALL_TRANSACTION + 3
        const val LINKS = IBinder.FIRST_CALL_TRANSACTION + 4
    }
}
