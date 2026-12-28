package io.github.mackweb.browser.engine

/**
 * What the Home screen search widget and the launcher shortcuts may ask for. The action string is all that is read: no address, text
 * or extra comes with it, so none of these can make Mack load anything. The app also takes them only through an entry that no other
 * app can start.
 */
enum class LaunchAction {
    NEW_TAB, NEW_PRIVATE, SEARCH, VOICE, SCAN;

    /** The Intent action, also written out in the app's `res/xml/shortcuts.xml`. */
    val action: String get() = PREFIX + name

    companion object {
        private const val PREFIX = "io.github.mackweb.browser.action."

        /** Null for anything that is not exactly one of these. */
        fun parse(action: String?): LaunchAction? = entries.firstOrNull { it.action == action }
    }
}
