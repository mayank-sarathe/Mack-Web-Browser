package io.github.mackweb.browser.engine

/**
 * The Classic Start Page ("Open Sky"): the names of its choices, the widget shelf and the three presets. Pure data, so the page, the
 * store ([NewTabPrefs]) and the tests agree on one list. The To-Do widget draws the profile's real task list ([TodoList]).
 */
object StartLayout {
    /** What stands at the top of the page: the logo, the logo with the clock beside it, the clock alone, or nothing. */
    val HEADS = listOf("logo", "both", "clock", "none")
    /** The top while the user has never chosen one: the logo with the clock beside it. */
    const val DEFAULT_HEAD = "both"
    /** How a tablet on its side lays the page out: one centred column, or two columns. Upright and on a phone the page is always centred. */
    val LAYOUTS = listOf("centred", "two")
    /** The clock's look: two digital, two analog (the second with numbers). Drawn by the page; the first is the default. */
    val CLOCK_STYLES = listOf("digital", "bold", "analog", "numbers")
    /** The shortcut row: both as tabs, favorites only, meetings only. */
    val ROWS = listOf("both", "fav", "meet")
    val TABS = listOf("fav", "meet")
    /** Built-in wallpapers, drawn by the page itself (bundled, no network). The value is the tone of the picture: text set straight on it is white on "d" and ink on "l". */
    val WALLS = linkedMapOf("dusk" to "d", "ribbon" to "d", "aurora" to "d", "dawn" to "l", "tide" to "l")
    fun defaultWall(dark: Boolean) = if (dark) "dusk" else "dawn"

    /** The card row, in its default order: four cards. The clock stands at the top of the page ([HEADS]) and Dynamic Mack has its own link and section. */
    val WIDGETS = listOf("shields", "turbo", "todo", "share")
    /** Cards the row had before: the Clock and the Dynamic Mack card. Only [migrate] still knows them. */
    private val LEGACY = setOf("clock", "proj")
    data class Widget(val id: String, val on: Boolean)

    /** While the page scrolls, these can also be shown as a full-width section below the first screen (each off until chosen). */
    val SECTIONS = listOf("shields", "turbo", "share")

    /** A preset is a starting point: it sets the top, the status line, the Dynamic Mack link and which cards are on. */
    data class Preset(val id: String, val head: String, val line: Boolean, val proj: Boolean, val on: Set<String>)
    val PRESETS = listOf(
        Preset("minimal", "logo", line = false, proj = false, on = emptySet()),
        Preset("balanced", DEFAULT_HEAD, line = true, proj = true, on = emptySet()),
        Preset("everything", "both", line = true, proj = true, on = WIDGETS.toSet()),
    )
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

    /** More cards than this is "getting busy": four fit one row on a tablet, two on a phone under 700 dp tall. */
    fun busyAbove(phone: Boolean, heightDp: Int): Int = if (phone && heightDp < 700) 2 else 4

    private fun pairs(s: String?): List<Widget> = s.orEmpty().split(',').mapNotNull { part -> part.split(':').takeIf { it.size == 2 }?.let { Widget(it[0], it[1] == "1") } }.distinctBy { it.id }
    fun encode(list: List<Widget>): String = list.filter { it.id in WIDGETS }.distinctBy { it.id }.joinToString(",") { it.id + ":" + if (it.on) 1 else 0 }
    /** Unknown names are dropped; a card the saved row does not have yet is added at the end, off. */
    fun decode(s: String?): List<Widget> {
        val got = pairs(s).filter { it.id in WIDGETS }
        return got + WIDGETS.filter { id -> got.none { it.id == id } }.map { Widget(it, false) }
    }

    /** What a row saved with the old cards becomes: the four cards, and the top of the page to store ([head] null: leave the stored one alone). */
    data class Migrated(val widgets: List<Widget>, val head: String?)
    /**
     * A row saved while Clock and Dynamic Mack were cards, or null when [saved] has neither (nothing to do).
     * - The Clock card was on: the clock moves to the top of the page. Beside the logo when the top was the logo ("both"), in its place
     *   when the top was empty; a top that already was the clock stays.
     * - The row was exactly the old Everything preset (with or without To-Do, which came later): it stays Everything, all four cards on.
     * - The Dynamic Mack card is dropped: its link in the corner and its section below the page are a switch of their own.
     * The order of the cards that remain is the user's and is kept; To-Do, when the row is older than it, goes after Turbo.
     */
    fun migrate(saved: String?, head: String?): Migrated? {
        val all = pairs(saved)
        if (all.none { it.id in LEGACY }) return null
        val on = all.filter { it.on }.map { it.id }.toSet()
        val wasEverything = on == setOf("shields", "turbo", "clock") || on == setOf("shields", "turbo", "todo", "clock")
        var kept = all.filter { it.id in WIDGETS }
        if (kept.none { it.id == "todo" } && wasEverything) kept = kept.toMutableList().apply { add(indexOfFirst { it.id == "turbo" } + 1, Widget("todo", true)) }
        val list = decode(encode(kept)).map { if (wasEverything) Widget(it.id, true) else it }
        val top = if ("clock" !in on) null else when (head) { null, "logo" -> "both"; "none" -> "clock"; else -> null }
        return Migrated(list, top)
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

/**
 * "Show the clock" is one setting for both Start Pages. While the user has never chosen, each page keeps its own default (Classic: the logo
 * alone; Material You: the clock shown). The logo choice of the Classic page is kept apart from it and never changes with the clock.
 */
object ClockRule {
    fun hasClock(head: String): Boolean = head == "both" || head == "clock"

    /** [head] with the clock as [choice] says (null: as stored); whether the logo shows is left alone. */
    fun head(head: String, choice: Boolean?): String {
        if (choice == null) return head
        val logo = head == "logo" || head == "both"
        return if (choice) { if (logo) "both" else "clock" } else { if (logo) "logo" else "none" }
    }

    /**
     * What a user had chosen before there was one setting: only a value that differs from that page's default shows a choice (a Classic top
     * with a clock, or Material You's clock switched off). When both do, they contradict each other and the page in use wins.
     */
    fun earlierChoice(classicHead: String, materialYouClock: Boolean, materialYouInUse: Boolean): Boolean? {
        val classicOn = hasClock(classicHead); val materialYouOff = !materialYouClock
        return when {
            classicOn && materialYouOff -> !materialYouInUse
            classicOn -> true
            materialYouOff -> false
            else -> null
        }
    }
}
