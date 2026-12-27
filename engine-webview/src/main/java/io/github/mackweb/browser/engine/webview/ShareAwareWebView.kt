package io.github.mackweb.browser.engine.webview

import android.content.Context
import android.view.View
import android.webkit.WebView

/** A WebView that can go on behaving as visible while its page shares the screen, so frames keep flowing behind other apps. */
class ShareAwareWebView(context: Context) : WebView(context) {
    var keepVisible = false
        set(value) {
            field = value
            if (!value) { super.onWindowVisibilityChanged(windowVisibility); super.onWindowFocusChanged(hasWindowFocus()) }
        }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus || keepVisible) // nor should the page see a blur when another app comes forward
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(if (keepVisible) View.VISIBLE else visibility)
    }
}
