package io.github.mackweb.browser.engine.webview

import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** Every WebView the browser creates goes through here. Nothing else touches security-relevant settings. */
internal object Hardening {
    private val profiled = java.util.Collections.synchronizedMap(java.util.WeakHashMap<WebView, String>())

    /** The profile a WebView was bound to by [harden], or null. */
    fun profileOf(webView: WebView): String? = profiled[webView]

    fun harden(webView: WebView, profile: String) {
        // Profile first: it must be chosen before the WebView loads anything. A pre-built warm view already has it; never set it twice.
        if (profiled[webView] != profile && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            ProfileStore.getInstance().getOrCreateProfile(profile)
            WebViewCompat.setProfile(webView, profile)
            profiled[webView] = profile
        }
        // Do not tell sites which app embeds the WebView (X-Requested-With: <package>).
        // Verified on WebView 159 (Redmi Pad Pro): REQUESTED_WITH_HEADER_ALLOW_LIST is reported unsupported, so the header
        // is still sent there. Where a WebView supports it, this stops the header going to any origin.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            runCatching { WebSettingsCompat.setRequestedWithHeaderOriginAllowList(webView.settings, emptySet()) }
        }
        // Passkeys: where the WebView can hand WebAuthn to Android's Credential Manager, say that this app is a browser.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)) {
            runCatching { WebSettingsCompat.setWebAuthenticationSupport(webView.settings, WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_BROWSER) }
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

    /** Always sets an explicit, clean UA: the WebView default (`; wv)`, `Version/4.0`) is never left in place. Client hints match it. */
    fun applyDesktopMode(webView: WebView, enabled: Boolean, desktopUa: String, mobileUa: String) {
        val s = webView.settings
        s.userAgentString = if (enabled) desktopUa else mobileUa
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            runCatching {
                val major = Regex("Chrome/(\\d+)").find(if (enabled) desktopUa else mobileUa)?.groupValues?.get(1) ?: "120"
                fun brand(name: String, v: String) = UserAgentMetadata.BrandVersion.Builder().setBrand(name).setMajorVersion(v).setFullVersion("$v.0.0.0").build()
                val meta = UserAgentMetadata.Builder()
                    .setBrandVersionList(listOf(brand("Chromium", major), brand("Google Chrome", major), brand("Not.A/Brand", "99")))
                    .setMobile(!enabled).setPlatform(if (enabled) "Linux" else "Android")
                    .build()
                WebSettingsCompat.setUserAgentMetadata(s, meta)
            }
        }
    }

    fun desktopUserAgent(defaultUa: String) = io.github.mackweb.browser.engine.UserAgents.desktop(defaultUa)
    fun mobileUserAgent(defaultUa: String) = io.github.mackweb.browser.engine.UserAgents.mobile(defaultUa)

    /** The measured passkey support, for Settings: the feature flag, the mode read back from a live WebView, and the WebView version. */
    fun webAuthenticationStatus(context: android.content.Context): String {
        val ver = WebViewCompat.getCurrentWebViewPackage(context)?.versionName ?: "unknown version"
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)) return "Not available: WebView $ver does not offer WEB_AUTHENTICATION"
        return try {
            val probe = WebView(context)
            val mode = WebSettingsCompat.getWebAuthenticationSupport(probe.settings)
            WebSettingsCompat.setWebAuthenticationSupport(probe.settings, WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_BROWSER)
            val after = WebSettingsCompat.getWebAuthenticationSupport(probe.settings)
            probe.destroy()
            val name = { m: Int -> when (m) { WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_NONE -> "NONE"; WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_APP -> "FOR_APP"; WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_BROWSER -> "FOR_BROWSER"; else -> "mode $m" } }
            "Supported on WebView $ver: default ${name(mode)}, this browser sets ${name(after)}"
        } catch (e: Exception) { "WEB_AUTHENTICATION reported but could not be enabled on WebView $ver" }
    }
}
