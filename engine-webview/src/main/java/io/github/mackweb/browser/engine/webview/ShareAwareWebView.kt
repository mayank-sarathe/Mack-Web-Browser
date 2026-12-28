package io.github.mackweb.browser.engine.webview

import android.content.Context
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.webkit.WebView

/** A WebView that can go on behaving as visible while its page shares the screen, so frames keep flowing behind other apps. */
class ShareAwareWebView(context: Context) : WebView(context) {
    var keepVisible = false
        set(value) {
            field = value
            if (!value) { super.onWindowVisibilityChanged(windowVisibility); super.onWindowFocusChanged(hasWindowFocus()) }
        }

    /** A private or Guest tab: its fields ask the keyboard not to learn what is typed. The keyboard may ignore that. */
    var noLearning = false

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val connection = super.onCreateInputConnection(outAttrs)
        if (noLearning) outAttrs.imeOptions = outAttrs.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        return connection
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus || keepVisible) // nor should the page see a blur when another app comes forward
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(if (keepVisible) View.VISIBLE else visibility)
    }
}
