package io.github.mackdex.browser.engine.webview

import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** Every WebView the browser creates goes through here. Nothing else touches security-relevant settings. */
internal object Hardening {
    /**
     * Origins that may talk to the browser through the message bridge. Only the browser's own pages for now;
     * the screen-share shim will use a listener with its own (user-approved) rules.
     */
    val BRIDGE_ORIGINS = setOf("https://browser.mackdex.invalid")
    const val BRIDGE_NAME = "mackdexBridge"

    fun harden(webView: WebView, profile: String) {
        // Profile first: it must be chosen before the WebView loads anything.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            ProfileStore.getInstance().getOrCreateProfile(profile)
            WebViewCompat.setProfile(webView, profile)
        }
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION") allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION") allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
            setGeolocationEnabled(false)
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
            mediaPlaybackRequiresUserGesture = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        installBridge(webView)
    }

    /** `addWebMessageListener` (not `addJavascriptInterface`), restricted to [BRIDGE_ORIGINS], main frame only. */
    private fun installBridge(webView: WebView) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        WebViewCompat.addWebMessageListener(webView, BRIDGE_NAME, BRIDGE_ORIGINS) { _, message, _, isMainFrame, reply ->
            if (!isMainFrame) return@addWebMessageListener
            if (message.type == WebMessageCompat.TYPE_STRING && message.data == "ping") reply.postMessage("pong")
        }
    }

    fun applyDesktopMode(webView: WebView, enabled: Boolean, desktopUa: String) {
        val s = webView.settings
        s.userAgentString = if (enabled) desktopUa else null
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            runCatching {
                val meta = if (enabled) UserAgentMetadata.Builder().setMobile(false).setPlatform("Linux").build()
                else UserAgentMetadata.Builder().build()
                WebSettingsCompat.setUserAgentMetadata(s, meta)
            }
        }
    }

    /** A desktop Chrome user agent that tracks the installed WebView's major version. */
    fun desktopUserAgent(defaultUa: String): String {
        val major = Regex("Chrome/(\\d+)").find(defaultUa)?.groupValues?.get(1) ?: "120"
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36"
    }
}
