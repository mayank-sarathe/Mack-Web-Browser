package io.github.mackweb.browser.shields

import android.content.Context
import io.github.mackweb.browser.engine.RequestFilter
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Host and host/path-prefix lists from `assets/filters`. Subdomains match; a leading `www.` is irrelevant. */
class HostListEngine(standard: List<String>, strict: List<String>) : FilterEngine {
    override val name = "host list (${standard.size + strict.size} rules)"
    private class Rule(val host: String, val path: String?)
    private val std = parse(standard)
    private val strictOnly = parse(strict)

    private fun parse(lines: List<String>): Map<String, List<Rule>> {
        val m = HashMap<String, MutableList<Rule>>()
        for (raw in lines) {
            val l = raw.trim()
            if (l.isEmpty() || l.startsWith("#")) continue
            val slash = l.indexOf('/')
            val host = (if (slash < 0) l else l.substring(0, slash)).lowercase()
            m.getOrPut(host) { ArrayList() } += Rule(host, if (slash < 0) null else l.substring(slash))
        }
        return m
    }

    override fun matches(url: String, host: String, pageHost: String, thirdParty: Boolean, strict: Boolean): Boolean {
        var h = host
        while (true) {
            if (hit(std[h], url) || (strict && hit(strictOnly[h], url))) return true
            val dot = h.indexOf('.')
            if (dot < 0 || h.indexOf('.', dot + 1) < 0) return false // stop at the registrable domain
            h = h.substring(dot + 1)
        }
    }

    private fun hit(rules: List<Rule>?, url: String): Boolean {
        if (rules == null) return false
        for (r in rules) { if (r.path == null) return true; if (url.substringAfter("//").substringAfter('/', "").let { "/$it" }.startsWith(r.path)) return true }
        return false
    }

    companion object {
        fun fromAssets(context: Context): HostListEngine {
            fun read(n: String) = try { context.assets.open("filters/$n").bufferedReader().use { it.readLines() } } catch (_: Exception) { emptyList() }
            return HostListEngine(read("standard.txt"), read("strict.txt"))
        }
    }
}
