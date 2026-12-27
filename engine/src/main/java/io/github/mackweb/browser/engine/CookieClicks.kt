package io.github.mackweb.browser.engine

import java.util.Base64

/**
 * Answering cookie banners by clicking their buttons: the pure policy. uBlock's cookie list names the buttons with its
 * `trusted-click-element` scriptlet, which can press anything on a page, so it is allowed to that list alone (uBlock Origin trusts
 * its own lists only; the EasyList Cookie List is not one). Those rules go into an engine of their own that holds no other rule and
 * no other scriptlet.
 */
object CookieClicks {
    /** The one list whose click rules are compiled. */
    const val TRUSTED_LIST = "ua-cookies"
    const val SCRIPT = "trusted-click-element.js"

    private val rule = Regex("""^[^#\s]+##\+js\(\s*trusted-click-element\s*,.*\)$""")
    private val exception = Regex("""^[^#\s]*#@#\+js\(\s*(trusted-click-element\s*[,)].*)?\)?$""")

    /** A click rule for named sites (never for every site), or an exception that switches one off. */
    fun isClickRule(line: String): Boolean {
        val l = line.trim()
        return (rule.matches(l) && !l.startsWith("*#")) || exception.matches(l)
    }

    /** The resource list of the click engine: [source] alone, asking for permission bit 0. */
    fun resourcesJson(source: String): String = "[{\"name\":\"$SCRIPT\",\"aliases\":[],\"kind\":{\"mime\":\"application/javascript\"}," +
        "\"content\":\"${Base64.getEncoder().encodeToString(source.toByteArray())}\",\"permission\":1}]"
}
