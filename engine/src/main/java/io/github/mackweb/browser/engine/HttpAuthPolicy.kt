package io.github.mackweb.browser.engine

/**
 * The rules for a site's own sign-in question (HTTP Basic and Digest). Only the page's own host may ask, at most [MAX_ATTEMPTS] names and
 * passwords are tried per page load, and nothing here stores them: the web engine remembers what worked, in memory only.
 * Who may be in front (the current tab, never a locked private one) is the UI's to decide. Pure JVM so the rules are unit-tested.
 */
object HttpAuthPolicy {
    const val MAX_ATTEMPTS = 3
    const val UNENCRYPTED = "This password is sent without encryption."
    const val REFUSED = "That name or password was not accepted."
    private const val REALM_MAX = 120

    class Challenge(val host: String, val realm: String, /** The page was asked for over https. */ val encrypted: Boolean, /** An earlier answer was rejected. */ val retry: Boolean)

    class Login(val name: String, val password: String) { override fun toString() = "Login(hidden)" }

    /** A host as the engine reports it or as it stands in an address, made comparable: lower case, no port, no brackets, no final dot. */
    fun hostKey(host: String): String {
        val h = host.trim().lowercase()
        val bare = when {
            h.startsWith("[") -> h.substring(1).substringBefore(']')
            h.count { it == ':' } == 1 -> h.substringBefore(':')
            else -> h
        }
        return bare.trimEnd('.')
    }

    /** The site's own words, fit to be shown quoted: no control or text-direction characters, not endless. Null when there are none. */
    fun realmText(realm: String): String? {
        val clean = realm.filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }.replace('"', '\'').trim()
        if (clean.isEmpty()) return null
        return "\"" + (if (clean.length > REALM_MAX) clean.take(REALM_MAX) + "…" else clean) + "\""
    }

    fun message(c: Challenge): String = listOfNotNull(
        REFUSED.takeIf { c.retry },
        "This site asks you to sign in." + (realmText(c.realm)?.let { " It calls this area $it." } ?: ""),
        UNENCRYPTED.takeUnless { c.encrypted },
    ).joinToString("\n\n")

    /** One tab's count for the page it is loading. Called from the engine's network and UI threads. */
    class PageLoad {
        private var attempts = 0
        private var declined = false
        private var counted: Login? = null

        /** A new page was asked for in the main frame. */
        @Synchronized fun started() { attempts = 0; declined = false; counted = null }

        /**
         * The question to put to the user, or null when it must be refused unasked: the host is not the one [pageUrl] (the latest
         * main-frame request) is on, so a resource from another site is asking; the user said no; or the attempts are used up.
         */
        @Synchronized fun challenge(pageUrl: String?, host: String, realm: String, retry: Boolean): Challenge? {
            val key = hostKey(host)
            if (key.isEmpty() || key != hostKey(UrlPolicy.hostOf(pageUrl))) return null
            if (declined || attempts >= MAX_ATTEMPTS) return null
            return Challenge(key, realm, UrlPolicy.schemeOf(pageUrl.orEmpty()) == "https", retry)
        }

        /** Records an answer and says whether to send it. One entry that answers several waiting requests counts once. */
        @Synchronized fun answered(login: Login?): Boolean {
            if (login == null) { declined = true; return false }
            declined = false
            if (login !== counted) { counted = login; attempts++ }
            return true
        }
    }
}
