package io.github.mackweb.browser.engine

/**
 * The "Turbo Downloads" showcase on both Start Pages. Reads the user's real Connections setting (0 = Auto 8x, otherwise 1, 4 or 16) and words it
 * without claiming more than was measured: 100 MiB at 500 KB/s per connection (a capped mirror) took 210.2 s with 1 connection, 53.3 s with 4,
 * 27.4 s with 8 (Auto) and 14.7 s with 16, so the speed-up claimed for a setting is that setting's own measured ratio, rounded down.
 */
object TurboDownloads {
    /** What the selector offers, in order: the stored value and its label. */
    val CHOICES: List<Pair<Int, String>> = listOf(1 to "1\u00D7", 4 to "4\u00D7", 0 to "Auto 8\u00D7", 16 to "16\u00D7")

    /**
     * The measurement behind every claim here: seconds to fetch 100 MiB from a server limited to 500 KB/s per connection, by number of
     * connections. The setup guide draws its chart from this map and nothing else.
     */
    val MEASURED_SECONDS: Map<Int, Double> = linkedMapOf(1 to 210.2, 4 to 53.3, 8 to 27.4, 16 to 14.7)

    data class View(val threads: Int, val mode: String, val connections: Int, val pill: String, val subtitle: String, val speedup: String?)

    fun normalize(threads: Int): Int = if (threads == 0 || threads in ThreadPolicy.choices) threads else 0

    /** Measured speed-up on a capped mirror versus a single connection; null when there is nothing to claim. */
    private fun measured(connections: Int): String? = when (connections) {
        4 -> "Up to 3\u00D7 faster on capped mirrors"
        8 -> "Up to 7\u00D7 faster on capped mirrors"
        16 -> "Up to 14\u00D7 faster on capped mirrors"
        else -> null
    }

    /** The reference download behind every claim: 100 MiB from a mirror capped at 500 KB/s per connection, in seconds, by connections. */
    val MEASURED_SECONDS: Map<Int, Double> = mapOf(1 to 210.2, 4 to 53.3, 8 to 27.4, 16 to 14.7)

    /** One plain sentence for the selected setting, using only the measured figures. Real speed depends on the network and the server. */
    fun measuredLine(threads: Int): String {
        val t = normalize(threads); val n = if (t == 0) ThreadPolicy.AUTO else t
        val one = MEASURED_SECONDS.getValue(1); val own = MEASURED_SECONDS[n] ?: return ""
        fun s(v: Double) = "%.1f s".format(java.util.Locale.US, v)
        return if (n == 1) "Measured: a 100 MiB file from a server capped at 500 KB/s per connection took ${s(one)} with 1 connection."
        else "Measured: a 100 MiB file from a server capped at 500 KB/s per connection took ${s(own)} with $n connections, and ${s(one)} with 1."
    }

    fun view(threads: Int): View {
        val t = normalize(threads); val n = if (t == 0) ThreadPolicy.AUTO else t
        val mode = CHOICES.first { it.first == t }.second
        val pill = when (n) { 1 -> "$mode \u00B7 single stream"; else -> "$mode \u00B7 $n connections" }
        val speed = measured(n)
        val subtitle = if (n == 1) "Single stream \u00B7 Smart pause & resume \u00B7 Raise Connections for multi-thread speed"
        else "Multi-thread segmented engine \u00B7 $speed \u00B7 Smart pause & resume"
        return View(t, mode, n, pill, subtitle, speed)
    }
}
