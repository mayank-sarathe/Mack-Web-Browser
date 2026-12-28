package io.github.mackweb.browser.engine

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** One visit in history. [id] is the storage's own number for the row: a larger one was added later. */
data class Visit(val title: String, val url: String, val time: Long, val id: Long = 0)

/** A single visit taken out, and how many visits are newer than it was. */
data class RemovedRow(val visit: Visit, val newer: Int)

object HistoryLimits {
    /** What one profile keeps. */
    const val MAX_ENTRIES = 20_000
    /** The newest entries handed out where a whole list is wanted (address panel, tab sync). */
    const val SHOWN = 2_000
    /** What the old storage in preferences holds. */
    const val PREFS_ENTRIES = 500
    /** A longer address or title would not fit the database's read window, and one such row would hide all the others. */
    const val MAX_URL = 512 * 1024
    const val MAX_TITLE = 4096
}

/**
 * Where one profile's history is kept, newest first (the order visits were added in). Every call is safe from any thread, and
 * none throws when the disk fails.
 */
interface VisitStorage {
    /** Counts the bulk removals, after which an earlier single removal can no longer be undone. */
    val epoch: Int
    /** Ignored when [url] is the address of the newest row. */
    fun add(title: String, url: String, time: Long)
    /** The visits holding every word of [query] in their title or address; an empty query is all of them. */
    fun search(query: String, limit: Int, offset: Int = 0): List<Visit>
    fun count(query: String = ""): Int
    /** How many visits are dated [since] or later; undated ones are not among them. */
    fun countSince(since: Long): Int
    /** Every address visited, once. */
    fun urls(): List<String>
    /** Removes the newest visit of [url] at [time]; null when there is none. */
    fun remove(url: String, time: Long): RemovedRow?
    fun contains(id: Long): Boolean
    /** Puts a removed visit back in its old place; false when it could not. */
    fun restore(visit: Visit): Boolean
    /** Removes the visits to the addresses [gone] answers true for; returns how many. */
    fun removeUrls(gone: (String) -> Boolean): Int
    /** Removes what is dated [since] or later (undated visits stay); returns how many. */
    fun removeSince(since: Long): Int
    fun clear()
    /** Clears and deletes the storage itself. Using it again starts an empty one. */
    fun destroy()
}

/** How history is searched: every word, anywhere in the title or the address, whatever the case. */
object HistorySearch {
    private const val MAX_WORDS = 16
    private val spaces = Regex("\\s+")

    fun words(query: String): List<String> = query.lowercase().split(spaces).filter { it.isNotEmpty() }.take(MAX_WORDS)

    /** What a row is searched in. */
    fun text(title: String, url: String): String = "$title $url".lowercase()

    /** [word] as a `LIKE ... ESCAPE '\'` pattern that finds it anywhere. */
    fun likeTerm(word: String): String = "%" + word.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

    fun matches(query: String, title: String, url: String): Boolean {
        val text = text(title, url)
        return words(query).all { it in text }
    }
}

/** History held in memory: the Guest's, the fallback when the database cannot be written, and the one tests use. */
class MemoryHistory(
    initial: List<Visit> = emptyList(),
    private val max: Int = HistoryLimits.MAX_ENTRIES,
    /** Given the whole list, newest first, after each change. Not called by [destroy]. */
    private val onChange: (List<Visit>) -> Unit = {},
    /** The user cleared all of it, or it is being deleted: what else holds these visits goes too. */
    private val onClear: () -> Unit = {},
) : VisitStorage {
    private val rows = initial.mapIndexedTo(ArrayList()) { i, v -> v.copy(id = (initial.size - i).toLong()) }
    private var lastId = initial.size.toLong()

    @Volatile override var epoch = 0
        private set

    private fun matching(query: String) = HistorySearch.words(query).let { words ->
        if (words.isEmpty()) rows else rows.filter { v -> val text = HistorySearch.text(v.title, v.url); words.all { it in text } }
    }

    private fun changed() = onChange(rows.toList())
    private fun trim() { while (rows.size > max) rows.removeAt(rows.lastIndex) }

    @Synchronized override fun add(title: String, url: String, time: Long) {
        if (rows.firstOrNull()?.url == url) return
        rows.add(0, Visit(title, url, time, ++lastId)); trim(); changed()
    }

    @Synchronized override fun search(query: String, limit: Int, offset: Int): List<Visit> = matching(query).drop(offset).take(limit)
    @Synchronized override fun count(query: String) = matching(query).size
    @Synchronized override fun countSince(since: Long) = rows.count { it.time > 0 && it.time >= since }
    @Synchronized override fun urls(): List<String> = rows.mapTo(LinkedHashSet()) { it.url }.toList()

    @Synchronized override fun remove(url: String, time: Long): RemovedRow? {
        val i = rows.indexOfFirst { it.url == url && it.time == time }; if (i < 0) return null
        val gone = rows.removeAt(i); changed()
        return RemovedRow(gone, i)
    }

    @Synchronized override fun contains(id: Long) = rows.any { it.id == id }

    @Synchronized override fun restore(visit: Visit): Boolean {
        if (contains(visit.id)) return false
        rows.add(rows.indexOfFirst { it.id < visit.id }.takeIf { it >= 0 } ?: rows.size, visit); trim(); changed()
        return true
    }

    @Synchronized override fun removeUrls(gone: (String) -> Boolean): Int {
        val before = rows.size
        if (!rows.removeAll { gone(it.url) }) return 0
        epoch++; changed()
        return before - rows.size
    }

    @Synchronized override fun removeSince(since: Long): Int {
        val before = rows.size
        rows.removeAll { it.time > 0 && it.time >= since }
        epoch++; changed()
        return before - rows.size
    }

    @Synchronized override fun clear() { rows.clear(); epoch++; changed(); onClear() }
    @Synchronized override fun destroy() { rows.clear(); epoch++; onClear() }
}

/** The history list older versions kept as JSON in preferences. */
object LegacyHistory {
    /** [unreadable]: the text is not a list at all. [skipped]: rows of the list that could not be read. */
    data class Parsed(val visits: List<Visit>, val skipped: Int = 0, val unreadable: Boolean = false)

    fun parse(json: String): Parsed {
        val arr = try { JSONArray(json) } catch (_: Exception) { return Parsed(emptyList(), unreadable = true) }
        val visits = ArrayList<Visit>(arr.length())
        var skipped = 0
        for (i in 0 until arr.length()) try {
            val o = arr.getJSONObject(i)
            val url = o.getString("u")
            if (url.isBlank()) skipped++
            else visits += Visit(o.optString("t").ifEmpty { url }, url, o.optLong("w", 0L).coerceAtLeast(0L))
        } catch (_: Exception) { skipped++ }
        return Parsed(visits, skipped)
    }

    fun write(visits: List<Visit>): String {
        val arr = JSONArray()
        visits.forEach { arr.put(JSONObject().put("t", it.title).put("u", it.url).put("w", it.time)) }
        return arr.toString()
    }
}

/**
 * The move of the old list into the database. Nothing is removed until the database has the rows on disk, and a start that was
 * cut off between the two is recognised by the hash of the text, so no visit is lost and none is added twice.
 */
object HistoryMigration {
    interface Target {
        /** The [hash] of the text imported last, or null. Throws when it cannot be read. */
        fun importedHash(): String?
        /** Stores all of [newestFirst] and [hash], or nothing; on disk once this returns. Throws when it cannot. */
        fun import(newestFirst: List<Visit>, hash: String)
    }

    enum class Outcome { NOTHING, IMPORTED, UNREADABLE, FAILED }
    data class Result(val outcome: Outcome, val skipped: Int = 0)

    fun hash(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /**
     * [text] is the old list, null when there is none. [remove] drops it; [setAside] keeps a text nothing can be read from
     * under another name instead. On [Outcome.FAILED] neither is called: the old list is used on, and moved at a later start.
     */
    fun run(text: String?, target: Target, remove: () -> Unit, setAside: (String) -> Unit): Result {
        if (text == null) return Result(Outcome.NOTHING)
        val parsed = LegacyHistory.parse(text)
        if (parsed.unreadable || (parsed.visits.isEmpty() && parsed.skipped > 0)) {
            setAside(text)
            return Result(Outcome.UNREADABLE, parsed.skipped)
        }
        try {
            val hash = hash(text)
            if (target.importedHash() != hash) target.import(parsed.visits, hash)
        } catch (_: Exception) {
            return Result(Outcome.FAILED, parsed.skipped)
        }
        remove()
        return Result(Outcome.IMPORTED, parsed.skipped)
    }
}
