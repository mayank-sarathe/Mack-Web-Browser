package io.github.mackdex.browser.engine.webview

import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** Every WebView the browser creates goes through here. Nothing else touches security-relevant settings. */
internal object Hardening {
    fun harden(webView: WebView, profile: String) {
        // Profile first: it must be chosen before the WebView loads anything.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            ProfileStore.getInstance().getOrCreateProfile(profile)
            WebViewCompat.setProfile(webView, profile)
        }
        // Do not tell sites which app embeds the WebView (X-Requested-With: <package>).
        // Verified on WebView 159 (Redmi Pad Pro): REQUESTED_WITH_HEADER_ALLOW_LIST is reported unsupported, so the header
        // is still sent there. Where a WebView supports it, this stops the header going to any origin.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            runCatching { WebSettingsCompat.setRequestedWithHeaderOriginAllowList(webView.settings, emptySet()) }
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
