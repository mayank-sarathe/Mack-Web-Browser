package io.github.mackweb.browser.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The browser's side of one [PdfRenderService] instance. [open] and [render] block and must not run on the main thread.
 * [close] ends the process and closes the file, from any thread.
 */
class PdfDocumentClient(context: Context) {
    private val app = context.applicationContext
    private val connected = CountDownLatch(1)
    @Volatile private var binder: IBinder? = null
    @Volatile private var closed = false
    private var file: ParcelFileDescriptor? = null
    private var bound = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) { binder = service; connected.countDown() }
        override fun onServiceDisconnected(name: ComponentName?) { binder = null }
    }

    /** Page sizes in points, or empty when the file cannot be shown. Takes ownership of [pdf]. */
    fun open(pdf: ParcelFileDescriptor): List<Pair<Int, Int>> {
        synchronized(this) {
            if (closed) { pdf.close(); return emptyList() }
            file = pdf
            bound = app.bindIsolatedService(Intent(app, PdfRenderService::class.java), Context.BIND_AUTO_CREATE, "pdf${instances.incrementAndGet()}", { it.run() }, connection)
        }
        if (!bound || !connected.await(10, TimeUnit.SECONDS)) return emptyList()
        return call(PdfRenderService.OPEN, { pdf.writeToParcel(it, 0) }) { reply ->
            List(reply.readInt()) { reply.readInt() to reply.readInt() }
        } ?: emptyList()
    }

    fun render(page: Int, width: Int): Bitmap? =
        call(PdfRenderService.RENDER, { it.writeInt(page); it.writeInt(width) }) { it.readTypedObject(Bitmap.CREATOR) }

    /** Null when the process is gone or the answer could not be read. */
    private fun <T> call(code: Int, write: (Parcel) -> Unit, read: (Parcel) -> T): T? {
        val service = binder ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(PdfRenderService.TOKEN)
            write(data)
            if (service.transact(code, data, reply, 0)) read(reply) else null
        } catch (_: Exception) { null } finally { data.recycle(); reply.recycle() }
    }

    @Synchronized fun close() {
        if (closed) return
        closed = true
        binder = null
        connected.countDown()
        if (bound) runCatching { app.unbindService(connection) }
        runCatching { file?.close() }
    }

    private companion object { val instances = AtomicInteger() }
}
