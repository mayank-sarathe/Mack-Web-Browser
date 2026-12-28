package io.github.mackweb.browser.shields

import android.content.Context
import io.github.mackweb.browser.engine.CookieClicks
import io.github.mackweb.browser.engine.FilterHttp
import io.github.mackweb.browser.engine.FilterInput
import io.github.mackweb.browser.engine.FilterList
import io.github.mackweb.browser.engine.FilterLists
import io.github.mackweb.browser.engine.FilterUpdater
import io.github.mackweb.browser.engine.ListTier
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves each [FilterList] to the file the engine should read: the downloaded copy under `filesDir/filter_lists/` when there is one,
 * else the copy bundled in the APK (or nothing, for lists that are only ever downloaded). The returned [FilterInput] name encodes which,
 * so the snapshot key changes whenever a list switches source or content.
 */
class FilterFiles(private val context: Context, val updater: FilterUpdater) {
    class Core(val big: List<FilterInput>, val quick: FilterInput?)
    private val bundledCount = ConcurrentHashMap<String, Int>()

    fun input(l: FilterList): FilterInput? = io.github.mackweb.browser.engine.FilterInputs.choose(updater, l) { context.assets.open("filters/$it") }

    fun coreInputs(): Core {
        val core = FilterLists.ALL.filter { it.tier == ListTier.CORE }
        return Core(core.filter { it.id != FilterLists.QUICK_FIXES }.mapNotNull(::input), FilterLists.byId(FilterLists.QUICK_FIXES)?.let(::input))
    }
    fun enhancedInputs() = FilterLists.ALL.filter { it.tier == ListTier.ENHANCED }.mapNotNull(::input)
    fun maximumInputs() = FilterLists.ALL.filter { it.tier == ListTier.MAXIMUM }.mapNotNull(::input)

    fun cookieInputs() = FilterLists.COOKIES.mapNotNull(::input)

    /** The list whose click rules are trusted, once it has been downloaded. */
    fun clickInputs() = FilterLists.COOKIES.filter { it.id == CookieClicks.TRUSTED_LIST }.mapNotNull(::input)

    /**
     * Appends the rule lines of [inp] to [out] (comments and the `[Adblock]` header dropped, and `trusted-` scriptlet calls from a
     * list that is not uBlock's own, see [allowedRule]); returns how many.
     */
    fun appendRules(inp: FilterInput, out: StringBuilder): Int {
        var n = 0
        inp.open().bufferedReader().use { r -> r.forEachLine { l -> if (l.isNotEmpty() && !l.startsWith("!") && !l.startsWith("[") && allowedRule(inp.name, l)) { out.append(l).append('\n'); n++ } } }
        return n
    }

    private fun countRules(inp: FilterInput): Int = StringBuilder().let { appendRules(inp, it) }

    fun breakdown(maxBuilt: Boolean, cookiesBuilt: Boolean = false): List<AdblockEngine.ListInfo> = (FilterLists.ALL + FilterLists.COOKIES).map { l ->
        val dl = updater.downloaded(l)
        val inp = input(l)
        val rules = when {
            dl != null -> updater.meta(l)?.rules ?: countRules(inp!!)
            inp != null -> bundledCount.getOrPut(l.id) { countRules(inp) }
            else -> null
        }
        val src = when { dl != null -> "downloaded"; inp != null -> "bundled copy"; else -> "not downloaded yet" }
        AdblockEngine.ListInfo(l, src, rules, active = if (l in FilterLists.COOKIES) cookiesBuilt else l.tier != ListTier.MAXIMUM || maxBuilt)
    }

    companion object {
        private val TRUSTED_CALL = Regex("""##\+js\(\s*['"]?trusted-""")

        /**
         * False for a rule that calls a `trusted-` scriptlet from a list other than uBlock's own (`dl/ua-…`, `bundled/ua-…`). Such a
         * scriptlet can forge what a page receives, and uBlock Origin lets only its own lists use one. `trusted-prevent-xhr` is in
         * `resources.json` for two of uBlock's unbreak rules and asks for no permission, so the engine would hand it to any list.
         */
        fun allowedRule(input: String, line: String): Boolean = input.substringAfter('/').startsWith("ua-") || !TRUSTED_CALL.containsMatchIn(line)

        /** 2026-12-22 00:00 UTC: when the bundled copies were taken (see assets/filters). */
        const val BUNDLED_AT = 1797897600000L

        fun of(context: Context): FilterFiles = FilterFiles(context.applicationContext, FilterUpdater(File(context.filesDir, "filter_lists"), HttpsFilterHttp(), System::currentTimeMillis, BUNDLED_AT))
    }
}
