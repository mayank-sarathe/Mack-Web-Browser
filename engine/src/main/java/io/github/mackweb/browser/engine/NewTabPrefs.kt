package io.github.mackweb.browser.engine

/** Minimal key-value storage so the colour and New Tab choices can be saved (and tested) without Android. */
interface KeyValue {
    fun get(key: String): String?
    fun put(key: String, value: String?)
}

/** A colour theme: two accents (Light, Dark) and a soft surface tint. Colours are ARGB ints. */
data class Palette(val id: String, val name: String, val accentLight: Int, val accentDark: Int, val tintLight: Int, val tintDark: Int) {
    fun accent(dark: Boolean) = if (dark) accentDark else accentLight
    fun tint(dark: Boolean) = if (dark) tintDark else tintLight
}

object Palettes {
    const val DEFAULT_ID = "default"
    val all: List<Palette> = listOf(
        // "default" keeps each layout's own accent: the colours below are only the swatch preview, accent 0 means "do not override".
        Palette(DEFAULT_ID, "Default MackDex", 0, 0, 0, 0),
        Palette("ocean", "Ocean Blue", 0xFF0B6BCB.toInt(), 0xFF6CB6FF.toInt(), 0xFF2D7DD2.toInt(), 0xFF3A86C8.toInt()),
        Palette("emerald", "Emerald", 0xFF0E8A5F.toInt(), 0xFF4FD1A1.toInt(), 0xFF1FA67A.toInt(), 0xFF2FA37E.toInt()),
        Palette("coral", "Coral Rose", 0xFFD6455D.toInt(), 0xFFFF8A9B.toInt(), 0xFFE8627A.toInt(), 0xFFD0647A.toInt()),
        Palette("slate", "Slate", 0xFF475569.toInt(), 0xFF9FB0C6.toInt(), 0xFF64748B.toInt(), 0xFF7B8CA3.toInt()),
        Palette("violet", "Violet", 0xFF6D3FD6.toInt(), 0xFFB79CFF.toInt(), 0xFF8B5CF6.toInt(), 0xFF8E72E0.toInt()),
        Palette("amber", "Amber", 0xFFB86900.toInt(), 0xFFFFC15A.toInt(), 0xFFE09F1F.toInt(), 0xFFD9A441.toInt()),
    )
    fun byId(id: String?) = all.firstOrNull { it.id == id } ?: all.first()
}

/** Which backdrop the New Tab page uses. */
/** [WALL] is one of the built-in wallpapers ([StartLayout.WALLS]); which one is kept beside it. */
enum class NewTabBackground { CLEAN, GRADIENT, IMAGE, WALL }

/** One tile of the shortcuts grid. */
data class Shortcut(val name: String, val url: String)

/**
 * Per-profile appearance choices: colour theme, New Tab backdrop and shortcuts. Every key carries the profile id, so profiles never
 * share them. Nothing here touches Android.
 */
class NewTabPrefs(private val kv: KeyValue) {
    private fun key(profile: String, what: String) = "nt_${what}_$profile"

    /** Removes every appearance and shortcut key of [profile] (used when the profile is deleted). */
    fun forget(profile: String) { listOf("palette", "bg", "bgv", "grad", "todopins", "todomy", "tododue", "shortcuts", "shortcut_times", "shortcut_tombs", "todo", "wall", "tone", "clock", "head", "row", "tab", "widgets", "scroll", "below", "layout", "face").forEach { kv.put(key(profile, it), null) } }

    fun palette(profile: String): Palette = Palettes.byId(kv.get(key(profile, "palette")))
    fun setPalette(profile: String, id: String) = kv.put(key(profile, "palette"), Palettes.byId(id).id)

    fun background(profile: String): NewTabBackground = NewTabBackground.entries.firstOrNull { it.name == kv.get(key(profile, "bg")) } ?: NewTabBackground.CLEAN
    /** Every backdrop picked from now on is stamped ([BG_STAMP]), so it can be told from one stored before the wallpapers existed. */
    fun setBackground(profile: String, b: NewTabBackground) { kv.put(key(profile, "bg"), b.name); kv.put(key(profile, "bgv"), BG_STAMP) }

    /**
     * False until the user picks a backdrop: the Classic page then shows its default wallpaper for the theme.
     *
     * The rule for someone upgrading from the page that had no wallpapers (only Clean, Gradient and a picture):
     * - nothing stored: never chose, so the wallpaper shows;
     * - Gradient with the first swatch, stored before the wallpapers existed: that is what one tap on "Gradient" gave by itself, no colour
     *   was ever picked, and at the time there was no wallpaper to prefer. It is not counted as a choice, so the wallpaper shows. The
     *   stored value is left alone and Gradient is still one tap away in Customize;
     * - Clean, a Gradient swatch the user picked (2 to 6), or their own picture: a deliberate choice, kept;
     * - anything picked after the wallpapers arrived (stamped), the first Gradient swatch included: kept.
     */
    fun backgroundChosen(profile: String): Boolean {
        val bg = kv.get(key(profile, "bg")) ?: return false
        val stamped = kv.get(key(profile, "bgv")) != null
        return stamped || !(bg == NewTabBackground.GRADIENT.name && gradient(profile) == 0)
    }
    /** The built-in wallpaper's name, or "" for the default of the current theme. */
    fun wall(profile: String): String = kv.get(key(profile, "wall")).orEmpty().takeIf { it in StartLayout.WALLS }.orEmpty()
    fun setWall(profile: String, name: String) { if (name in StartLayout.WALLS) { kv.put(key(profile, "wall"), name); setBackground(profile, NewTabBackground.WALL) } }
    /** What was measured on the user's picture when it was chosen ([WallpaperTone]); null until measured. */
    fun imageTone(profile: String): WallpaperTone.Result? = WallpaperTone.decode(kv.get(key(profile, "tone")))
    fun setImageTone(profile: String, t: WallpaperTone.Result?) = kv.put(key(profile, "tone"), t?.let(WallpaperTone::encode))

    // ---- the Classic Start Page ("Open Sky"): what stands at the top, the shortcut row, the card row, and what scrolls below ----
    /** A row saved while Clock and Dynamic Mack were cards is rewritten once, and the clock moves to the top of the page ([StartLayout.migrate]). */
    private fun migrate(profile: String) {
        val m = StartLayout.migrate(kv.get(key(profile, "widgets")), kv.get(key(profile, "head")).takeIf { it in StartLayout.HEADS }) ?: return
        m.head?.let { kv.put(key(profile, "head"), it) }
        kv.put(key(profile, "widgets"), StartLayout.encode(m.widgets))
    }
    /** What stands at the top of the Classic page: the stored logo choice, with the clock as [clock] says. */
    fun head(profile: String): String { migrate(profile); return ClockRule.head(storedHead(profile), clock(profile)) }
    /** Picking a top (directly or through a preset) is also a choice about the clock, for both Start Pages. */
    fun setHead(profile: String, v: String) { migrate(profile); if (v in StartLayout.HEADS) { kv.put(key(profile, "head"), v); setClock(profile, ClockRule.hasClock(v)) } }
    private fun storedHead(profile: String): String = kv.get(key(profile, "head")).takeIf { it in StartLayout.HEADS } ?: StartLayout.DEFAULT_HEAD

    /** The clock on or off, one choice for both Start Pages ([ClockRule]); null while the user has never chosen. */
    fun clock(profile: String): Boolean? = when (kv.get(key(profile, "clock"))) { "1" -> true; "0" -> false; else -> null }
    fun setClock(profile: String, on: Boolean) = kv.put(key(profile, "clock"), if (on) "1" else "0")
    /** Takes over a choice made before the two pages shared one. Does nothing once a shared choice is stored. */
    fun adoptClock(profile: String, materialYouClock: Boolean, materialYouInUse: Boolean) {
        if (clock(profile) != null) return
        migrate(profile)
        // only a stored top can show an earlier choice: the default (which has a clock) is not one
        ClockRule.earlierChoice(kv.get(key(profile, "head")).takeIf { it in StartLayout.HEADS } ?: "logo", materialYouClock, materialYouInUse)?.let { setClock(profile, it) }
    }
    /** The Start Page layout ([StartLayout.LAYOUTS]); "centred" until the user chooses, so an existing install keeps it. */
    fun startLayout(profile: String): String = kv.get(key(profile, "layout")).takeIf { it in StartLayout.LAYOUTS } ?: StartLayout.LAYOUTS.first()
    fun setStartLayout(profile: String, v: String) { if (v in StartLayout.LAYOUTS) kv.put(key(profile, "layout"), v) }
    /** The clock style ([StartLayout.CLOCK_STYLES]); "digital" until the user chooses. Kept apart from "clock", which says whether one shows. */
    fun clockStyle(profile: String): String = kv.get(key(profile, "face")).takeIf { it in StartLayout.CLOCK_STYLES } ?: StartLayout.CLOCK_STYLES.first()
    fun setClockStyle(profile: String, v: String) { if (v in StartLayout.CLOCK_STYLES) kv.put(key(profile, "face"), v) }
    fun row(profile: String): String = kv.get(key(profile, "row")).takeIf { it in StartLayout.ROWS } ?: StartLayout.ROWS.first()
    fun setRow(profile: String, v: String) { if (v in StartLayout.ROWS) kv.put(key(profile, "row"), v) }
    /** The tab of the shortcut row used last ("fav" or "meet"), or "" on a new install (the page then opens on Meetings while there are no favorites). */
    fun tab(profile: String): String = kv.get(key(profile, "tab")).takeIf { it in StartLayout.TABS }.orEmpty()
    fun setTab(profile: String, v: String) { if (v in StartLayout.TABS) kv.put(key(profile, "tab"), v) }
    /** Every card in the user's order, each on or off. Unknown names are dropped and new ones are added at the end, off. */
    fun widgets(profile: String): List<StartLayout.Widget> { migrate(profile); return StartLayout.decode(kv.get(key(profile, "widgets"))) }
    fun setWidgets(profile: String, list: List<StartLayout.Widget>) { migrate(profile); kv.put(key(profile, "widgets"), StartLayout.encode(list)) }
    /** "Page scrolls": on unless the user turned it off, so a new profile and one from before the choice existed both scroll. */
    fun scroll(profile: String): Boolean = kv.get(key(profile, "scroll")) != "0"
    fun setScroll(profile: String, on: Boolean) = kv.put(key(profile, "scroll"), if (on) "1" else "0")
    /** The features also shown as a full-width section below the first screen ([StartLayout.SECTIONS]); none until chosen. */
    fun below(profile: String): Set<String> = kv.get(key(profile, "below")).orEmpty().split(',').filter { it in StartLayout.SECTIONS }.toSet()
    fun setBelow(profile: String, id: String, on: Boolean) {
        if (id !in StartLayout.SECTIONS) return
        val now = below(profile); val next = if (on) now + id else now - id
        kv.put(key(profile, "below"), StartLayout.SECTIONS.filter { it in next }.joinToString(","))
    }

    // ---- To-Do: the profile's task list ([TodoList] holds the rules). Dropped with the profile; never written for Guest or a private tab. ----
    fun todo(profile: String): List<TodoList.Item> {
        val pins = TodoList.decodePins(kv.get(key(profile, "todopins")))
        val dues = TodoList.decodeDues(kv.get(key(profile, "tododue")))
        return TodoList.decode(kv.get(key(profile, "todo"))).let { l -> if (pins.isEmpty() && dues.isEmpty()) l else l.map { it.copy(pinned = it.id in pins, due = dues[it.id]) } }
    }
    fun setTodo(profile: String, list: List<TodoList.Item>) {
        kv.put(key(profile, "todo"), TodoList.encode(list).ifEmpty { null })
        kv.put(key(profile, "todopins"), TodoList.encodePins(list).ifEmpty { null })
        kv.put(key(profile, "tododue"), TodoList.encodeDues(list).ifEmpty { null })
    }
    /** True once the tasks the Material You page used to keep in its own storage have been merged into this list ([TodoImport]): asked once per profile. */
    fun todoImported(profile: String): Boolean = kv.get(key(profile, "todomy")) == "1"
    fun setTodoImported(profile: String) = kv.put(key(profile, "todomy"), "1")

    /** Which of the built-in gradients, 0-based. */
    fun gradient(profile: String): Int = kv.get(key(profile, "grad"))?.toIntOrNull()?.coerceIn(0, GRADIENTS - 1) ?: 0
    fun setGradient(profile: String, i: Int) = kv.put(key(profile, "grad"), i.coerceIn(0, GRADIENTS - 1).toString())

    fun shortcuts(profile: String): List<Shortcut> = decode(kv.get(key(profile, "shortcuts")))
    /** Saves the tiles and stamps what changed (new or renamed tiles get [now], removed ones leave a deletion record) so they can sync. */
    fun setShortcuts(profile: String, list: List<Shortcut>, now: Long = System.currentTimeMillis()) {
        val old = shortcuts(profile); val fresh = decode(encode(list))
        val times = times(profile).toMutableMap(); val tombs = tombs(profile).toMutableMap()
        for (s in fresh) if (old.none { it.url == s.url && it.name == s.name }) { times[s.url] = now; tombs.remove(s.url) }
        for (o in old) if (fresh.none { it.url == o.url }) { times.remove(o.url); tombs[o.url] = now }
        kv.put(key(profile, "shortcuts"), encode(fresh)); putTimes(profile, times, tombs)
    }

    /** The tiles and their deletion records, ready for [BookmarkSync.merge]. */
    fun shortcutSync(profile: String): SyncSet {
        val t = times(profile)
        return SyncSet(shortcuts(profile).map { SyncBookmark(it.name, it.url, t[it.url] ?: 0L) }, tombs(profile).map { SyncTomb(it.key, it.value) })
    }

    /** Replaces the tiles with a merged set, keeping the merged timestamps. */
    fun applyShortcutSync(profile: String, set: SyncSet) {
        kv.put(key(profile, "shortcuts"), encode(set.items.map { Shortcut(it.title, it.url) }))
        putTimes(profile, set.items.associate { it.url to it.time }, set.tombs.associate { it.url to it.time })
    }

    private fun times(profile: String) = parseMap(kv.get(key(profile, "shortcut_times")))
    private fun tombs(profile: String) = parseMap(kv.get(key(profile, "shortcut_tombs")))
    private fun putTimes(profile: String, times: Map<String, Long>, tombs: Map<String, Long>) {
        kv.put(key(profile, "shortcut_times"), times.entries.joinToString("\n") { clean(it.key) + "\t" + it.value })
        kv.put(key(profile, "shortcut_tombs"), tombs.entries.joinToString("\n") { clean(it.key) + "\t" + it.value })
    }
    private fun parseMap(s: String?): Map<String, Long> = s.orEmpty().split('\n').mapNotNull { l -> l.split('\t').takeIf { it.size == 2 && it[0].isNotBlank() }?.let { it[0] to (it[1].toLongOrNull() ?: 0L) } }.toMap()

    companion object {
        const val GRADIENTS = 6
        /** The mark on a backdrop picked since the built-in wallpapers exist. */
        const val BG_STAMP = "2"
        const val MAX_SHORTCUTS = 24
        private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').trim()
        fun encode(list: List<Shortcut>): String = list.take(MAX_SHORTCUTS).joinToString("\n") { clean(it.name) + "\t" + clean(it.url) }
        fun decode(s: String?): List<Shortcut> = s.orEmpty().split('\n').mapNotNull { line ->
            val p = line.split('\t'); if (p.size == 2 && p[1].isNotBlank()) Shortcut(p[0].ifBlank { p[1] }, p[1]) else null
        }
    }
}
