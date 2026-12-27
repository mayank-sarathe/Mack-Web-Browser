package io.github.mackweb.browser.ui

import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import io.github.mackweb.browser.engine.PdfRouting

/**
 * Draws one PDF with Android's [PdfRenderer] in an isolated process: no permissions, no app files, no network. The browser hands
 * it an open file and gets back page sizes and page pictures, so a hostile file can at worst take down this process.
 * The manifest must keep `android:isolatedProcess="true"`; each document gets its own instance.
 */
class PdfRenderService : Service() {
    private var document: PdfRenderer? = null

    private val binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != OPEN && code != RENDER) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(TOKEN)
            val out = reply ?: return false
            synchronized(this@PdfRenderService) {
                if (code == OPEN) open(ParcelFileDescriptor.CREATOR.createFromParcel(data), out)
                else out.writeTypedObject(render(data.readInt(), data.readInt()), 0)
            }
            return true
        }
    }

    /** Writes the page count and each page's size, or 0 for a file that cannot be shown (damaged, or it needs a password). */
    private fun open(file: ParcelFileDescriptor, out: Parcel) {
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

    override fun onBind(intent: Intent?): IBinder = binder

    companion object {
        const val TOKEN = "io.github.mackweb.browser.ui.PdfRenderService"
        const val OPEN = IBinder.FIRST_CALL_TRANSACTION
        const val RENDER = IBinder.FIRST_CALL_TRANSACTION + 1
    }
}
