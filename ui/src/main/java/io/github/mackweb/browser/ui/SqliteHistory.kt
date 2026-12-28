package io.github.mackweb.browser.ui

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import io.github.mackweb.browser.engine.HistoryLimits
import io.github.mackweb.browser.engine.HistoryMigration
import io.github.mackweb.browser.engine.HistorySearch
import io.github.mackweb.browser.engine.VisitStorage
import io.github.mackweb.browser.engine.LegacyHistory
import io.github.mackweb.browser.engine.MemoryHistory
import io.github.mackweb.browser.engine.RemovedRow
import io.github.mackweb.browser.engine.Visit

private const val TAG = "MackHistory"
/** The preference key of the old list, and of an old list that could not be read. */
internal const val HISTORY_KEY = "history"
internal const val HISTORY_UNREADABLE_KEY = "history_unreadable"

/**
 * One profile's history in its own database file. Calls run one at a time, so only one connection is ever in use. A disk error
 * (full, damaged file) gives an empty answer and a log line with no address in it; the file is opened again at the next call.
 * Removed addresses do not stay in the file: see [Helper.onConfigure] and [scrub].
 */
internal class SqliteHistory(context: Context, private val name: String) : VisitStorage, HistoryMigration.Target {
    private val app = context.applicationContext
    private var helper: Helper? = null
    private var inserts = 0

    @Volatile override var epoch = 0
        private set

    private fun db(): SQLiteDatabase = (helper ?: Helper(app, name).also { helper = it }).writableDatabase

    @Synchronized private fun <T> guard(fallback: T, block: (SQLiteDatabase) -> T): T = try {
        block(db())
    } catch (e: Exception) {
        Log.w(TAG, "History database: ${e.javaClass.simpleName}")
        fallback
    }

    override fun add(title: String, url: String, time: Long) = guard(Unit) { db ->
        if (url.length > HistoryLimits.MAX_URL) return@guard
        val newest = db.rawQuery("SELECT url FROM visit ORDER BY id DESC LIMIT 1", null).use { if (it.moveToFirst()) it.getString(0) else null }
        if (newest == url) return@guard
        db.insertOrThrow("visit", null, values(Visit(title, url, time)))
        if (++inserts % PRUNE_EVERY == 0) prune(db)
    }

    private fun values(v: Visit) = ContentValues().apply {
        val title = v.title.take(HistoryLimits.MAX_TITLE)
        put("url", v.url); put("title", title); put("time", v.time); put("search", HistorySearch.text(title, v.url))
    }

    private fun where(words: List<String>) =
        if (words.isEmpty()) "" else " WHERE " + words.joinToString(" AND ") { "search LIKE ? ESCAPE '\\'" }

    private fun terms(words: List<String>) = words.map(HistorySearch::likeTerm).toTypedArray()

    private fun Cursor.visit() = Visit(getString(0), getString(1), getLong(2), getLong(3))

    override fun search(query: String, limit: Int, offset: Int): List<Visit> = guard(emptyList()) { db ->
        val words = HistorySearch.words(query)
        db.rawQuery("SELECT title, url, time, id FROM visit${where(words)} ORDER BY id DESC LIMIT ${limit.coerceAtLeast(0)} OFFSET ${offset.coerceAtLeast(0)}", terms(words)).use { c ->
            val out = ArrayList<Visit>(c.count)
            while (c.moveToNext()) out += c.visit()
            out
        }
    }

    private fun number(db: SQLiteDatabase, sql: String, args: Array<String>): Int =
        db.rawQuery(sql, args).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    override fun count(query: String): Int = guard(0) { db ->
        val words = HistorySearch.words(query)
        number(db, "SELECT COUNT(*) FROM visit${where(words)}", terms(words))
    }

    override fun countSince(since: Long): Int = guard(0) { number(it, "SELECT COUNT(*) FROM visit WHERE time > 0 AND time >= ?", arrayOf(since.toString())) }

    private fun distinctUrls(db: SQLiteDatabase): List<String> = db.rawQuery("SELECT DISTINCT url FROM visit", null).use { c ->
        val out = ArrayList<String>(c.count)
        while (c.moveToNext()) out += c.getString(0)
        out
    }

    override fun urls(): List<String> = guard(emptyList(), ::distinctUrls)

    override fun remove(url: String, time: Long): RemovedRow? = guard(null) { db ->
        val v = db.rawQuery("SELECT title, url, time, id FROM visit WHERE url = ? AND time = ? ORDER BY id DESC LIMIT 1", arrayOf(url, time.toString()))
            .use { if (it.moveToFirst()) it.visit() else null } ?: return@guard null
        val newer = number(db, "SELECT COUNT(*) FROM visit WHERE id > ?", arrayOf(v.id.toString()))
        if (db.delete("visit", "id = ?", arrayOf(v.id.toString())) == 0) return@guard null
        emptyLog(db)
        RemovedRow(v, newer)
    }

    override fun contains(id: Long): Boolean = guard(true) { number(it, "SELECT COUNT(*) FROM visit WHERE id = ?", arrayOf(id.toString())) > 0 }

    override fun restore(visit: Visit): Boolean = guard(false) { db ->
        val row = values(visit).apply { put("id", visit.id) }
        db.insertWithOnConflict("visit", null, row, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    override fun removeUrls(gone: (String) -> Boolean): Int = guard(0) { db ->
        val urls = distinctUrls(db).filter(gone)
        if (urls.isEmpty()) return@guard 0
        var n = 0
        db.beginTransaction()
        try {
            urls.forEach { n += db.delete("visit", "url = ?", arrayOf(it)) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        epoch++
        scrub(db)
        n
    }

    @Synchronized override fun removeSince(since: Long): Int {
        epoch++
        return guard(0) { db ->
            val n = db.delete("visit", "time > 0 AND time >= ?", arrayOf(since.toString()))
            if (n > 0) scrub(db)
            n
        }
    }

    /** All of it goes with the file: nothing of it is left behind, and this works on a full disk too. */
    override fun clear() = destroy()

    @Synchronized override fun destroy() {
        epoch++
        try {
            helper?.close()
        } catch (e: Exception) {
            Log.w(TAG, "History database: ${e.javaClass.simpleName}")
        }
        helper = null
        app.deleteDatabase(name) // the file and its -wal, -shm and -journal
    }

    /** Rewrites the file without what was removed, then empties the write-ahead log. */
    private fun scrub(db: SQLiteDatabase) {
        try { db.execSQL("VACUUM") } catch (e: Exception) { Log.w(TAG, "History vacuum: ${e.javaClass.simpleName}") }
        emptyLog(db)
    }

    /** Never throws: the rows are gone already, and the caller must hear so to tell whoever else holds them. */
    private fun emptyLog(db: SQLiteDatabase) {
        try { checkpoint(db) } catch (e: Exception) { Log.w(TAG, "History checkpoint: ${e.javaClass.simpleName}") }
    }

    private fun checkpoint(db: SQLiteDatabase) = pragma(db, "wal_checkpoint(TRUNCATE)")

    // ---- the move from preferences; these throw, so that a failed move keeps the old list ----

    @Synchronized override fun importedHash(): String? =
        db().rawQuery("SELECT v FROM meta WHERE k = ?", arrayOf(IMPORTED)).use { if (it.moveToFirst()) it.getString(0) else null }

    @Synchronized override fun import(newestFirst: List<Visit>, hash: String) {
        val db = db()
        db.beginTransaction()
        try {
            // Oldest first, so that the newest gets the largest id. Visits already here are older than these.
            newestFirst.asReversed().forEach { if (it.url.length <= HistoryLimits.MAX_URL) db.insertOrThrow("visit", null, values(it)) }
            db.insertWithOnConflict("meta", null, ContentValues().apply { put("k", IMPORTED); put("v", hash) }, SQLiteDatabase.CONFLICT_REPLACE)
            prune(db)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        checkpoint(db) // forces it to disk before the old list is removed
    }

    private class Helper(context: Context, name: String) : SQLiteOpenHelper(context, name, null, 1) {
        override fun onConfigure(db: SQLiteDatabase) {
            pragma(db, "journal_mode=WAL")
            pragma(db, "synchronous=NORMAL")
            pragma(db, "secure_delete=ON") // removed rows are overwritten with zeros
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE visit(id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT NOT NULL, title TEXT NOT NULL, time INTEGER NOT NULL, search TEXT NOT NULL)")
            db.execSQL("CREATE INDEX visit_url ON visit(url)")
            db.execSQL("CREATE INDEX visit_time ON visit(time)")
            db.execSQL("CREATE TABLE meta(k TEXT PRIMARY KEY, v TEXT NOT NULL)")
        }

        override fun onOpen(db: SQLiteDatabase) {
            // The count of inserts starts again with the process, so the cap is applied here too.
            try { prune(db) } catch (e: Exception) { Log.w(TAG, "History prune: ${e.javaClass.simpleName}") }
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    private companion object {
        const val PRUNE_EVERY = 200
        const val IMPORTED = "imported"

        /** Drops the oldest rows over the cap. */
        fun prune(db: SQLiteDatabase) =
            db.execSQL("DELETE FROM visit WHERE id <= (SELECT id FROM visit ORDER BY id DESC LIMIT 1 OFFSET ${HistoryLimits.MAX_ENTRIES})")

        /** These answer with a row, so they cannot go through execSQL. */
        fun pragma(db: SQLiteDatabase, what: String) { db.rawQuery("PRAGMA $what", null).use { it.moveToFirst() } }
    }
}

/** The old list in preferences as a storage, written back after each change. */
internal fun prefsHistory(prefs: SharedPreferences, onClear: () -> Unit = {}) = MemoryHistory(
    LegacyHistory.parse(prefs.getString(HISTORY_KEY, null) ?: "[]").visits, HistoryLimits.PREFS_ENTRIES,
    onChange = { prefs.edit().putString(HISTORY_KEY, LegacyHistory.write(it)).apply() }, onClear = onClear,
)

/**
 * One history storage per profile for the whole process: many [BrowserStore]s of a profile exist and all see the same visits.
 * The Guest's stays in memory and never reaches the disk.
 */
internal object Histories {
    private val open = HashMap<String, VisitStorage>()

    @Synchronized fun forProfile(context: Context, suffix: String, prefs: SharedPreferences): VisitStorage =
        open.getOrPut(suffix) { create(context.applicationContext, suffix, prefs) }

    private fun create(app: Context, suffix: String, prefs: SharedPreferences): VisitStorage {
        if (suffix == GUEST_SUFFIX) return MemoryHistory(max = HistoryLimits.PREFS_ENTRIES)
        val name = "history$suffix.db"
        val db = SqliteHistory(app, name)
        val result = HistoryMigration.run(
            prefs.getString(HISTORY_KEY, null), db,
            remove = { prefs.edit().remove(HISTORY_KEY).apply() },
            setAside = { prefs.edit().putString(HISTORY_UNREADABLE_KEY, it).remove(HISTORY_KEY).apply() },
        )
        if (result.skipped > 0) Log.w(TAG, "History move: ${result.skipped} unreadable entries")
        if (result.outcome != HistoryMigration.Outcome.FAILED) return db
        // The database cannot be written now: this run stays with the old list. Clearing it all also deletes the database.
        Log.w(TAG, "History move failed; it is tried again at the next start")
        return prefsHistory(prefs) { db.destroy() }
    }

    private const val GUEST_SUFFIX = "_guest"
}
