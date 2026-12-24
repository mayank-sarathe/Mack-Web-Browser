package io.github.mackweb.browser.shields

import android.content.Context
import io.github.mackweb.browser.engine.RequestFilter
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Removes well-known click-tracking query parameters. Everything else in the URL is kept as it was. */
object TrackingParams {
    private val EXACT = setOf("fbclid", "gclid", "gclsrc", "dclid", "gbraid", "wbraid", "msclkid", "yclid", "twclid", "ttclid", "li_fat_id",
        "mc_eid", "mc_cid", "igshid", "_hsenc", "_hsmi", "__hssc", "__hstc", "__hsfp", "hsctatracking", "mkt_tok", "vero_id", "oly_anon_id",
        "oly_enc_id", "ref_src", "ref_url", "s_cid", "trk", "trkinfo", "ocid", "_ga", "_gl", "rb_clickid", "wickedid", "spm")

    fun strip(url: String): String {
        val q = url.indexOf('?')
        if (q < 0) return url
        val hash = url.indexOf('#', q).let { if (it < 0) url.length else it }
        val query = url.substring(q + 1, hash)
        if (query.isEmpty()) return url
        val kept = query.split('&').filter { part ->
            val k = part.substringBefore('=').lowercase()
            !(k.startsWith("utm_") || k in EXACT)
        }
        if (kept.size == query.split('&').size) return url
        return url.substring(0, q) + (if (kept.isEmpty()) "" else "?" + kept.joinToString("&")) + url.substring(hash)
    }
}
