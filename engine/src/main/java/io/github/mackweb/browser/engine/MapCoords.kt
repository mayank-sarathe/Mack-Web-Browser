package io.github.mackweb.browser.engine

import java.net.URLDecoder
import kotlin.math.abs
import kotlin.math.floor

/**
 * A coordinate pair kept as the original decimal text, so nothing is rounded: `22.9482134` stays `22.9482134`.
 * [source] says how reliable it is: [Source.PIN] is the dropped or selected place, [Source.VIEW] is only where the map is centred.
 */
data class Coord(val lat: String, val lng: String, val source: Source) {
    enum class Source(val label: String) { PIN("Pin"), VIEW("Map view"), PAGE("Page"), GPS("GPS") }

    val latD get() = lat.toDouble()
    val lngD get() = lng.toDouble()
    val decimal get() = "$lat, $lng"
    val json get() = "{\"lat\":$lat,\"lng\":$lng}"
    val mapsLink get() = "https://www.google.com/maps?q=$lat,$lng"
    val dms get() = "${dms(latD, 'N', 'S')} ${dms(lngD, 'E', 'W')}"

    private fun dms(v: Double, pos: Char, neg: Char): String {
        val a = abs(v); val d = floor(a).toInt(); val mf = (a - d) * 60; val m = floor(mf).toInt(); val s = (mf - m) * 60
        return "%d°%02d'%04.1f\"%c".format(java.util.Locale.US, d, m, s, if (v >= 0) pos else neg)
    }

    companion object {
        /** Keeps every digit a `Double` carries (up to 17 significant): `28.61312022864921`, never `28.6131202`. Only meaningless trailing zeros go. */
        fun plain(v: Double): String = java.math.BigDecimal(v.toString()).stripTrailingZeros().toPlainString()

        fun of(lat: Double, lng: Double, source: Source) = Coord(plain(lat), plain(lng), source)
    }
}

/** Finds coordinates in map URLs and page text. Pure JVM so it is unit-tested. */
object MapCoords {
    private const val N = "-?\\d{1,3}(?:\\.\\d+)?"
    private val PIN = Regex("!3d($N)!4d($N)")
    private val AT = Regex("@($N),($N)(?:,|/|\$)")
    private val PAIR = Regex("^($N)[,\\s]+($N)\$")
    private val OSM_MAP = Regex("map=\\d{1,2}/($N)/($N)")
    private val TEXT_PAIR = Regex("($N)\\s*,\\s*($N)")

    private fun ok(lat: String, lng: String): Boolean {
        val a = lat.toDoubleOrNull() ?: return false; val b = lng.toDoubleOrNull() ?: return false
        return abs(a) <= 90.0 && abs(b) <= 180.0
    }

    private fun make(lat: String, lng: String, s: Coord.Source): Coord? = if (ok(lat, lng)) Coord(lat, lng, s) else null

    private fun decode(s: String) = try { URLDecoder.decode(s, "UTF-8") } catch (_: Exception) { s }

    /** Exact pin first (`!3d..!4d..`, OSM `mlat/mlon`, `q=lat,lng`, `/place/lat,lng`), else the viewport centre (`@lat,lng`, `ll=`, `center=`, `#map=`). */
    fun parse(url: String?): Coord? = pin(url) ?: view(url)

    /** The exact pin: `!3d..!4d..`, OSM `mlat/mlon`, `q=lat,lng`, `/place/lat,lng`. */
    fun pin(url: String?): Coord? {
        if (url.isNullOrBlank() || url.length > 8000) return null
        val u = decode(url)
        PIN.findAll(u).lastOrNull()?.let { m -> make(m.groupValues[1], m.groupValues[2], Coord.Source.PIN)?.let { return it } }
        param(u, "mlat")?.let { la -> param(u, "mlon")?.let { lo -> make(la, lo, Coord.Source.PIN)?.let { return it } } }
        for (k in listOf("q", "query", "destination", "daddr", "saddr")) param(u, k)?.let { v -> PAIR.find(v.trim())?.let { m -> make(m.groupValues[1], m.groupValues[2], Coord.Source.PIN)?.let { return it } } }
        PATH_PAIR.find(u)?.let { m -> make(m.groupValues[1], m.groupValues[2], Coord.Source.PIN)?.let { return it } }
        return null
    }

    /** Where the map is centred: `@lat,lng`, `ll=`, `center=`, OSM `#map=z/lat/lng`. Independent of any pin. */
    fun view(url: String?): Coord? {
        if (url.isNullOrBlank() || url.length > 8000) return null
        val u = decode(url)
        AT.find(u)?.let { m -> make(m.groupValues[1], m.groupValues[2], Coord.Source.VIEW)?.let { return it } }
        for (k in listOf("ll", "center", "sll", "cbll")) param(u, k)?.let { v -> PAIR.find(v.trim())?.let { m -> make(m.groupValues[1], m.groupValues[2], Coord.Source.VIEW)?.let { return it } } }
        OSM_MAP.find(u)?.let { m -> make(m.groupValues[1], m.groupValues[2], Coord.Source.VIEW)?.let { return it } }
        return null
    }

    /** First plausible `lat, lng` pair with at least 4 decimals in visible text (used by the page probe). */
    fun fromText(text: String?): Coord? {
        if (text.isNullOrBlank()) return null
        for (m in TEXT_PAIR.findAll(text)) {
            if (m.groupValues[1].substringAfter('.', "").length < 4 || m.groupValues[2].substringAfter('.', "").length < 4) continue
            make(m.groupValues[1], m.groupValues[2], Coord.Source.PAGE)?.let { return it }
        }
        return null
    }

    /** Decimals after the point in the shorter half of the pair: how precise the whole pair is. */
    fun precision(c: Coord): Int = minOf(c.lat.substringAfter('.', "").length, c.lng.substringAfter('.', "").length)

    /** The most precise pair among [texts] (menu items, labels, place-card text). Ties go to the first. Needs at least 4 decimals. */
    fun mostPrecise(texts: List<String>, source: Coord.Source = Coord.Source.PAGE): Coord? =
        texts.flatMap { t -> TEXT_PAIR.findAll(t).mapNotNull { m ->
            if (m.groupValues[1].substringAfter('.', "").length < 4 || m.groupValues[2].substringAfter('.', "").length < 4) null else make(m.groupValues[1], m.groupValues[2], source)
        }.toList() }.maxByOrNull { precision(it) }

    /** Built once per key: this runs on the main thread each time a page's loading bar moves. */
    private val PARAMS = java.util.concurrent.ConcurrentHashMap<String, Regex>()
    private val PATH_PAIR by lazy { Regex("/(?:place|search|dir)/($N),\\s*($N)(?:/|\$|\\?|@)") }

    private fun param(url: String, key: String): String? =
        PARAMS.getOrPut(key) { Regex("[?&#]$key=([^&#]*)") }.find(url)?.groupValues?.get(1)
}
