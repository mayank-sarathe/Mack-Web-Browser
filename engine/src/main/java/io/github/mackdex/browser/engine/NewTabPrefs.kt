package io.github.mackdex.browser.engine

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
enum class NewTabBackground { CLEAN, GRADIENT, IMAGE }

/** One tile of the shortcuts grid. */
data class Shortcut(val name: String, val url: String)

/**
 * Per-profile appearance choices: colour theme, New Tab backdrop and shortcuts. Every key carries the profile id, so profiles never
 * share them. Nothing here touches Android.
 */
class NewTabPrefs(private val kv: KeyValue) {
    private fun key(profile: String, what: String) = "nt_${what}_$profile"

    fun palette(profile: String): Palette = Palettes.byId(kv.get(key(profile, "palette")))
    fun setPalette(profile: String, id: String) = kv.put(key(profile, "palette"), Palettes.byId(id).id)

    fun background(profile: String): NewTabBackground = NewTabBackground.entries.firstOrNull { it.name == kv.get(key(profile, "bg")) } ?: NewTabBackground.CLEAN
    fun setBackground(profile: String, b: NewTabBackground) = kv.put(key(profile, "bg"), b.name)

    /** Which of the built-in gradients, 0-based. */
    fun gradient(profile: String): Int = kv.get(key(profile, "grad"))?.toIntOrNull()?.coerceIn(0, GRADIENTS - 1) ?: 0
    fun setGradient(profile: String, i: Int) = kv.put(key(profile, "grad"), i.coerceIn(0, GRADIENTS - 1).toString())

    fun shortcuts(profile: String): List<Shortcut> = decode(kv.get(key(profile, "shortcuts")))
    fun setShortcuts(profile: String, list: List<Shortcut>) = kv.put(key(profile, "shortcuts"), encode(list))

    companion object {
        const val GRADIENTS = 6
        const val MAX_SHORTCUTS = 24
        private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').trim()
        fun encode(list: List<Shortcut>): String = list.take(MAX_SHORTCUTS).joinToString("\n") { clean(it.name) + "\t" + clean(it.url) }
        fun decode(s: String?): List<Shortcut> = s.orEmpty().split('\n').mapNotNull { line ->
            val p = line.split('\t'); if (p.size == 2 && p[1].isNotBlank()) Shortcut(p[0].ifBlank { p[1] }, p[1]) else null
        }
    }
}
