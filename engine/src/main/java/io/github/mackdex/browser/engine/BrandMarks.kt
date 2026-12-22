package io.github.mackdex.browser.engine

/**
 * Simplified brand marks drawn in-house as 24 x 24 path data (no downloaded image files, no external assets), shared by the native UI
 * (through `PathParser`) and the start page (as inline SVG). [bg] is the tile colour behind the glyph (0 = none).
 * They are recognisable approximations of each brand's mark, not the official artwork.
 */
data class MarkPath(val d: String, val fill: Int)
data class BrandMark(val id: String, val bg: Int, val paths: List<MarkPath>) {
    fun svg(): String = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\">" +
        (if (bg != 0) "<rect width=\"24\" height=\"24\" rx=\"6\" fill=\"${hex(bg)}\"/>" else "") +
        paths.joinToString("") { "<path fill-rule=\"evenodd\" d=\"${it.d}\" fill=\"${hex(it.fill)}\"/>" } + "</svg>"

    private fun hex(c: Int) = String.format("#%06x", c and 0xFFFFFF)
}

object BrandMarks {
    private const val WHITE = 0xFFFFFFFF.toInt()
    private fun p(d: String, c: Number) = MarkPath(d, c.toInt())
    private val CAM_BODY = "M5 8.500h9v7H5z"
    private val CAM_LENS = "M14.800 11l4.200-2.600v7.200L14.800 13z"

    val ENGINES: Map<String, BrandMark> = listOf(
        BrandMark("google", WHITE, listOf(
            p("M21.600 12.200c0-.7-.1-1.400-.2-2H12v3.800h5.400a4.600 4.600 0 0 1-2 3v2.500h3.200c1.900-1.700 3-4.300 3-7.300z", 0xFF4285F4),
            p("M12 22c2.700 0 5-.9 6.600-2.400l-3.200-2.500c-.9.600-2 1-3.400 1-2.600 0-4.800-1.800-5.600-4.100H3.100v2.600A10 10 0 0 0 12 22z", 0xFF34A853),
            p("M6.400 13.900a6 6 0 0 1 0-3.800V7.500H3.100a10 10 0 0 0 0 9z", 0xFFFBBC05),
            p("M12 6c1.500 0 2.800.5 3.900 1.500l2.900-2.900A10 10 0 0 0 3.100 7.500l3.300 2.600C7.200 7.800 9.400 6 12 6z", 0xFFEA4335))),
        BrandMark("bing", WHITE, listOf(
            p("M7.500 3.500l3.100 1.100v11.200l4.600-2.700-2.200-1-1.400-3.600 7.400 2.600v3.800L10.600 20.500l-3.100-1.800z", 0xFF008373))),
        BrandMark("ddg", 0, listOf(
            p("M12 1a11 11 0 1 0 0 22 11 11 0 0 0 0-22z", 0xFFDE5833),
            p("M12 4.600c-2.900 0-5 2.100-5 4.900 0 1.700.7 3.100 1.900 4.100L8.300 19h7.400l-.6-5.400c1.200-1 1.900-2.400 1.900-4.100 0-2.800-2.100-4.900-5-4.900z", WHITE),
            p("M10.100 8.700a1 1 0 1 0 0 2 1 1 0 0 0 0-2zM13.900 8.700a1 1 0 1 0 0 2 1 1 0 0 0 0-2z", 0xFF2D4F8E),
            p("M11 11.600h2l-1 1.500z", 0xFFFDD20A))),
        BrandMark("brave", 0, listOf(
            p("M12 1.800l4-.9 3.300 3.700-1 2.500 1.500 1.900-1.200 7.400c-.2 1.400-1 2.500-2.200 3.300L12 22l-4.400-3.300c-1.200-.8-2-1.900-2.200-3.300L4.200 8l1.500-1.900-1-2.500L8 .9z", 0xFFFB542B),
            p("M8.300 9.200l3.700 1.600 3.700-1.600-.5 1.800-1.800 1.300.4 1.500L12 15.600l-1.800-1.800.4-1.500L8.800 11z", WHITE))),
        BrandMark("startpage", 0xFF5C6BC0.toInt(), listOf(
            p("M8 5.200l1.800-1.800L18.600 12l-8.800 8.600L8 18.800 14.800 12z", WHITE))),
        BrandMark("ecosia", 0, listOf(
            p("M12 1a11 11 0 1 0 0 22 11 11 0 0 0 0-22z", 0xFF2E8B57),
            p("M12 5c-3 1.500-4.600 4-4.100 6.600.3 1.600 1.600 2.700 3.200 3V19h1.800v-4.400c1.600-.3 2.900-1.400 3.200-3C16.600 9 15 6.500 12 5z", WHITE))),
    ).associateBy { it.id }

    val MEETINGS: Map<String, BrandMark> = listOf(
        BrandMark("meet", WHITE, listOf(p(CAM_BODY, 0xFF00832D), p(CAM_LENS, 0xFF00AC47), p("M5 8.500h2.600V5.800z", 0xFFEA4335), p("M5 15.500h2.600v2.700z", 0xFF0066DA), p("M14 8.500l-2.600-2.700H7.600v2.700z", 0xFFFFBA00))),
        BrandMark("teams", 0xFF5059C9.toInt(), listOf(
            p("M6.200 8h8.800v2H12.100v6.200H9.200V10H6.200z", WHITE),
            p("M16.300 9.400a1.600 1.600 0 1 0 0-3.200 1.600 1.600 0 0 0 0 3.200zM15.300 10.400h3.400c.5 0 .9.400.9.900v3.100a2 2 0 0 1-2.600 1.900z", 0xFFB9BDF0))),
        BrandMark("zoom", 0xFF2D8CFF.toInt(), listOf(p("M4.500 8.800a1.600 1.600 0 0 1 1.600-1.600h6.800a1.600 1.600 0 0 1 1.600 1.600v6.400a1.600 1.600 0 0 1-1.600 1.600H6.100a1.600 1.600 0 0 1-1.600-1.600z", WHITE), p("M15.500 10.600l4-2.600v8l-4-2.600z", WHITE))),
        BrandMark("discord", 0xFF5865F2.toInt(), listOf(
            p("M17.300 7.400A13 13 0 0 0 14.100 6.400l-.4.800a12 12 0 0 0-3.400 0l-.4-.8a13 13 0 0 0-3.200 1c-2 3-2.500 6-2.300 8.900a13 13 0 0 0 3.900 2l.8-1.400a8 8 0 0 1-1.300-.6l.3-.2a9.300 9.300 0 0 0 7.800 0l.3.200c-.4.300-.8.400-1.300.6l.8 1.400a13 13 0 0 0 3.900-2c.3-3.400-.5-6.400-2.300-8.900z", WHITE),
            p("M9.600 13.800a1.300 1.500 0 1 1 0-3 1.300 1.500 0 0 1 0 3zM14.400 13.800a1.300 1.500 0 1 1 0-3 1.300 1.500 0 0 1 0 3z", 0xFF5865F2))),
        BrandMark("zoho", WHITE, listOf(
            p("M3.500 6h7.800v1.700L6.700 14.400h4.700V16H3.500v-1.600L8.100 7.700H3.500z", 0xFFE42527),
            p("M12.700 6h2.700v10h-2.700z", 0xFF1F8F3C), p("M16.300 8.800h2.400a1.800 1.800 0 0 1 1.800 1.800v5.400h-2.700v-4.800h-1.500z", 0xFF2B6CB0))),
        BrandMark("webex", WHITE, listOf(
            p("M12 4a8 8 0 1 0 0 16 8 8 0 0 0 0-16zm0 3.600a4.400 4.400 0 1 1 0 8.800 4.400 4.400 0 0 1 0-8.800z", 0xFF00BCEB),
            p("M12 9.800a2.200 2.200 0 1 0 0 4.400 2.200 2.200 0 0 0 0-4.400z", 0xFF07C160))),
        BrandMark("jitsi", 0xFF1D76BA.toInt(), listOf(
            p("M5 6.500h14a1.500 1.500 0 0 1 1.500 1.500v6.800a1.500 1.500 0 0 1-1.500 1.500h-7l-4 3v-3H5a1.500 1.500 0 0 1-1.500-1.500V8A1.500 1.500 0 0 1 5 6.500z", WHITE)))
    ).associateBy { it.id }

    /** The filled support heart: used alone on the white badge. */
    val HEART = BrandMark("heart", 0, listOf(p("M12 21.400l-1.500-1.300C5.400 15.500 2 12.400 2 8.600 2 5.500 4.400 3.100 7.500 3.100c1.700 0 3.400.8 4.500 2.100 1.100-1.300 2.800-2.100 4.500-2.100 3.100 0 5.500 2.400 5.500 5.500 0 3.800-3.400 6.900-8.500 11.500z", 0xFFE53935)))

    /** Tile for a built-in meeting service by its name or host, else null. */
    fun meetingFor(hostOrName: String): BrandMark? {
        val s = hostOrName.lowercase()
        return when {
            "meet.google" in s || s == "google meet" -> MEETINGS["meet"]
            "teams" in s -> MEETINGS["teams"]
            "zoom" in s -> MEETINGS["zoom"]
            "discord" in s -> MEETINGS["discord"]
            "zoho" in s -> MEETINGS["zoho"]
            "webex" in s -> MEETINGS["webex"]
            "jit.si" in s || "jitsi" in s -> MEETINGS["jitsi"]
            else -> null
        }
    }
}
