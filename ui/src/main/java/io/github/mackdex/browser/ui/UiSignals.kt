package io.github.mackdex.browser.ui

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
    var refreshToolbar: (force: Boolean) -> Unit = {}
    var renderPanel: () -> Unit = {}
    var applyLayout: () -> Unit = {}
    var applyPagesFrame: () -> Unit = {}
    var layoutPanes: () -> Unit = {}

    fun refreshToolbar() = refreshToolbar(false)
    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
}
