package io.github.mackweb.browser.userscripts

import java.io.IOException

/** Gets a script and its libraries ready for the review screen. Blocking: call off the main thread. Nothing is saved here. */
class ScriptInstall(private val fetcher: ScriptNet.Fetcher = ScriptNet.Fetcher()) {
    private fun text(url: String): String {
        val r = fetcher.fetch(ScriptNet.Request(url.substringBefore('#')), UserscriptStore.MAX_BYTES) { ScriptNet.hostOf(it) != null }
        if (r.status != 200) throw ScriptNet.Refused("The server answered ${r.status}")
        val s = String(r.bytes, Charsets.UTF_8)
        // The pin is over the text as kept, so a file that is not UTF-8 is refused rather than silently altered.
        if (!s.toByteArray(Charsets.UTF_8).contentEquals(r.bytes)) throw ScriptNet.Refused("The file is not UTF-8 text")
        return s
    }

    /** [draft] with every `@require` of its header downloaded, checked against a written hash and pinned. */
    fun withRequires(draft: Userscript): UserscriptStore.Draft {
        val lines = draft.meta.requires
        if (lines.size > MAX_REQUIRES) return UserscriptStore.Draft(error = "The script needs more than $MAX_REQUIRES libraries.")
        val libs = lines.map { url ->
            if (ScriptNet.hostOf(url) == null) return UserscriptStore.Draft(error = "A library is not on a public https address: ${url.take(120)}")
            val code = try { text(url) } catch (e: IOException) { return UserscriptStore.Draft(error = "A library could not be downloaded: ${url.take(120)}") }
            if (!ScriptRules.hashFits(url, code.toByteArray(Charsets.UTF_8))) return UserscriptStore.Draft(error = "A library does not have the hash the script names: ${url.take(120)}")
            Require(url, ScriptRules.sha256(code.toByteArray(Charsets.UTF_8)), code)
        }
        return UserscriptStore.Draft(draft.copy(requires = libs))
    }

    /** The script at [url], ready for review. */
    fun fromLink(url: String, id: Long): UserscriptStore.Draft {
        val source = try { text(url) } catch (e: IOException) { return UserscriptStore.Draft(error = if (e is ScriptNet.Refused) e.message else "The script could not be downloaded.") }
        if (UserscriptMetadata.parse(source) == UserscriptMetadata()) return UserscriptStore.Draft(error = "That file is not a userscript.")
        val draft = UserscriptStore.draft(id, "", "", source)
        return draft.script?.let { withRequires(it.copy(sourceUrl = url)) } ?: draft
    }

    class Update(val script: Userscript, /** Empty: the update can do nothing the installed one could not. */ val added: List<String>)

    /** The newer version of [old], or null when what is installed is what the server has. Throws [IOException] when it cannot be checked. */
    fun update(old: Userscript): Update? {
        val from = old.meta.downloadUrl.takeIf { ScriptNet.hostOf(it) != null } ?: old.sourceUrl
        if (from.isEmpty()) return null
        val draft = fromLink(from, old.id)
        val next = draft.script ?: throw IOException(draft.error)
        if (next.source == old.source && next.requires.map { it.sha256 } == old.requires.map { it.sha256 }) return null
        // Patterns the user typed by hand stay theirs.
        val typed = old.matches != old.meta.matches || old.includes != old.meta.includes
        val kept = next.copy(enabled = old.enabled, privateTabs = old.privateTabs, sourceUrl = old.sourceUrl,
            matches = if (typed) old.matches else next.matches, includes = if (typed) old.includes else next.includes)
        return Update(kept, ScriptRules.addedPowers(old, kept))
    }

    companion object {
        const val MAX_REQUIRES = 10

        /**
         * [fresh] as an update of an installed script that is the same one (name, namespace and server), else as it is. Anyone may
         * publish on a shared server, so "Run in private tabs" stays on only when the address is the installed script's own.
         */
        fun sameAs(installed: List<Userscript>, fresh: Userscript): Userscript {
            val old = installed.firstOrNull {
                it.meta.name == fresh.meta.name && it.meta.namespace == fresh.meta.namespace &&
                    it.sourceUrl.isNotEmpty() && ScriptNet.hostOf(it.sourceUrl) == ScriptNet.hostOf(fresh.sourceUrl)
            } ?: return fresh
            return fresh.copy(id = old.id, enabled = old.enabled, privateTabs = old.privateTabs && old.sourceUrl == fresh.sourceUrl)
        }
    }
}
