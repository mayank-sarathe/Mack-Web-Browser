package io.github.mackweb.browser.engine

/**
 * The Classic Start Page ("Open Sky"): the names of its choices, the widget shelf and the three presets. Pure data, so the page, the
 * store ([NewTabPrefs]) and the tests agree on one list. The To-Do widget draws the profile's real task list ([TodoList]).
 */
object StartLayout {
    /** What stands at the top of the page. */
    val HEADS = listOf("logo", "clock", "none")
    /** The shortcut row: both as tabs, favorites only, meetings only. */
    val ROWS = listOf("both", "fav", "meet")
    val TABS = listOf("fav", "meet")
    /** Built-in wallpapers, drawn by the page itself (bundled, no network). The value is the tone of the picture: text set straight on it is white on "d" and ink on "l". */
    val WALLS = linkedMapOf("dusk" to "d", "ribbon" to "d", "aurora" to "d", "dawn" to "l", "tide" to "l")
    fun defaultWall(dark: Boolean) = if (dark) "dusk" else "dawn"

    /** The widget shelf, in its default order. */
    val WIDGETS = listOf("shields", "turbo", "todo", "clock", "share", "proj")
    data class Widget(val id: String, val on: Boolean)

    /** A preset is a starting point: it sets the top, the status line, the Dynamic Mack link and which widgets are on. */
    data class Preset(val id: String, val head: String, val line: Boolean, val proj: Boolean, val on: Set<String>)
    val PRESETS = listOf(
        Preset("minimal", "logo", line = false, proj = false, on = emptySet()),
        Preset("balanced", "logo", line = true, proj = true, on = emptySet()),
        Preset("everything", "logo", line = true, proj = true, on = setOf("shields", "turbo", "todo", "clock")),
    )
    private val EVERYTHING_BEFORE_TODO = setOf("shields", "turbo", "clock")
    const val DEFAULT_PRESET = "balanced"
    const val CUSTOM = "custom"
    fun preset(id: String): Preset? = PRESETS.firstOrNull { it.id == id }

    /** The preset the current choices equal, or [CUSTOM]. */
    fun presetOf(head: String, line: Boolean, proj: Boolean, widgets: List<Widget>): String {
        val on = widgets.filter { it.on }.map { it.id }.toSet()
        return PRESETS.firstOrNull { it.head == head && it.line == line && it.proj == proj && it.on == on }?.id ?: CUSTOM
    }

    /** The stored order with [p]'s widgets switched on and every other one off. The order is the user's and is kept. */
    fun apply(p: Preset, widgets: List<Widget>): List<Widget> = widgets.map { Widget(it.id, it.id in p.on) }

    fun toggle(widgets: List<Widget>, id: String, on: Boolean): List<Widget> = widgets.map { if (it.id == id) Widget(id, on) else it }

    /** [order] as sent by the page: known names once each, in that order; anything it left out keeps its place at the end. */
    fun reorder(widgets: List<Widget>, order: List<String>): List<Widget> {
        val known = order.filter { it in WIDGETS }.distinct()
        val byId = widgets.associateBy { it.id }
        return (known + widgets.map { it.id }.filter { it !in known }).mapNotNull { byId[it] }
    }

    /** More widgets than this is "getting busy": four fit one row on a tablet, two on a phone under 700 dp tall. */
    fun busyAbove(phone: Boolean, heightDp: Int): Int = if (phone && heightDp < 700) 2 else 4

    fun encode(list: List<Widget>): String = list.filter { it.id in WIDGETS }.distinctBy { it.id }.joinToString(",") { it.id + ":" + if (it.on) 1 else 0 }
    fun decode(s: String?): List<Widget> {
        val got = s.orEmpty().split(',').mapNotNull { part -> part.split(':').takeIf { it.size == 2 && it[0] in WIDGETS }?.let { Widget(it[0], it[1] == "1") } }.distinctBy { it.id }
        // A shelf saved before To-Do existed that is exactly the old Everything preset stays Everything: To-Do joins it, after Turbo as in the default order.
        if (got.isNotEmpty() && got.none { it.id == "todo" } && got.filter { it.on }.map { it.id }.toSet() == EVERYTHING_BEFORE_TODO) {
            val at = got.indexOfFirst { it.id == "turbo" } + 1
            return got.toMutableList().apply { add(at, Widget("todo", true)) } + WIDGETS.filter { id -> id != "todo" && got.none { it.id == id } }.map { Widget(it, false) }
        }
        return got + WIDGETS.filter { id -> got.none { it.id == id } }.map { Widget(it, false) }
    }
}

/**
 * The readability rule for a picture the user chose. Only the wordmark and the clock sit straight on the picture; this measures the band
 * behind them once, when the picture is chosen: its tone (is the text white or ink), and how strong a soft local pool behind that text must
 * be so the text reaches 4.5:1 against the worst 3 % of the band's pixels. A calm picture needs no pool at all (0). Never a page-wide veil.
 */
object WallpaperTone {
    /** [light]: the band is light, so the text is ink and the pool (if any) is white. [pool]: the pool's opacity, 0 to [MAX_POOL]. */
    data class Result(val light: Boolean, val pool: Double)

    const val MAX_POOL = 0.72
    private const val INK = 0x1C2030
    private fun lin(v: Int): Double { val x = v / 255.0; return if (x <= 0.03928) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4) }
    fun luminance(r: Int, g: Int, b: Int): Double = 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
    fun contrast(a: Double, b: Double): Double = (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)

    /** [pixels] are the band's pixels as 0xRRGGBB (any alpha is ignored). An empty band counts as dark with no pool. */
    fun measure(pixels: IntArray): Result {
        if (pixels.isEmpty()) return Result(false, 0.0)
        val lum = DoubleArray(pixels.size) { i -> val p = pixels[i]; luminance(p shr 16 and 255, p shr 8 and 255, p and 255) }
        val light = lum.average() > 0.36
        val text = if (light) luminance(INK shr 16 and 255, INK shr 8 and 255, INK and 255) else 1.0
        // the worst pixels for this text: the darkest of a light band, the lightest of a dark one
        val order = pixels.indices.sortedBy { if (light) lum[it] else -lum[it] }
        val worst = pixels[order[(pixels.size * 0.03).toInt().coerceAtMost(pixels.size - 1)]]
        val pool = if (light) 255 else 0
        var a = 0.0
        while (a < MAX_POOL) {
            fun mix(c: Int) = Math.round(pool * a + c * (1 - a)).toInt()
            if (contrast(text, luminance(mix(worst shr 16 and 255), mix(worst shr 8 and 255), mix(worst and 255))) >= 4.5) break
            a += 0.04
        }
        return Result(light, Math.round(minOf(a, MAX_POOL) * 100) / 100.0)
    }

    fun encode(r: Result): String = (if (r.light) "l" else "d") + ":" + r.pool
    fun decode(s: String?): Result? {
        val p = s?.split(':')?.takeIf { it.size == 2 && (it[0] == "l" || it[0] == "d") } ?: return null
        return Result(p[0] == "l", p[1].toDoubleOrNull()?.coerceIn(0.0, MAX_POOL) ?: return null)
    }
}
