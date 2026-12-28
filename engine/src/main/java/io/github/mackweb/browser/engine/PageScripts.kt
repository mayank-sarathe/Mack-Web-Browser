package io.github.mackweb.browser.engine

/** Userscripts as an engine runs them: JavaScript for document start, and a call channel back from it. */
interface PageScripts {
    companion object {
        /**
         * The name of the object userscripts call. Every page of a tab with scripts can see it, so it is one fixed name for every
         * install and tab (a name made up per tab would let sites recognise the tab again). Only a script's token opens it.
         */
        const val BRIDGE = "__mdxus"
    }

    /** What a script may ask of the browser itself. Called on any thread; the engine decides whether this tab may, now. */
    interface Actions {
        fun openTab(url: String, active: Boolean)
        fun copy(scriptName: String, text: String)
    }

    /** One tab's scripts. */
    interface Tab {
        /** One piece of document-start JavaScript per script; each looks for the call channel as `window[bridge]`. */
        fun sources(bridge: String): List<String>
        /** A call from a script. [token] is its secret: an unknown one gets "". Called off the main thread. */
        fun call(token: String, op: String, a: String, b: String): String
        fun close()
    }

    fun forTab(privateTab: Boolean, actions: Actions): Tab
}
