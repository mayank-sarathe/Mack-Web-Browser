package io.github.mackweb.browser.engine

/**
 * The in-app miniplayer: a watched video shrinks into a corner while the site is browsed behind it, as in the site's own app.
 * Their mobile websites have none, so the browser keeps the watch page in its own small view and opens the site's home beneath.
 */
object MiniPlayerPolicy {
    /** A drag downward on the video at least this far (dp) minimises it. */
    const val DRAG_DP = 72f

    /** A page that shows one video to watch. Shorts is a feed of them and has no miniplayer in the app either. */
    fun canMinimise(url: String): Boolean {
        val uri = parse(url) ?: return false
        val host = uri.host.lowercase()
        val path = uri.path.orEmpty()
        return when {
            host == "music.youtube.com" || host == "studio.youtube.com" -> false
            host == "youtube.com" || host.endsWith(".youtube.com") -> path == "/watch" || path.startsWith("/live/")
            host == "dailymotion.com" || host.endsWith(".dailymotion.com") -> path.startsWith("/video/")
            else -> false
        }
    }

    /** The site's first page, shown behind the miniplayer. */
    fun homeOf(url: String): String = "https://" + (parse(url)?.host ?: "m.youtube.com") + "/"

    /**
     * The small window's [width, height] in pixels, in the video's own shape as the system's floating window is: wide for a
     * landscape video, tall for a portrait one. [density] is pixels per dp. It never gets too narrow for its buttons.
     */
    fun size(pageWidth: Int, pageHeight: Int, videoWidth: Int, videoHeight: Int, density: Float): Pair<Int, Int> {
        val shape = if (videoWidth > 0 && videoHeight > 0) (videoWidth.toFloat() / videoHeight).coerceIn(9f / 16f, 2.4f) else 16f / 9f
        val widest = minOf(pageWidth * 0.6f, 360 * density)
        val tallest = minOf(pageHeight * 0.45f, 340 * density)
        val width = minOf(widest, tallest * shape).coerceAtLeast(170 * density)
        return width.toInt() to (width / shape).toInt()
    }

    /**
     * Where the small window's top left corner goes: [atX] and [atY] are how far along the room it has, 0 to 1, so that it
     * keeps its place when the screen turns or the video changes shape. [margin] from the edges, [below] left free at the bottom.
     */
    fun spot(pageWidth: Int, pageHeight: Int, width: Int, height: Int, atX: Float, atY: Float, margin: Int, below: Int): Pair<Int, Int> {
        fun along(room: Int, at: Float) = margin + ((room - margin).coerceAtLeast(0) * at.coerceIn(0f, 1f)).toInt()
        return along(pageWidth - width - margin, atX) to along(pageHeight - height - below, atY)
    }

    /** The reverse of [spot] on one axis: how far [at] is between [margin] and [end]. */
    fun along(at: Int, margin: Int, end: Int): Float = if (end <= margin) 1f else ((at - margin).toFloat() / (end - margin)).coerceIn(0f, 1f)

    /** A window pushed a third of itself past a side edge is tucked away there, not closed: -1 left, 1 right, 0 neither. */
    fun tuckSide(left: Int, pageWidth: Int, width: Int): Int = if (left < -width / 3) -1 else if (left + width > pageWidth + width / 3) 1 else 0

    /**
     * Where a video shrunk again starts, left to right: in the bottom left corner if the last one was left there, else in the
     * bottom right, wherever else it had been.
     */
    fun startsAt(atX: Float, atY: Float): Float = if (atX < 0.2f && atY > 0.8f) 0f else 1f

    /**
     * The corner a let-go window glides to, one axis at a time (0 left or top, 1 right or bottom): the way the finger took it
     * if it [moved] further than [far] that way, and not mostly the [other] way; else the half it is in, [at].
     */
    fun cornerAt(at: Float, moved: Float, other: Float, far: Float): Float = when {
        kotlin.math.abs(moved) > far && kotlin.math.abs(moved) > kotlin.math.abs(other) * 0.4f -> if (moved > 0) 1f else 0f
        else -> if (at < 0.5f) 0f else 1f
    }

    /** How long the let-go window takes to come to rest. */
    const val SPRING_SECONDS = 0.65f

    /**
     * How far a let-go window still is from its corner, [seconds] after it was [from] that far off and moving at [speed] a
     * second: past the corner and back to rest, like jelly. A flick carries it further past than a gentle let-go.
     * A damped spring: less [DAMPING] bounces more, a higher [RATE] is quicker.
     */
    fun spring(seconds: Float, from: Float, speed: Float): Float {
        val wave = RATE * kotlin.math.sqrt(1 - DAMPING * DAMPING)
        val t = seconds.coerceAtLeast(0f)
        return kotlin.math.exp(-DAMPING * RATE * t) * (from * kotlin.math.cos(wave * t) + (speed + DAMPING * RATE * from) / wave * kotlin.math.sin(wave * t))
    }

    private const val DAMPING = 0.55f
    private const val RATE = 18f

    /** Whether [dx], [dy] (any unit, y grows downward, [far] in the same unit) is a deliberate pull downward. */
    fun isMinimiseDrag(dx: Float, dy: Float, far: Float) = dy >= far && dy > kotlin.math.abs(dx) * 2

    private fun parse(url: String): java.net.URI? = runCatching { java.net.URI(url.substringBefore('?').substringBefore('#')) }.getOrNull()
        ?.takeIf { it.scheme.equals("https", true) && it.host != null }
}
