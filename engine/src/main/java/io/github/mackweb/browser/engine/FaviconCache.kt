package io.github.mackweb.browser.engine

import java.io.File

/** How good a stored icon is. A better source replaces a worse one; a worse one never replaces a better one. */
enum class IconRank { SERVICE, TAB, FAVICON, LINK, TOUCH }

/** Minimal HTTP: the body of [url], or null on any failure. The caller decides size limits. */
fun interface IconHttp { fun get(url: String, maxBytes: Int): ByteArray? }

/** Image sniffing without decoding. Android cannot draw SVG into a bitmap, so SVG counts as "not an icon". */
object ImageSniff {
    fun isImage(b: ByteArray?): Boolean {
        if (b == null || b.size < 8) return false
        fun at(i: Int, vararg v: Int) = v.indices.all { b[i + it].toInt() and 0xFF == v[it] }
        return at(0, 0x89, 0x50, 0x4E, 0x47) || at(0, 0xFF, 0xD8, 0xFF) || at(0, 0x47, 0x49, 0x46, 0x38) ||
            at(0, 0x00, 0x00, 0x01, 0x00) || (at(0, 0x52, 0x49, 0x46, 0x46) && at(8, 0x57, 0x45, 0x42, 0x50))
    }
}

/** `<link rel=...icon>` discovery in a page's HTML. */
object IconLinks {
    data class Link(val url: String, val rank: IconRank, val size: Int)

    private val LINK = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)
    private fun attr(tag: String, name: String): String? =
        Regex("\\b$name\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", RegexOption.IGNORE_CASE).find(tag)?.let { it.groupValues[1].ifEmpty { it.groupValues[2].ifEmpty { it.groupValues[3] } } }

    fun resolve(base: String, href: String): String? = try {
        val u = if (href.startsWith("//")) "https:$href" else java.net.URI(base).resolve(href.trim()).toString()
        u.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    } catch (_: Exception) { null }

    /** Best candidates first: apple-touch-icon (largest first), then icon / shortcut icon (largest first). SVG and mask icons are skipped. */
    fun parse(html: String, base: String): List<Link> {
        val out = ArrayList<Link>()
        for (m in LINK.findAll(html.take(300_000))) {
            val tag = m.value
            val rel = attr(tag, "rel")?.lowercase()?.split(Regex("\\s+")) ?: continue
            val href = attr(tag, "href")?.takeIf { it.isNotBlank() && !it.startsWith("data:") } ?: continue
            if ("mask-icon" in rel) continue
            val touch = rel.any { it.startsWith("apple-touch-icon") }
            if (!touch && "icon" !in rel) continue
            val type = attr(tag, "type")?.lowercase().orEmpty()
            if (type.contains("svg") || href.substringBefore('?').lowercase().endsWith(".svg")) continue
            val size = attr(tag, "sizes")?.lowercase()?.let { Regex("(\\d+)x(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: 0
            resolve(base, href)?.let { out += Link(it, if (touch) IconRank.TOUCH else IconRank.LINK, if (size == 0 && touch) 180 else size) }
        }
        return out.sortedWith(compareByDescending<Link> { it.rank.ordinal }.thenByDescending { it.size })
    }
}

/** Where an icon for a host can come from, in the order they are tried. Pure, so the order is tested. */
object IconSources {
    fun isPublicHost(host: String): Boolean {
        val h = host.lowercase()
        if (!h.contains('.') || h.endsWith(".local") || h.endsWith(".localhost") || h.endsWith(".internal") || h.endsWith(".lan")) return false
        if (Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(h)) return false
        return true
    }
    fun pageUrl(host: String) = "https://$host/"
    fun faviconIco(host: String) = "https://$host/favicon.ico"
    /** DuckDuckGo's icon endpoint: it sees only the host name, no cookies and no page. */
    fun service(host: String) = "https://icons.duckduckgo.com/ip3/$host.ico"
}

/**
 * Disk + memory icon store, one entry per host (`filesDir/favicons/<host>~<rank>.img`), with a small LRU in memory and a negative cache so a
 * site without an icon is not asked again for a day. Pure JVM: the bytes are decoded by the UI layer.
 */
class FaviconCache(private val dir: File, private val maxMem: Int = 96, private val clock: () -> Long = System::currentTimeMillis) {
    private val mem = object : LinkedHashMap<String, Pair<IconRank, ByteArray>>(32, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Pair<IconRank, ByteArray>>) = size > maxMem
    }

    /** Raised by every removal, so an icon or a miss note fetched before it is not written back after it. */
    @Volatile var age = 0
        private set

    init { dir.mkdirs() }

    fun key(host: String): String = host.trim().lowercase().removePrefix("www.").replace(Regex("[^a-z0-9.-]"), "_").take(120)

    private fun files(k: String): List<File> = dir.listFiles { f -> f.name.startsWith("$k~") && f.name.endsWith(".img") }?.toList().orEmpty()
    private fun rankOf(f: File) = f.name.substringAfter('~').substringBefore('.').toIntOrNull()?.let { IconRank.values().getOrNull(it) } ?: IconRank.SERVICE

    @Synchronized fun peek(host: String): ByteArray? = peekRanked(host)?.second

    @Synchronized fun rank(host: String): IconRank? = peekRanked(host)?.first

    private fun peekRanked(host: String): Pair<IconRank, ByteArray>? {
        val k = key(host)
        mem[k]?.let { return it }
        val f = files(k).maxByOrNull { rankOf(it).ordinal } ?: return null
        val bytes = try { f.readBytes() } catch (_: Exception) { return null }
        return (rankOf(f) to bytes).also { mem[k] = it }
    }

    /** Stores [bytes] unless a better-ranked icon is already there, or icons were removed since [since]. Returns true when it was stored. */
    @Synchronized fun put(host: String, bytes: ByteArray, rank: IconRank, since: Int = age): Boolean {
        if (since != age || !ImageSniff.isImage(bytes)) return false
        val k = key(host)
        val have = peekRanked(host)
        if (have != null && have.first.ordinal > rank.ordinal) return false
        if (have != null && have.first == rank && have.second.size >= bytes.size && rank != IconRank.TAB) return false
        files(k).forEach { it.delete() }
        try { File(dir, "$k~${rank.ordinal}.img").writeBytes(bytes) } catch (_: Exception) { return false }
        File(dir, "$k.miss").delete()
        mem[k] = rank to bytes
        return true
    }

    @Synchronized fun markMissed(host: String, since: Int = age) { if (since != age) return; try { File(dir, "${key(host)}.miss").writeText(clock().toString()) } catch (_: Exception) {} }

    @Synchronized fun recentlyMissed(host: String, ttlMs: Long = 24 * 3600_000L): Boolean {
        val f = File(dir, "${key(host)}.miss")
        val t = try { f.takeIf { it.exists() }?.readText()?.toLongOrNull() } catch (_: Exception) { null } ?: return false
        return clock() - t < ttlMs
    }

    @Synchronized fun clear() { age++; mem.clear(); dir.listFiles()?.forEach { it.delete() } }

    /** History was cleared: every icon and miss note goes, but those of the [saved] hosts (bookmarks, Start Page tiles). */
    fun keepOnly(saved: Collection<String>) {
        val keep = saved.mapTo(HashSet()) { key(it) }
        remove { it !in keep }
    }

    /** "Forget this site": the icons and miss notes of [site] and its subdomains go, but those of the [saved] hosts. */
    fun forgetSite(site: String, saved: Collection<String>) {
        val s = key(site); val keep = saved.mapTo(HashSet()) { key(it) }
        remove { SiteForget.covers(s, it) && it !in keep }
    }

    @Synchronized private fun remove(gone: (key: String) -> Boolean) {
        age++
        mem.keys.removeAll { gone(it) }
        // `<key>~<rank>.img` or `<key>.miss`; a key has no `~`.
        dir.listFiles()?.forEach { if (gone(it.name.substringBefore('~').removeSuffix(".miss"))) it.delete() }
    }
}

/**
 * Fetches an icon for [host] from the site itself, then, only if allowed and the host is a public name, from the icon service.
 * Order: page `<link rel=apple-touch-icon | icon>` (best first), `/favicon.ico`, icon service. Null means "show a letter monogram".
 */
class FaviconFetcher(private val http: IconHttp) {
    data class Found(val bytes: ByteArray, val rank: IconRank, val from: String)

    /** The URLs that [fetch] would try, in order, given what the page's HTML said. Used by tests. */
    fun plan(host: String, html: String?, allowService: Boolean): List<Pair<String, IconRank>> {
        val out = ArrayList<Pair<String, IconRank>>()
        html?.let { h -> IconLinks.parse(h, IconSources.pageUrl(host)).take(3).forEach { out += it.url to it.rank } }
        out += IconSources.faviconIco(host) to IconRank.FAVICON
        if (allowService && IconSources.isPublicHost(host)) out += IconSources.service(host) to IconRank.SERVICE
        return out
    }

    fun fetch(host: String, allowService: Boolean): Found? {
        val html = http.get(IconSources.pageUrl(host), 300_000)?.takeIf { !ImageSniff.isImage(it) }?.toString(Charsets.UTF_8)
        for ((url, rank) in plan(host, html, allowService)) {
            val b = http.get(url, 400_000)
            if (ImageSniff.isImage(b)) return Found(b!!, rank, url)
        }
        return null
    }
}
