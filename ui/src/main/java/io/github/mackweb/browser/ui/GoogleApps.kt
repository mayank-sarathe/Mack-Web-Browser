package io.github.mackweb.browser.ui

/**
 * The Apps panel of the Classic Start Page: the same Google apps, links, drawings and colours as the Material You page's Apps panel.
 * There is one list, the one bundled with the Material You page (`assets/material-you/index.html`, coloured by `my-mackdex.css`); this
 * reads it and writes the Classic page's own markup from it, so the two pages can never show different apps. Pure text work, no Android.
 *
 * Nothing is copied through as it stands: an app is kept only when its link is https and its drawing is made of plain SVG shapes with
 * plain attributes ([safeIcon]); the name is written as text.
 */
object GoogleApps {
    /** [icon] is the rebuilt inline drawing, or "" when the app has a bundled product icon, whose asset path (under `material-you/`) is [image]. */
    data class App(val name: String, val url: String, val color: String, val icon: String, val image: String = "")

    const val INDEX = "material-you/index.html"
    const val STYLE = "material-you/my-mackdex.css"
    /** A product icon bundled beside the menu: only this folder, only a plain file name, so nothing remote can ever be drawn. */
    private val IMG = Regex("""<img src="(images/gapps/[a-z0-9_]+\.webp)" """)
    private const val DEFAULT_COLOR = "#4285F4"

    private val ITEM = Regex("""<a href="([^"]+)" class="icon-item">(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
    private val LABEL = Regex("""<div class="label([^"]*)"[^>]*>(.*?)</div>""", RegexOption.DOT_MATCHES_ALL)
    private val SVG = Regex("""<svg\b([^>]*)>(.*?)</svg>""", RegexOption.DOT_MATCHES_ALL)
    private val TAG = Regex("""<(/?)([A-Za-z][A-Za-z0-9]*)\b([^>]*?)(/?)>""", RegexOption.DOT_MATCHES_ALL)
    private val ATTR = Regex("""([A-Za-z][\w:-]*)\s*=\s*"([^"]*)"""")
    private val URL = Regex("""https://[a-z0-9.-]+\.[a-z]{2,}(/[A-Za-z0-9._~/-]*)?""")
    private val COLOR = Regex("""\.icon-item(?:\[href([*$])="([^"]+)"\])?\s+\.menuicon\s*\{\s*color:\s*(#[0-9A-Fa-f]{3,8})\s*;?\s*\}""")
    private val SHAPES = setOf("path", "g", "circle", "defs", "mask")
    private val PLAIN = setOf("d", "fill", "opacity", "cx", "cy", "r", "stroke", "stroke-width", "stroke-linecap", "stroke-linejoin", "fill-rule", "clip-rule", "transform", "mask", "id")
    private val VALUE = Regex("""[#\w .,()\-]*""")
    private val VIEWBOX = Regex("""-?[\d.]+( -?[\d.]+){3}""")

    /** The drawing rebuilt from its plain shapes, or null when it holds anything else (a script, a link, an event handler, a style). */
    fun safeIcon(svgAttrs: String, inner: String): String? {
        val box = ATTR.findAll(svgAttrs).firstOrNull { it.groupValues[1] == "viewBox" }?.groupValues?.get(2)?.takeIf { VIEWBOX.matches(it) } ?: return null
        val out = StringBuilder("<svg viewBox=\"$box\" aria-hidden=\"true\">")
        var rest = inner
        for (t in TAG.findAll(inner)) {
            val name = t.groupValues[2]
            if (name !in SHAPES) return null
            rest = rest.replace(t.value, "")
            if (t.groupValues[1] == "/") { out.append("</$name>"); continue }
            out.append('<').append(name)
            var attrs = t.groupValues[3]
            for (a in ATTR.findAll(t.groupValues[3])) {
                val (k, v) = a.destructured
                if (k !in PLAIN || !VALUE.matches(v) || (v.contains("url(") && !Regex("""url\(#\w+\)""").matches(v))) return null
                out.append(' ').append(k).append("=\"").append(v).append('"'); attrs = attrs.replace(a.value, "")
            }
            if (attrs.isNotBlank()) return null
            out.append(if (t.groupValues[4] == "/") "/>" else ">")
        }
        return if (rest.isBlank()) out.append("</svg>").toString() else null   // anything between the shapes that is not a shape: refuse
    }

    /** The apps of the Material You page's menu ([indexHtml]), each with the colour its style sheet ([css]) gives it. */
    fun parse(indexHtml: String, css: String): List<App> {
        val at = indexHtml.indexOf("id=\"iconContainer\""); if (at < 0) return emptyList()
        val rules = COLOR.findAll(css).map { Triple(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }.toList()
        // every app starts with the colour of the rule that names no link; a rule that names one outweighs it, and of those the later wins
        fun colorOf(url: String): String {
            var c = rules.lastOrNull { it.first.isEmpty() }?.third ?: DEFAULT_COLOR
            for ((op, v, col) in rules) if ((op == "*" && url.contains(v)) || (op == "$" && url.endsWith(v))) c = col
            return c
        }
        return ITEM.findAll(indexHtml, at).mapNotNull { m ->
            val url = m.groupValues[1].takeIf { URL.matches(it) } ?: return@mapNotNull null
            val labels = LABEL.findAll(m.groupValues[2]).map { it.groupValues[1].trim() to it.groupValues[2] }.toList()
            // the menu keeps a cut-off short name ("My Ad Ce...") beside the full one for the long names: the full one is used
            val name = (labels.firstOrNull { it.first.contains("full") } ?: labels.firstOrNull())?.second
                ?.replace(Regex("<br\\s*/?>"), " ")?.replace(Regex("<[^>]*>"), "")?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() && it.length <= 40 } ?: return@mapNotNull null
            val image = IMG.find(m.groupValues[2])
            if (image != null) return@mapNotNull App(name, url, colorOf(url), "", image.groupValues[1])
            val svg = SVG.find(m.groupValues[2]) ?: return@mapNotNull null
            App(name, url, colorOf(url), safeIcon(svg.groupValues[1], svg.groupValues[2]) ?: return@mapNotNull null)
        }.toList()
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /**
     * The Classic page's markup for [apps]: `{{apps}}` in home.html. Plain links, as in the Material You panel. [imageData] turns a bundled
     * icon's path into a `data:` URL, so the page asks the network for nothing; an icon that cannot be read leaves the app's first letter.
     */
    fun html(apps: List<App>, imageData: (String) -> String? = { null }): String = apps.joinToString("") { a ->
        val art = if (a.image.isEmpty()) a.icon else imageData(a.image)?.let { "<img alt=\"\" src=\"$it\">" } ?: "<b>${esc(a.name.take(1))}</b>"
        "<a class=\"ap\" href=\"${esc(a.url)}\" style=\"--c:${a.color}\"><span class=\"ai\">$art</span><span class=\"an\">${esc(a.name)}</span></a>"
    }
}
