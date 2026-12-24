package io.github.mackweb.browser.engine

/** Maps MackDex's theme choices onto what the Material You page understands. Pure, unit-tested. */
object MaterialYouTheme {
    /**
     * The page's light/dark segment for a MackDex ThemeChoice name (SYSTEM, LIGHT, DARK). A WebView does not always follow the device's dark mode,
     * so SYSTEM becomes whatever the browser itself is showing right now ([systemDark]).
     */
    fun mode(choice: String, systemDark: Boolean = false): String = when (choice.uppercase()) { "LIGHT" -> "light"; "DARK" -> "dark"; else -> if (systemDark) "dark" else "light" }

    /** The reverse: the page's segment back to a ThemeChoice name. */
    fun choice(mode: String): String = when (mode.lowercase()) { "light" -> "LIGHT"; "dark" -> "DARK"; else -> "SYSTEM" }

    /** A palette accent as `#rrggbb` for the page's colour picker, or null when the palette is the default (the page keeps its own colour). */
    fun accentHex(argb: Int): String? = if (argb == 0) null else String.format("#%06x", argb and 0xFFFFFF)
}
