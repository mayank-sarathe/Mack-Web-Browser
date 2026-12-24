package io.github.mackweb.browser.engine

/**
 * Brand identity for the built-in search engines and meeting services. The artwork itself is the vendors' own app icons, bundled as PNG
 * resources in the UI module (see NOTICE); this file only says which id belongs to which name or host. The support heart is the one
 * mark drawn in-house, as 24 x 24 path data.
 */
data class MarkPath(val d: String, val fill: Int)
data class BrandMark(val id: String, val bg: Int, val paths: List<MarkPath>)

object BrandMarks {
    private fun p(d: String, c: Number) = MarkPath(d, c.toInt())

    val ENGINE_IDS: Set<String> = setOf("google", "bing", "ddg", "brave", "startpage", "ecosia")
    val MEETING_IDS: Set<String> = setOf("meet", "teams", "zoom", "discord", "zoho", "webex", "jitsi")

    /** The filled support heart: used alone on the white badge. */
    val HEART = BrandMark("heart", 0, listOf(p("M12 21.400l-1.500-1.300C5.400 15.500 2 12.400 2 8.600 2 5.500 4.400 3.100 7.500 3.100c1.700 0 3.400.8 4.500 2.100 1.100-1.300 2.800-2.100 4.500-2.100 3.100 0 5.500 2.400 5.500 5.500 0 3.800-3.400 6.900-8.500 11.500z", 0xFFE53935)))

    /** Id of a built-in meeting service by its name or host, else null. */
    fun meetingFor(hostOrName: String): String? {
        val s = hostOrName.lowercase()
        return when {
            "meet.google" in s || s == "google meet" -> "meet"
            "teams" in s -> "teams"
            "zoom" in s -> "zoom"
            "discord" in s -> "discord"
            "zoho" in s -> "zoho"
            "webex" in s -> "webex"
            "jit.si" in s || "jitsi" in s -> "jitsi"
            else -> null
        }
    }
}
