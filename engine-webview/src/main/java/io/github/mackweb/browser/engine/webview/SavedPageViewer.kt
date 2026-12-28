package io.github.mackweb.browser.engine.webview

import android.content.Context
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import io.github.mackweb.browser.engine.ArchiveViewer
import io.github.mackweb.browser.engine.SavedPages
import java.io.ByteArrayInputStream
import java.io.File

/** A WebView for one saved page file, locked down by [Hardening.hardenArchiveViewer]. */
internal class SavedPageViewer(context: Context, private val onLink: (String) -> Unit) : ArchiveViewer {
    private val webView = WebView(context)
    override val view: View get() = webView
    private var archive = ""
    private var destroyed = false

    init {
        Hardening.hardenArchiveViewer(webView)
        webView.settings.textZoom = io.github.mackweb.browser.engine.TextZoom.effective(100, context.resources.configuration.fontScale)
        webView.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        webView.webViewClient = object : WebViewClient() {
            // Nothing navigates inside the viewer. A web link the user taps is handed out to open in a normal tab.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme?.lowercase()
                if (request.isForMainFrame && request.hasGesture() && (scheme == "https" || scheme == "http")) view.post { onLink(request.url.toString()) }
                return true
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                if (SavedPages.viewerMayRead(request.url.toString(), archive)) null
                else WebResourceResponse("text/plain", "utf-8", 204, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))

            // The renderer is shared with the tabs: leaving this unhandled would close the whole app.
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail) = true
        }
    }

    override fun show(path: String) {
        if (destroyed) return
        archive = Uri.fromFile(File(path)).toString()
        webView.loadUrl(archive)
    }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
    }
}
