package io.github.mackweb.browser.userscripts

/** The standard `// ==UserScript==` header. Keys Mack does not use yet (`@grant`, `@require` and the rest) are ignored. */
data class UserscriptMetadata(
    val name: String = "",
    val matches: List<String> = emptyList(),
    val includes: List<String> = emptyList(),
    val excludes: List<String> = emptyList(),
    val excludeMatches: List<String> = emptyList(),
    /** As written, for example `document-start`. Read only: every script still runs after the page has loaded. */
    val runAt: String = "",
) {
    companion object {
        private val OPEN = Regex("^\\s*//\\s*==UserScript==\\s*$")
        private val CLOSE = Regex("^\\s*//\\s*==/UserScript==\\s*$")
        private val LINE = Regex("^\\s*//\\s*@([\\w:-]+)\\s+(.*?)\\s*$")

        /** Empty when [source] has no complete header. */
        fun parse(source: String): UserscriptMetadata {
            val lines = source.removePrefix("\uFEFF").lines()
            val start = lines.indexOfFirst { OPEN.matches(it) }.takeIf { it >= 0 } ?: return UserscriptMetadata()
            val end = (start + 1 until lines.size).firstOrNull { CLOSE.matches(lines[it]) } ?: return UserscriptMetadata()
            val values = LinkedHashMap<String, MutableList<String>>()
            for (i in start + 1 until end) {
                val m = LINE.matchEntire(lines[i]) ?: continue
                if (m.groupValues[2].isNotEmpty()) values.getOrPut(m.groupValues[1]) { ArrayList() } += m.groupValues[2]
            }
            fun all(key: String): List<String> = values[key].orEmpty()
            return UserscriptMetadata(all("name").firstOrNull().orEmpty(), all("match"), all("include"), all("exclude"), all("exclude-match"), all("run-at").firstOrNull().orEmpty())
        }
    }
}
