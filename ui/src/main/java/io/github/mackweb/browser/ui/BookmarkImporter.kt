package io.github.mackweb.browser.ui

import android.content.Context
import android.net.Uri
import android.os.Handler
import io.github.mackweb.browser.engine.BookmarkIO

/**
 * Importing a bookmarks file (the HTML every browser exports): the document picker, the read (capped, off the main thread), the parse
 * and the save. One implementation for the Bookmarks page and for the setup guide; each words the [Result] its own way.
 */
class BookmarkImporter(private val context: Context, private val host: BrowserHost, private val ui: Handler, private val store: () -> BrowserStore) {
    sealed interface Result {
        /** The picker was closed without a file. */
        data object Cancelled : Result
        data object Unreadable : Result
        /** The file was read and holds no bookmark. */
        data object Empty : Result
        /** [added] new bookmarks out of [total] in the file; [noRoom] did not fit; the rest were saved already. */
        data class Done(val added: Int, val total: Int, val noRoom: Int = 0) : Result
    }

    /** Opens the picker. [done] runs on the main thread, exactly once. */
    fun pick(done: (Result) -> Unit) {
        host.pickFiles(listOf("text/html", "application/xhtml+xml", "text/plain"), false) { uris ->
            val u = uris?.firstOrNull() ?: run { done(Result.Cancelled); return@pickFiles }
            Thread {
                val marks = try { context.contentResolver.openInputStream(Uri.parse(u))?.use { BookmarkIO.parseTree(readCapped(it)) } } catch (_: Exception) { null }
                ui.post {
                    done(when {
                        marks == null -> Result.Unreadable
                        marks.isEmpty() -> Result.Empty
                        else -> { var noRoom = 0; val added = store().importBookmarks(marks) { noRoom = it }; Result.Done(added, marks.size, noRoom) }
                    })
                }
            }.start()
        }
    }

    /** At most 8 MB: a bookmarks file is a few hundred kilobytes, and a wrong file must not exhaust memory. */
    private fun readCapped(input: java.io.InputStream): String {
        val buf = ByteArray(8_000_000); var n = 0
        while (n < buf.size) { val r = input.read(buf, n, buf.size - n); if (r < 0) break; n += r }
        return String(buf, 0, n, Charsets.UTF_8)
    }
}
