package io.github.mackdex.browser.userscripts

/** A userscript: [matches] are URL patterns ("@match"), [source] is the script body injected at document start. */
data class Userscript(val name: String, val matches: List<String>, val source: String)

/** Skeleton: storage and document-start injection arrive with the userscript engine. */
interface UserscriptRegistry {
    fun scriptsFor(url: String): List<Userscript>
}

class EmptyUserscriptRegistry : UserscriptRegistry {
    override fun scriptsFor(url: String): List<Userscript> = emptyList()
}
