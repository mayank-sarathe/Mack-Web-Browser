package io.github.mackdex.browser.engine

/** Pure developer-tools logic (filtering, cURL, throttling, Lighthouse scoring). Kept in the JVM-only module so it is unit-tested. */
object DevLogic {
    enum class Chip(val label: String) { ALL("All"), XHR("Fetch/XHR"), JS("JS"), CSS("CSS"), IMG("Img"), MEDIA("Media"), FONT("Font"), DOC("Doc"), BLOCKED("Blocked") }

    /** Resource kind from the page's `initiatorType`, the URL extension and the MIME type. */
    fun kindOf(initiator: String, url: String, mime: String = ""): Chip {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        val ext = path.substringAfterLast('.', "")
        val m = mime.lowercase()
        return when {
            initiator in setOf("navigation", "iframe", "frame") || m.startsWith("text/html") -> Chip.DOC
            initiator in setOf("fetch", "xmlhttprequest", "xhr", "beacon") -> Chip.XHR
            ext in setOf("js", "mjs") || initiator == "script" || m.contains("javascript") -> Chip.JS
            ext in setOf("woff", "woff2", "ttf", "otf", "eot") || m.startsWith("font/") -> Chip.FONT
            ext == "css" || initiator == "css" || m.contains("text/css") || (initiator == "link" && ext == "css") -> Chip.CSS
            ext in setOf("png", "jpg", "jpeg", "gif", "webp", "avif", "svg", "ico", "bmp") || initiator == "img" || initiator == "image" || m.startsWith("image/") -> Chip.IMG
            ext in setOf("mp4", "webm", "mp3", "ogg", "m4a", "wav", "m3u8", "mpd", "ts") || initiator in setOf("video", "audio") || m.startsWith("video/") || m.startsWith("audio/") -> Chip.MEDIA
            else -> Chip.ALL
        }
    }

    data class Row(val kind: Chip, val url: String, val blocked: Boolean = false)

    fun matches(chip: Chip, r: Row, text: String = ""): Boolean {
        if (text.isNotEmpty() && !r.url.contains(text, ignoreCase = true)) return false
        return when (chip) { Chip.ALL -> true; Chip.BLOCKED -> r.blocked; else -> r.kind == chip && !(r.blocked && chip != Chip.BLOCKED && false) }
    }

    /** A single-quoted POSIX shell string. */
    private fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

    fun curl(method: String, url: String, headers: Map<String, String>, body: String?): String = buildString {
        append("curl ").append(q(url))
        if (!method.equals("GET", true)) append(" -X ").append(method.uppercase())
        headers.entries.sortedBy { it.key }.forEach { (k, v) -> append(" \\\n  -H ").append(q("$k: $v")) }
        if (!body.isNullOrEmpty()) append(" \\\n  --data-raw ").append(q(body))
    }

    /** True when [text] matches any ignore pattern. A pattern that is not a valid regex is used as plain text. */
    fun ignored(patterns: List<String>, text: String): Boolean = patterns.any { p ->
        if (p.isBlank()) false else try { Regex(p, RegexOption.IGNORE_CASE).containsMatchIn(text) } catch (_: Exception) { text.contains(p, true) }
    }

    class Throttle(val label: String, val latencyMs: Int, val kbps: Int, val offline: Boolean = false)
    val THROTTLES = listOf(Throttle("Online", 0, 0), Throttle("Fast 4G", 40, 9000), Throttle("Fast 3G", 150, 1600), Throttle("Slow 3G", 400, 400), Throttle("Offline", 0, 0, true))

    // ---- Lighthouse-style audit ----
    enum class Cat(val label: String) { PERF("Performance"), A11Y("Accessibility"), BEST("Best Practices"), SEO("SEO") }
    enum class Status { PASS, WARN, FAIL }
    class Audit(val cat: Cat, val id: String, val title: String, val weight: Int, val status: Status, val detail: String)

    private fun band(v: Double, good: Double, ok: Double) = if (v <= good) Status.PASS else if (v <= ok) Status.WARN else Status.FAIL

    /** [f] holds the numbers the page agent measured (booleans as 1.0 / 0.0). Missing keys count as unmeasured and are skipped. */
    fun audits(f: Map<String, Double>): List<Audit> {
        val out = ArrayList<Audit>()
        fun has(k: String) = f.containsKey(k)
        fun add(c: Cat, id: String, title: String, w: Int, s: Status, d: String) { out += Audit(c, id, title, w, s, d) }
        fun ms(v: Double) = "${v.toInt()} ms"
        if (has("fcp") && f["fcp"]!! > 0) add(Cat.PERF, "fcp", "First Contentful Paint", 10, band(f["fcp"]!!, 1800.0, 3000.0), ms(f["fcp"]!!))
        if (has("lcp") && f["lcp"]!! > 0) add(Cat.PERF, "lcp", "Largest Contentful Paint", 25, band(f["lcp"]!!, 2500.0, 4000.0), ms(f["lcp"]!!))
        if (has("ttfb")) add(Cat.PERF, "ttfb", "Server response time (TTFB)", 15, band(f["ttfb"]!!, 800.0, 1800.0), ms(f["ttfb"]!!))
        if (has("cls")) add(Cat.PERF, "cls", "Cumulative Layout Shift", 15, band(f["cls"]!!, .1, .25), "%.3f".format(java.util.Locale.US, f["cls"]!!))
        if (has("lt")) add(Cat.PERF, "lt", "Long tasks block the main thread", 15, band(f["lt"]!!, 200.0, 600.0), ms(f["lt"]!!) + " total")
        if (has("renderBlocking")) add(Cat.PERF, "rb", "Render-blocking resources", 10, band(f["renderBlocking"]!!, 0.0, 2.0), "${f["renderBlocking"]!!.toInt()} in the head")
        if (has("dom")) add(Cat.PERF, "dom", "DOM size", 5, band(f["dom"]!!, 800.0, 1500.0), "${f["dom"]!!.toInt()} elements")
        if (has("bytes")) add(Cat.PERF, "bytes", "Total transfer size", 5, band(f["bytes"]!!, 1_600_000.0, 4_000_000.0), "%.1f MB in ${f["requests"]?.toInt() ?: 0} requests".format(java.util.Locale.US, f["bytes"]!! / 1e6))

        if (has("noAlt")) add(Cat.A11Y, "alt", "Images have alt text", 10, if (f["noAlt"] == 0.0) Status.PASS else if (f["noAlt"]!! <= 2) Status.WARN else Status.FAIL, "${f["noAlt"]!!.toInt()} of ${f["imgs"]?.toInt() ?: 0} images missing alt")
        if (has("noLabel")) add(Cat.A11Y, "labels", "Form fields have labels", 10, if (f["noLabel"] == 0.0) Status.PASS else if (f["noLabel"]!! <= 1) Status.WARN else Status.FAIL, "${f["noLabel"]!!.toInt()} of ${f["inputs"]?.toInt() ?: 0} fields unlabelled")
        if (has("skips")) add(Cat.A11Y, "headings", "Heading order does not skip levels", 7, if (f["skips"] == 0.0) Status.PASS else if (f["skips"]!! <= 1) Status.WARN else Status.FAIL, "${f["skips"]!!.toInt()} skipped level(s)")
        if (has("lowContrast") && f["sampled"]!! > 0) { val r = f["lowContrast"]!! / f["sampled"]!!; add(Cat.A11Y, "contrast", "Text has enough colour contrast", 12, if (r == 0.0) Status.PASS else if (r <= .1) Status.WARN else Status.FAIL, "${f["lowContrast"]!!.toInt()} of ${f["sampled"]!!.toInt()} sampled text blocks below WCAG AA") }
        if (has("small") && f["targets"]!! > 0) { val r = f["small"]!! / f["targets"]!!; add(Cat.A11Y, "targets", "Tap targets are large enough", 8, if (r <= .05) Status.PASS else if (r <= .2) Status.WARN else Status.FAIL, "${f["small"]!!.toInt()} of ${f["targets"]!!.toInt()} smaller than 24 px") }
        if (has("linksNoText")) add(Cat.A11Y, "linknames", "Links have a name", 8, if (f["linksNoText"] == 0.0) Status.PASS else if (f["linksNoText"]!! <= 2) Status.WARN else Status.FAIL, "${f["linksNoText"]!!.toInt()} links without text")
        if (has("lang")) add(Cat.A11Y, "lang", "<html> has a lang attribute", 5, if (f["lang"] == 1.0) Status.PASS else Status.FAIL, if (f["lang"] == 1.0) "Present" else "Missing")
        if (has("zoomBlocked")) add(Cat.A11Y, "zoom", "Page allows zooming", 5, if (f["zoomBlocked"] == 0.0) Status.PASS else Status.FAIL, if (f["zoomBlocked"] == 0.0) "Allowed" else "viewport disables zoom")

        if (has("https")) add(Cat.BEST, "https", "Uses HTTPS", 20, if (f["https"] == 1.0) Status.PASS else Status.FAIL, if (f["https"] == 1.0) "Secure connection" else "Served over http")
        if (has("mixed")) add(Cat.BEST, "mixed", "No mixed content", 15, if (f["mixed"] == 0.0) Status.PASS else Status.FAIL, "${f["mixed"]!!.toInt()} insecure sub-resources")
        if (has("doctype")) add(Cat.BEST, "doctype", "Has a doctype", 5, if (f["doctype"] == 1.0) Status.PASS else Status.FAIL, "")
        if (has("charset")) add(Cat.BEST, "charset", "Declares a character set", 5, if (f["charset"] == 1.0) Status.PASS else Status.WARN, "")
        if (has("viewport")) add(Cat.BEST, "viewport", "Has a viewport meta tag", 10, if (f["viewport"] == 1.0) Status.PASS else Status.FAIL, "")

        if (has("title")) add(Cat.SEO, "title", "Document has a <title>", 15, if (f["title"]!! > 0) Status.PASS else Status.FAIL, "${f["title"]!!.toInt()} characters")
        if (has("desc")) add(Cat.SEO, "desc", "Has a meta description", 15, if (f["desc"] == 1.0) Status.PASS else Status.WARN, "")
        if (has("canonical")) add(Cat.SEO, "canonical", "Has a canonical link", 8, if (f["canonical"] == 1.0) Status.PASS else Status.WARN, "")
        if (has("viewport")) add(Cat.SEO, "viewport2", "Mobile friendly viewport", 10, if (f["viewport"] == 1.0) Status.PASS else Status.FAIL, "")
        if (has("robots")) add(Cat.SEO, "robots", "Page is indexable", 10, if (f["robots"] == 1.0) Status.PASS else Status.FAIL, "")
        if (has("h1")) add(Cat.SEO, "h1", "One main heading", 5, if (f["h1"] == 1.0) Status.PASS else Status.WARN, "${f["h1"]!!.toInt()} <h1> element(s)")
        if (has("lang")) add(Cat.SEO, "lang2", "Language is declared", 5, if (f["lang"] == 1.0) Status.PASS else Status.WARN, "")
        return out
    }

    /** 0..100 per category: weighted average with pass = 1, warn = 0.5, fail = 0. Categories without audits are null. */
    fun score(audits: List<Audit>): Map<Cat, Int?> = Cat.values().associateWith { c ->
        val a = audits.filter { it.cat == c }
        val w = a.sumOf { it.weight }
        if (w == 0) null else Math.round(100.0 * a.sumOf { it.weight * (when (it.status) { Status.PASS -> 1.0; Status.WARN -> .5; Status.FAIL -> 0.0 }) } / w).toInt()
    }
}
