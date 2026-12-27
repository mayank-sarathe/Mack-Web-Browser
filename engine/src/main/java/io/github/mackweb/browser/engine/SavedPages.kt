package io.github.mackweb.browser.engine

import java.net.URLDecoder
import java.net.URLEncoder

/** One page saved for reading offline: a web archive file named after [id], and what the list shows about it. */
data class SavedPage(val id: String, val url: String, val title: String, val time: Long, val bytes: Long)

/** The rules of "Save page for offline": what may be saved, how many, and how the index is written. */
object SavedPages {
    const val MAX = 100
    /** A file this young may belong to a save that is still being written, so it is never swept as a leftover. */
    const val SWEEP_AGE_MS = 60 * 60 * 1000L
    private const val EXTENSION = ".mht"
    private val ID = Regex("[a-z0-9]{1,32}")

    /** Never from a private or guest tab: the copy would outlive the tab that was meant to leave nothing behind. */
    fun canSave(url: String?, isError: Boolean, private: Boolean, guest: Boolean): Boolean =
        PageEntryPoints.isWebPage(url, isError) && !private && !guest

    fun fileName(id: String): String { require(ID.matches(id)); return id + EXTENSION }

    fun newId(now: Long, taken: Collection<String>): String {
        var n = now
        while (java.lang.Long.toString(n, 36) in taken) n++
        return java.lang.Long.toString(n, 36)
    }

    /** True when [url] would be one page too many. Saving an address again replaces its copy, so that always fits. */
    fun isFull(pages: List<SavedPage>, url: String): Boolean = pages.size >= MAX && pages.none { it.url == url }

    /** [page] first, in place of an older copy of the same address; null when the list is full. */
    fun add(pages: List<SavedPage>, page: SavedPage): List<SavedPage>? =
        if (isFull(pages, page.url)) null else listOf(page) + pages.filter { it.url != page.url && it.id != page.id }

    fun search(pages: List<SavedPage>, query: String): List<SavedPage> =
        if (query.isBlank()) pages else pages.filter { it.title.contains(query.trim(), true) || it.url.contains(query.trim(), true) }

    /** Files in the folder that no entry names: an interrupted save, or a replaced copy. */
    fun leftovers(files: Map<String, Long>, pages: List<SavedPage>, now: Long): List<String> {
        val known = pages.map { fileName(it.id) }.toSet()
        return files.filter { (name, modified) -> name !in known && now - modified >= SWEEP_AGE_MS }.keys.toList()
    }

    fun encode(pages: List<SavedPage>): String = pages.joinToString("\n") { p ->
        listOf(p.id, p.time.toString(), p.bytes.toString(), URLEncoder.encode(p.url, "UTF-8"), URLEncoder.encode(p.title, "UTF-8")).joinToString("\t")
    }

    /** Lines that do not read are dropped, never guessed: an id is also a file name. */
    fun decode(text: String?): List<SavedPage> = text.orEmpty().split("\n").mapNotNull { line ->
        val f = line.split("\t")
        if (f.size != 5 || !ID.matches(f[0])) return@mapNotNull null
        try {
            SavedPage(f[0], URLDecoder.decode(f[3], "UTF-8"), URLDecoder.decode(f[4], "UTF-8"), f[1].toLong(), f[2].toLong())
        } catch (_: IllegalArgumentException) { null }
    }.distinctBy { it.id }.take(MAX)

    /** What the viewer of a saved copy may read: its own archive and nothing else on the device. Web addresses are cut off by the viewer itself. */
    fun viewerMayRead(requested: String, archive: String): Boolean {
        val scheme = requested.substringBefore(':', "").lowercase()
        return (scheme != "file" && scheme != "content") || requested.substringBefore('#') == archive
    }
}
