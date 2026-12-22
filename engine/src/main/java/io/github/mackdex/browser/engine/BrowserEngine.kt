package io.github.mackdex.browser.engine

import android.os.Bundle
import android.view.View

/** The seam between browser chrome and the rendering engine. WebView today; GeckoView could slot in later. */
interface BrowserEngine {
    val name: String
    fun createTab(request: TabRequest, listener: TabListener): EngineTab

    /** Cookies, site storage, cache and form data of every profile. History and bookmarks are the UI's business. */
    fun clearBrowsingData()

    /** Cookie header to send with a download for [url], or null. */
    fun cookiesFor(url: String): String?
}

object Profiles {
    const val DEFAULT = "default"
}

data class TabRequest(
    val profile: String = Profiles.DEFAULT,
    val desktopMode: Boolean = true,
    val zoomPercent: Int = 100,
)

/**
 * A named channel between page JavaScript and native code (`addWebMessageListener`, never `addJavascriptInterface`).
 * Only pages whose origin matches [allowedOrigins] get the object, and [acceptOrigin] is checked again in native code.
 */
data class PageBridge(
    val name: String,
    val allowedOrigins: Set<String>,
    val documentStartScript: String? = null,
    val acceptOrigin: (String) -> Boolean = { true },
)

enum class MediaKind { CAMERA, MICROPHONE }

enum class LoadError { NETWORK, TLS, CRASHED }

interface TabListener {
    fun onUrlChanged(tab: EngineTab, url: String)
    fun onTitleChanged(tab: EngineTab, title: String)
    fun onProgressChanged(tab: EngineTab, progress: Int)
    fun onNavigationStateChanged(tab: EngineTab)
    fun onLoadError(tab: EngineTab, failingUrl: String?, error: LoadError)

    /** A page asked for a new window (user gesture only). Return the tab that should host it, or null to refuse. */
    fun onCreateTab(opener: EngineTab): EngineTab?
    fun onCloseRequested(tab: EngineTab)

    /** A new page load began in the main frame (not fired for same-document navigation such as pushState). */
    fun onPageStarted(tab: EngineTab, url: String) {}

    /** A plain-http navigation was rewritten to https. */
    fun onHttpsUpgrade(tab: EngineTab, from: String, to: String) {}

    /** A message from a [PageBridge]. Main frame only, origin already checked. */
    fun onPageMessage(tab: EngineTab, bridge: String, origin: String, message: String) {}

    /** [activeIndex] is 1-based, 0 when nothing matched. */
    fun onFindResult(tab: EngineTab, activeIndex: Int, total: Int) {}

    /** A page wants camera and/or microphone. Call [decision] exactly once with the kinds to allow (empty = deny). */
    fun onMediaPermissionRequest(tab: EngineTab, origin: String, kinds: Set<MediaKind>, decision: (Set<MediaKind>) -> Unit) = decision(emptySet())

    fun onDownloadRequested(tab: EngineTab, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?, contentLength: Long) {}
}

interface EngineTab {
    val id: Int
    val view: View
    val url: String
    val title: String
    val progress: Int
    val canGoBack: Boolean
    val canGoForward: Boolean
    val desktopMode: Boolean
    val isErrorPage: Boolean

    fun loadUrl(url: String)

    /** The built-in new-tab page. Reported as about:blank with the title "Meetings home". */
    fun loadHomePage(html: String)
    fun goBack()
    fun goForward()
    fun reload()
    fun stop()
    fun setDesktopMode(enabled: Boolean)
    fun setZoomPercent(percent: Int)

    fun find(query: String)
    fun findNext(forward: Boolean)
    fun clearFind()

    fun postToPage(bridge: String, text: String)
    fun postToPage(bridge: String, bytes: ByteArray)

    fun saveState(): Bundle?
    fun restoreState(state: Bundle)
    fun onPause()
    fun onResume()
    fun destroy()
}

/** Hook for the shields: asked for every sub-resource and navigation request, on a background thread. */
fun interface RequestFilter {
    fun shouldBlock(url: String, sourceUrl: String?, isMainFrame: Boolean): Boolean

    companion object {
        val ALLOW_ALL = RequestFilter { _, _, _ -> false }
    }
}
