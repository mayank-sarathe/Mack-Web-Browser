package io.github.mackweb.browser.engine

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Properties

/** What a conditional GET came back with. [body] is only open for a 200; the caller closes it. */
class HttpReply(val status: Int, val finalUrl: String, val etag: String?, val lastModified: String?, val contentLength: Long, val body: InputStream?)

/** The one network seam of the updater (HttpsURLConnection in the app, a fake in tests). */
fun interface FilterHttp { @Throws(IOException::class) fun get(url: String, etag: String?, lastModified: String?): HttpReply }

enum class UpdateOutcome { UPDATED, NOT_MODIFIED, REJECTED, FAILED, SKIPPED }

class UpdateResult(val list: FilterList, val outcome: UpdateOutcome, val detail: String = "")

/**
 * Downloads filter lists into [dir] (`filesDir/filter_lists/`): HTTPS only (also after redirects), `If-None-Match` / `If-Modified-Since`,
 * a hard size cap, a sanity check on the body, and a temp-file-then-rename swap so a failed or rejected download leaves the previous
 * valid file untouched. Per-list state (ETag, Last-Modified, fetched time, size, rule lines) is kept in `<id>.meta`.
 */
class FilterUpdater(private val dir: File, private val http: FilterHttp, private val clock: () -> Long = System::currentTimeMillis, private val bundledAt: Long = 0L) {
    class Meta(val etag: String?, val lastModified: String?, val checkedAt: Long, val updatedAt: Long, val bytes: Long, val rules: Int)

    init { dir.mkdirs(); dir.listFiles { f -> f.name.endsWith(".tmp") }?.forEach { it.delete() } }

    fun fileOf(list: FilterList) = File(dir, "${list.id}.txt")
    private fun metaFile(list: FilterList) = File(dir, "${list.id}.meta")

    /** The downloaded copy, or null when there is none (callers then fall back to the bundled one). */
    fun downloaded(list: FilterList): File? = fileOf(list).takeIf { it.isFile && it.length() > 0 }

    fun meta(list: FilterList): Meta? = try {
        val f = metaFile(list)
        if (!f.isFile) null else Properties().also { p -> f.inputStream().use { p.load(it) } }.let { p ->
            Meta(p.getProperty("etag"), p.getProperty("lm"), p.getProperty("checked", "0").toLong(), p.getProperty("updated", "0").toLong(), p.getProperty("bytes", "0").toLong(), p.getProperty("rules", "0").toInt())
        }
    } catch (_: Exception) { null }

    private fun saveMeta(list: FilterList, m: Meta) {
        val p = Properties()
        m.etag?.let { p.setProperty("etag", it) }; m.lastModified?.let { p.setProperty("lm", it) }
        p.setProperty("checked", m.checkedAt.toString()); p.setProperty("updated", m.updatedAt.toString())
        p.setProperty("bytes", m.bytes.toString()); p.setProperty("rules", m.rules.toString())
        val tmp = File(dir, "${list.id}.meta.tmp")
        tmp.outputStream().use { p.store(it, null) }
        if (!tmp.renameTo(metaFile(list))) tmp.delete()
    }

    /**
     * True when [list] has not been checked for longer than its refresh interval. A list with no downloaded copy is due at once, except one
     * that ships bundled, which counts as fetched on the date the APK was built ([bundledAt]) so a fresh install does not re-download it.
     */
    fun due(list: FilterList): Boolean {
        val m = meta(list)
        if (m == null || downloaded(list) == null) return if (list.bundled != null && bundledAt > 0) clock() - bundledAt >= list.refreshMs else true
        return clock() - m.checkedAt >= list.refreshMs
    }

    fun update(list: FilterList, force: Boolean = false): UpdateResult {
        if (!force && !due(list)) return UpdateResult(list, UpdateOutcome.SKIPPED, "not due")
        val old = meta(list)
        val haveFile = downloaded(list) != null
        val reply = try { http.get(list.url, if (haveFile) old?.etag else null, if (haveFile) old?.lastModified else null) }
        catch (e: IOException) { return UpdateResult(list, UpdateOutcome.FAILED, e.message ?: e.javaClass.simpleName) }
        catch (e: RuntimeException) { return UpdateResult(list, UpdateOutcome.FAILED, e.toString()) }
        reply.body.use { body ->
            if (!reply.finalUrl.startsWith("https://")) return UpdateResult(list, UpdateOutcome.REJECTED, "redirected to a non-HTTPS URL")
            if (reply.status == 304 && haveFile) {
                old?.let { saveMeta(list, Meta(it.etag, it.lastModified, clock(), it.updatedAt, it.bytes, it.rules)) }
                return UpdateResult(list, UpdateOutcome.NOT_MODIFIED)
            }
            if (reply.status != 200 || body == null) return UpdateResult(list, UpdateOutcome.FAILED, "HTTP ${reply.status}")
            if (reply.contentLength > list.maxBytes) return UpdateResult(list, UpdateOutcome.REJECTED, "larger than the ${list.maxBytes} byte cap")
            val tmp = File(dir, "${list.id}.txt.tmp")
            try {
                var total = 0L
                tmp.outputStream().use { out ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = body.read(buf); if (n < 0) break
                        total += n
                        if (total > list.maxBytes) { tmp.delete(); return UpdateResult(list, UpdateOutcome.REJECTED, "larger than the ${list.maxBytes} byte cap") }
                        out.write(buf, 0, n)
                    }
                }
                val verdict = ListSanity.check(tmp)
                if (verdict.problem != null) { tmp.delete(); return UpdateResult(list, UpdateOutcome.REJECTED, verdict.problem) }
                if (!tmp.renameTo(fileOf(list))) { tmp.delete(); return UpdateResult(list, UpdateOutcome.FAILED, "could not replace the old file") }
                val now = clock()
                saveMeta(list, Meta(reply.etag, reply.lastModified, now, now, total, verdict.rules))
                return UpdateResult(list, UpdateOutcome.UPDATED, "${verdict.rules} rules, $total bytes")
            } catch (e: IOException) { tmp.delete(); return UpdateResult(list, UpdateOutcome.FAILED, e.message ?: "I/O error") }
        }
    }

    fun updateAll(lists: List<FilterList>, force: Boolean = false): List<UpdateResult> = lists.map { update(it, force) }
}

/** Is this body plausibly a filter list and not an HTML error page, an empty file or something else? */
object ListSanity {
    class Verdict(val rules: Int, val problem: String?)

    fun check(file: File): Verdict {
        var rules = 0; var lines = 0; var htmlish = false
        file.bufferedReader().useLines { seq ->
            for (l in seq) {
                lines++
                val t = l.trim()
                if (lines <= 5 && (t.startsWith("<!DOCTYPE", true) || t.startsWith("<html", true) || t.startsWith("<head", true))) htmlish = true
                if (t.isEmpty() || t.startsWith("!") || t.startsWith("[") || t.startsWith("#") && !t.startsWith("##")) continue
                rules++
            }
        }
        return when {
            file.length() == 0L -> Verdict(0, "empty body")
            htmlish -> Verdict(0, "an HTML page, not a filter list")
            rules < MIN_RULES -> Verdict(rules, "only $rules rules; refusing a list that small")
            else -> Verdict(rules, null)
        }
    }

    const val MIN_RULES = 20
}

/** When should lists be fetched? Pure policy, kept out of the scheduler so it can be tested. */
object UpdatePolicy {
    /** Lists due now, given the user's switch and the network. Nothing at all when auto-update is off or the connection is metered. */
    fun dueLists(enabled: Boolean, unmetered: Boolean, lists: List<FilterList>, isDue: (FilterList) -> Boolean): List<FilterList> =
        if (!enabled || !unmetered) emptyList() else lists.filter(isDue)
}

/** Picks the file the engine reads for a list, and names it so the snapshot key moves whenever the source or content does. */
object FilterInputs {
    fun choose(updater: FilterUpdater, l: FilterList, bundled: (String) -> InputStream): FilterInput? {
        updater.downloaded(l)?.let { f -> return FilterInput("dl/${l.id}") { f.inputStream() } }
        val b = l.bundled ?: return null
        return FilterInput("bundled/$b") { bundled(b) }
    }
}
