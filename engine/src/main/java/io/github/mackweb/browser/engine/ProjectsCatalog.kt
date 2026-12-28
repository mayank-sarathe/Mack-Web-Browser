package io.github.mackweb.browser.engine

import java.io.File
import java.io.IOException
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.Properties

/**
 * "More from Dynamic Mack": the developer's other projects shown on the Start Pages and in About & Support > Projects.
 *
 * The list is one small JSON file in this repository (`docs/projects.json`). A copy ships inside the app, and a fresher one is fetched
 * from GitHub together with the filter lists (HTTPS, no cookies, unmetered network only, off with the same switch). A fetched list is used
 * only when it carries the owner's signature ([ProjectsSignature]). Signed or not, it is treated as untrusted text: it is parsed and
 * validated here, shown as plain text only, and every link must point at the developer's own GitHub account. A list that fails any check
 * is dropped and the previous one stays.
 */
object ProjectsCatalog {
    const val URL = "https://raw.githubusercontent.com/mayank-sarathe/Mack-Web-Browser/main/docs/projects.json"
    const val HOST = "raw.githubusercontent.com"
    const val MAX_BYTES = 64 * 1024L
    const val MAX_PROJECTS = 8
    const val REFRESH_MS = 24 * 3600_000L
    /** Drawings bundled with the app; a project names one in `art`. Any other project gets a plain tile with its first letter. */
    val KNOWN_ART = setOf("mackdex", "mack", "vantage", "visionpath")
    const val THIS_APP = "mack-web-browser"
    private val ACCENTS = setOf("blue", "coral")
    /** Links may only go to the developer's own public GitHub pages. */
    // No `%` and no `.` / `..` path segments: `mayank-sarathe/../someone-else/x` is read by a browser as someone else's page.
    private val LINK = Regex("^https://github\\.com/mayank-sarathe(/(?!\\.{1,2}(?:[/#]|$))[A-Za-z0-9._~-]+)*/?(#[A-Za-z0-9._~-]*)?$")
    private val ID = Regex("^[a-z0-9][a-z0-9-]{0,31}$")

    class Link(val label: String, val url: String)
    class Project(val id: String, val name: String, val tag: String, val accent: String, val art: String?, val headline: String, val body: String,
                  val points: List<String>, val note: String?, val links: List<Link>) {
        /** This browser itself: it is marked as installed instead of offering to get it. Decided here by id, never by what a list claims. */
        val installed: Boolean get() = id == THIS_APP
    }

    private val SPACES = Regex("[\\s\\u2028\\u2029]+")

    /**
     * Plain text only: control characters and invisible format characters go (bidirectional overrides and zero-width characters can make
     * the text read as something else), runs of white space collapse, and the length is capped.
     */
    private fun text(v: Any?, max: Int): String = (v as? String).orEmpty().replace(SPACES, " ")
        .filter { !it.isISOControl() && it.category != CharCategory.FORMAT }.trim().take(max)

    /** How new a list is (`revision`, 0 when it has none). A downloaded list that is older than the shipped one must not hide it. */
    fun revision(json: String): Int = ((try { MiniJson.parse(json.takeIf { it.length <= MAX_BYTES }.orEmpty()) } catch (_: Throwable) { null } as? Map<*, *>)?.get("revision") as? Number)?.toInt() ?: 0

    /** The valid projects in [json], or null when it is not a usable list at all (bad JSON, wrong version, nothing valid). */
    fun parse(json: String): List<Project>? {
        if (json.length > MAX_BYTES) return null
        val root = try { MiniJson.parse(json) } catch (_: Throwable) { return null } as? Map<*, *> ?: return null
        if ((root["version"] as? Number)?.toInt() != 1) return null
        val out = ArrayList<Project>()
        val seen = HashSet<String>()
        for (raw in (root["projects"] as? List<*>).orEmpty()) {
            if (out.size >= MAX_PROJECTS) break
            val o = raw as? Map<*, *> ?: continue
            val id = (o["id"] as? String).orEmpty()
            val name = text(o["name"], 40); val headline = text(o["headline"], 140)
            val links = (o["links"] as? List<*>).orEmpty().mapNotNull { l ->
                val m = l as? Map<*, *> ?: return@mapNotNull null
                val url = (m["url"] as? String).orEmpty(); val label = text(m["label"], 40)
                if (label.isEmpty() || url.length > 200 || !LINK.matches(url)) null else Link(label, url)
            }.take(3)
            if (!ID.matches(id) || id in seen || name.isEmpty() || headline.isEmpty() || links.isEmpty()) continue
            seen += id
            out += Project(id, name, text(o["tag"], 32), (o["accent"] as? String)?.takeIf { it in ACCENTS } ?: "blue",
                (o["art"] as? String)?.takeIf { it in KNOWN_ART }, headline, text(o["body"], 320),
                (o["points"] as? List<*>).orEmpty().map { text(it, 200) }.filter { it.isNotEmpty() }.take(6), text(o["note"], 360).ifEmpty { null }, links)
        }
        return out.takeIf { it.isNotEmpty() }
    }
}

/**
 * The signature on a downloaded project list: ECDSA on P-256 with SHA-256 (every Android version Mack runs on has it; Ed25519 only
 * from Android 13), over the exact bytes of `docs/projects.json`, published next to it as Base64 in `projects.json.sig`.
 * The owner makes both with `tools/sign-projects.py`; the private key never enters this repository or the app.
 */
object ProjectsSignature {
    const val URL = ProjectsCatalog.URL + ".sig"
    const val MAX_BYTES = 512

    /**
     * The key built into the app, from the text of `assets/projects.pub`: Base64 of the public key, lines starting with `#` ignored.
     * Null when no key is there or it cannot be read; then no downloaded list is used at all.
     */
    fun publicKey(text: String): PublicKey? = try {
        val base64 = text.lineSequence().map { it.trim() }.filter { !it.startsWith("#") }.joinToString("")
        if (base64.isEmpty()) null
        else (KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(base64))) as? ECPublicKey)
            ?.takeIf { it.params.curve.field.fieldSize == 256 }
    } catch (_: Exception) { null }

    /** True only when [signature] (Base64) is [key]'s signature of exactly [data]. Anything unreadable is false. */
    fun verify(key: PublicKey, data: ByteArray, signature: String): Boolean = try {
        Signature.getInstance("SHA256withECDSA").run { initVerify(key); update(data); verify(Base64.getMimeDecoder().decode(signature.trim())) }
    } catch (_: Exception) { false }
}

/**
 * Keeps the downloaded project list in [dir], with the same care as the filter lists: HTTPS only and only from [ProjectsCatalog.HOST]
 * (also after redirects), a conditional GET, a size cap, validation before anything is kept, and a temp-file-then-rename swap.
 *
 * Without [key] nothing is fetched and nothing downloaded earlier is used: the list that ships with the app is the only one.
 * The signature is stored with the list and checked again every time it is read.
 */
class ProjectsUpdater(private val dir: File, private val http: FilterHttp, private val key: PublicKey?, private val clock: () -> Long = System::currentTimeMillis) {
    /** The signature on the first line, then the list exactly as downloaded: one file, so the two are replaced together. */
    private val file = File(dir, "projects.signed")
    private val metaFile = File(dir, "projects.meta")
    init {
        dir.mkdirs(); File(dir, "projects.signed.tmp").delete()
        File(dir, "projects.json").delete(); File(dir, "projects.json.tmp").delete()   // kept unsigned by an earlier version
    }

    private fun meta(): Properties = Properties().also { p -> try { if (metaFile.isFile) metaFile.inputStream().use { p.load(it) } } catch (_: Exception) {} }
    private fun saveMeta(etag: String?, lastModified: String?) {
        val p = Properties(); etag?.let { p.setProperty("etag", it) }; lastModified?.let { p.setProperty("lm", it) }; p.setProperty("checked", clock().toString())
        try { metaFile.outputStream().use { p.store(it, null) } } catch (_: IOException) {}
    }

    /** Never checked yet, or last checked a day or more ago. */
    fun due(): Boolean { val at = meta().getProperty("checked")?.toLongOrNull() ?: return true; return clock() - at >= ProjectsCatalog.REFRESH_MS }

    /** The projects to show: the downloaded list when it is still signed, valid and not older than the shipped one, else the copy that ships with the app ([bundled]). */
    fun current(bundled: String): List<ProjectsCatalog.Project> =
        stored()?.takeIf { ProjectsCatalog.revision(it) >= ProjectsCatalog.revision(bundled) }
            ?.let { ProjectsCatalog.parse(it) } ?: ProjectsCatalog.parse(bundled).orEmpty()

    /** The text of the last list that was downloaded and kept, or null. Its signature is checked here, not only when it arrived. */
    private fun stored(): String? {
        val key = key ?: return null
        return try {
            val bytes = file.takeIf { it.isFile && it.length() in 1..ProjectsCatalog.MAX_BYTES + ProjectsSignature.MAX_BYTES }?.readBytes() ?: return null
            val line = bytes.indexOf('\n'.code.toByte())
            if (line < 0) return null
            val list = bytes.copyOfRange(line + 1, bytes.size)
            if (ProjectsSignature.verify(key, list, String(bytes, 0, line, Charsets.US_ASCII))) String(list, Charsets.UTF_8) else null
        } catch (_: IOException) { null }
    }

    /** What a fetch gave: the bytes, or why there are none. */
    private class Fetched(val reply: HttpReply?, val bytes: ByteArray?, val failed: UpdateOutcome?)

    private fun fetch(url: String, etag: String?, lastModified: String?, max: Long): Fetched {
        val reply = try { http.get(url, etag, lastModified) }
        catch (_: IOException) { return Fetched(null, null, UpdateOutcome.FAILED) } catch (_: RuntimeException) { return Fetched(null, null, UpdateOutcome.FAILED) }
        reply.body.use { body ->
            if (!reply.finalUrl.startsWith("https://${ProjectsCatalog.HOST}/")) return Fetched(reply, null, UpdateOutcome.REJECTED)
            if (reply.status != 200 || body == null) return Fetched(reply, null, UpdateOutcome.FAILED)
            if (reply.contentLength > max) return Fetched(reply, null, UpdateOutcome.REJECTED)
            return try {
                val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(8 * 1024)
                while (true) { val n = body.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > max) return Fetched(reply, null, UpdateOutcome.REJECTED) }
                Fetched(reply, out.toByteArray(), null)
            } catch (_: IOException) { Fetched(reply, null, UpdateOutcome.FAILED) }
        }
    }

    /**
     * Fetches the list and its signature. A list that is not signed with [key] is refused, and so is one whose `revision` is lower than
     * the one already kept, so an old signed copy (a stale cache, or someone replaying one) never replaces a newer one. Equal revisions
     * are accepted.
     */
    @Synchronized
    fun update(force: Boolean = false): UpdateOutcome {
        val key = key ?: return UpdateOutcome.SKIPPED   // nothing downloaded could be checked
        if (!force && !due()) return UpdateOutcome.SKIPPED
        val m = meta(); val kept = stored()?.takeIf { ProjectsCatalog.parse(it) != null }
        val list = fetch(ProjectsCatalog.URL, if (kept != null) m.getProperty("etag") else null, if (kept != null) m.getProperty("lm") else null, ProjectsCatalog.MAX_BYTES)
        val reply = list.reply
        fun unchanged(outcome: UpdateOutcome) = outcome.also { saveMeta(m.getProperty("etag"), m.getProperty("lm")) }   // the previous list stays
        if (reply != null && reply.status == 304 && kept != null && reply.finalUrl.startsWith("https://${ProjectsCatalog.HOST}/")) return unchanged(UpdateOutcome.NOT_MODIFIED)
        val bytes = list.bytes ?: return list.failed!!
        val sig = fetch(ProjectsSignature.URL, null, null, ProjectsSignature.MAX_BYTES.toLong())
        if (sig.reply?.status == 404) return unchanged(UpdateOutcome.REJECTED)   // published without a signature
        val signature = String(sig.bytes ?: return sig.failed!!, Charsets.US_ASCII).filterNot { it.isWhitespace() }
        val textBody = String(bytes, Charsets.UTF_8)
        if (!ProjectsSignature.verify(key, bytes, signature) || ProjectsCatalog.parse(textBody) == null ||
            (kept != null && ProjectsCatalog.revision(textBody) < ProjectsCatalog.revision(kept))) return unchanged(UpdateOutcome.REJECTED)
        val tmp = File(dir, "projects.signed.tmp")
        return try {
            tmp.writeBytes((signature + "\n").toByteArray(Charsets.US_ASCII) + bytes)
            if (!tmp.renameTo(file)) { tmp.delete(); UpdateOutcome.FAILED } else { saveMeta(reply?.etag, reply?.lastModified); UpdateOutcome.UPDATED }
        } catch (_: IOException) { tmp.delete(); UpdateOutcome.FAILED }
    }
}
