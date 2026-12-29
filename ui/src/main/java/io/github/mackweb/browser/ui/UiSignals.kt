package io.github.mackweb.browser.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/**
 * How collaborators ask the chrome to redraw without holding a reference to it.
 * It is built first and has no dependencies, so every other object can take it in its constructor; the chrome fills in the
 * actions once, in [BrowserComponent.build]. That is what keeps construction order acyclic.
 */
class UiSignals(private val context: Context) {
    val ui = Handler(Looper.getMainLooper())
    var refreshStrip: () -> Unit = {}
    /** One tab's own state changed without the strip changing (it started or finished loading): only the side panel's row for it is redrawn. */
    var tabChanged: (io.github.mackweb.browser.engine.EngineTab) -> Unit = {}
    /** The open tabs, their order or their addresses changed: the session should be saved soon. */
    var sessionChanged: () -> Unit = {}
    var refreshToolbar: (force: Boolean) -> Unit = {}
    var renderPanel: () -> Unit = {}
    var applyLayout: () -> Unit = {}
    var applyPagesFrame: () -> Unit = {}
    var layoutPanes: () -> Unit = {}

    /** Floating message with actions (Open, Share). Filled in by the chrome. */
    var showPill: (text: String, actions: List<Pair<String, () -> Unit>>) -> Unit = { t, _ -> toast(t) }

    /** The same message, kept on screen for [millis]: for a question the user has to notice and read. */
    var showPillFor: (text: String, actions: List<Pair<String, () -> Unit>>, millis: Long) -> Unit = { t, a, _ -> showPill(t, a) }

    /** A page started loading or a screen share was requested: the chrome decides whether to offer the desktop-site switch. */
    var desktopHint: (sharing: Boolean) -> Unit = {}

    fun refreshToolbar() = refreshToolbar(false)
    /** A string in the current language, for a collaborator that has no context of its own. */
    fun words(id: Int, vararg args: Any): String = context.getString(id, *args)
    /** Text the engine made, in the current language. */
    fun said(english: String): String = context.said(english)
    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
}
