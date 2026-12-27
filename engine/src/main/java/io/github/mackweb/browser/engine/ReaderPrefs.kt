package io.github.mackweb.browser.engine

/** The reader view's page colours. [dark] also tells the engine not to darken the page a second time. */
enum class ReaderTheme(val id: String, val label: String, val bg: String, val ink: String, val link: String, val dark: Boolean) {
    LIGHT("light", "Light", "#ffffff", "#1c1c1e", "#0b57d0", false),
    SEPIA("sepia", "Sepia", "#f4ecd8", "#3b2f20", "#8a4b12", false),
    DARK("dark", "Dark", "#16181c", "#d8dade", "#8ab4f8", true);

    fun next(): ReaderTheme = entries[(ordinal + 1) % entries.size]

    companion object {
        /** The saved choice; with none saved the reader follows the app's theme. */
        fun of(id: String?, appDark: Boolean): ReaderTheme = entries.firstOrNull { it.id == id } ?: if (appDark) DARK else LIGHT
    }
}

/** Font size and speaking speed of the reader view. */
object ReaderPrefs {
    const val DEFAULT_SIZE = 19
    const val MIN_SIZE = 13
    const val MAX_SIZE = 31
    const val SIZE_STEP = 2
    const val DEFAULT_RATE = 1f
    val RATES = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)

    fun size(saved: Int): Int = saved.coerceIn(MIN_SIZE, MAX_SIZE)
    fun stepSize(current: Int, direction: Int): Int = size(current + SIZE_STEP * direction)

    fun rate(saved: Float): Float = if (saved in RATES) saved else DEFAULT_RATE
    fun nextRate(current: Float): Float = RATES[(RATES.indexOf(rate(current)) + 1) % RATES.size]
    fun rateLabel(rate: Float): String = (if (rate == rate.toInt().toFloat()) rate.toInt().toString() else rate.toString()) + "×"
}
