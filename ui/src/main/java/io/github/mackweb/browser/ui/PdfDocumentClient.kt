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
 * The browser's side of one [PdfRenderService] instance. Everything but [close] blocks and must not run on the main thread, and
 * [render], [search], [select] and [links] must all come from the same thread.
 * A process that dies is replaced by a new one, which is given the file again, as often as [PdfCrashLimit] allows.
 * [close] ends the process and closes the file, from any thread.
 */
class PdfDocumentClient(context: Context) {
    private val app = context.applicationContext
    @Volatile private var closed = false
    private var file: ParcelFileDescriptor? = null
    /** The binding to the process in use; null before [open], after that process was given up and after [close]. */
    private var link: Link? = null
    private val limit = PdfCrashLimit()
    /** Counted apart from drawing: a page whose text crashes the renderer must still be drawn. */
    private val textLimit = PdfCrashLimit()

    /** One binding, to a process of its own. */
    private class Link : ServiceConnection {
        private val connected = CountDownLatch(1)
        @Volatile private var binder: IBinder? = null
        /** The process is gone. A restart of it by the system is not used: it would not have the file. */
        @Volatile var lost = false
        /** Set once this process holds the document. */
        @Volatile var opened = false

        override fun onServiceConnected(name: ComponentName?, service: IBinder?) { if (!lost) binder = service; connected.countDown() }
        override fun onServiceDisconnected(name: ComponentName?) = lose()
        override fun onBindingDied(name: ComponentName?) = lose()
        override fun onNullBinding(name: ComponentName?) = lose()

        fun lose() { lost = true; binder = null; connected.countDown() }

        /** Waits for the process. Null when it did not come, or the waiting thread was told to stop. */
        fun service(): IBinder? {
            try { connected.await(10, TimeUnit.SECONDS) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
            return binder
        }
    }

    /** The live binding, or a new one. Null once closed, or when the system will not bind. */
    @Synchronized private fun link(): Link? {
        if (closed) return null
        link?.let { if (!it.lost) return it else drop(it) }
        val next = Link()
        val bound = try {
            app.bindIsolatedService(Intent(app, PdfRenderService::class.java), Context.BIND_AUTO_CREATE, "pdf${instances.incrementAndGet()}", { it.run() }, next)
        } catch (_: Exception) { false }
        if (!bound) { runCatching { app.unbindService(next) }; return null }
        link = next
        return next
    }

    /** Unbinding also stops the system from restarting a process that crashed. */
    @Synchronized private fun drop(old: Link) {
        if (link !== old) return
        link = null
        old.lose()
        runCatching { app.unbindService(old) }
    }

    /** Page sizes in points, or empty when the file cannot be shown. Takes ownership of [pdf]. */
    fun open(pdf: ParcelFileDescriptor): List<Pair<Int, Int>> {
        synchronized(this) {
            if (closed) { pdf.close(); return emptyList() }
            file = pdf
        }
        return load(link() ?: return emptyList())
    }

    /** Gives [into]'s process the file and returns the page sizes, or empty when that failed. */
    private fun load(into: Link): List<Pair<Int, Int>> {
        val pdf = synchronized(this) { file } ?: return emptyList()
        val service = into.service() ?: return emptyList()
        // The parcel takes a copy of the descriptor, so the file can be given to the next process too.
        val sizes = call(service, PdfRenderService.OPEN, { pdf.writeToParcel(it, 0) }) { reply ->
            List(reply.readInt()) { reply.readInt() to reply.readInt() }
        } ?: emptyList()
        into.opened = sizes.isNotEmpty()
        return sizes
    }

    /** Null when this page cannot be drawn. A process that died is replaced and the page tried again. */
    fun render(page: Int, width: Int): Bitmap? =
        ask(page, limit, PdfRenderService.RENDER, { it.writeInt(page); it.writeInt(width) }) { it.readTypedObject(Bitmap.CREATOR) }

    /** The matches of [query] on one page; null when the renderer could not be asked. */
    internal fun search(page: Int, query: String, wantText: Boolean): PdfMatches? =
        ask(page, textLimit, PdfRenderService.SEARCH, { it.writeInt(page); it.writeString(query); it.writeInt(if (wantText) 1 else 0) }) { it.readMatches() }

    /** The text of one page between two ends; the same point twice selects the word there. */
    internal fun select(page: Int, from: PdfEdge, to: PdfEdge): PdfSelected? =
        ask(page, textLimit, PdfRenderService.SELECT, { it.writeInt(page); it.writeEdge(from); it.writeEdge(to) }) { it.readSelected() }

    internal fun links(page: Int): List<PdfLink>? = ask(page, textLimit, PdfRenderService.LINKS, { it.writeInt(page) }) { it.readLinks() }

    /** One question about [page]. Null when there is no answer. */
    private fun <T> ask(page: Int, limit: PdfCrashLimit, code: Int, write: (Parcel) -> Unit, read: (Parcel) -> T): T? {
        while (!closed && limit.allows(page)) {
            val current = link() ?: return null
            val service = current.service()
            if (Thread.currentThread().isInterrupted) return null // the view is gone
            if (service != null && (current.opened || load(current).isNotEmpty())) {
                val answer = call(service, code, write, read)
                if (answer != null) { limit.drew(); return answer }
            }
            if (service != null && service.isBinderAlive) return null // the process is well: asking again would not help
            if (closed) return null
            limit.died(page)
            drop(current)
        }
        return null
    }

    /** Null when the process is gone or the answer could not be read. */
    private fun <T> call(service: IBinder, code: Int, write: (Parcel) -> Unit, read: (Parcel) -> T): T? {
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
        link?.let { drop(it) }
        runCatching { file?.close() }
    }

    private companion object { val instances = AtomicInteger() }
}

/**
 * How often the renderer may die for one document. A PDF can crash it, and starting it again for the same page would then never
 * end: a page that was there [perPage] times is left blank, and [inARow] deaths with no page drawn in between end the drawing.
 */
internal class PdfCrashLimit(private val perPage: Int = 2, private val inARow: Int = 3) {
    private val pages = HashMap<Int, Int>()
    private var row = 0
    fun allows(page: Int) = row < inARow && (pages[page] ?: 0) < perPage
    fun died(page: Int) { row++; pages[page] = (pages[page] ?: 0) + 1 }
    fun drew() { row = 0 }
}
