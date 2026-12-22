package io.github.mackdex.browser.engine

import android.os.Bundle
import android.view.View

/** The seam between browser chrome and the rendering engine. WebView today; GeckoView could slot in later. */
interface BrowserEngine {
    val name: String
    fun createTab(request: TabRequest, listener: TabListener): EngineTab
}

object Profiles {
    const val DEFAULT = "default"
}

data class TabRequest(
    val profile: String = Profiles.DEFAULT,
    val desktopMode: Boolean = true,
)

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

    /** A plain-http navigation was rewritten to https. */
    fun onHttpsUpgrade(tab: EngineTab, from: String, to: String) {}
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

    fun loadUrl(url: String)
    fun goBack()
    fun goForward()
    fun reload()
    fun stop()
    fun setDesktopMode(enabled: Boolean)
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
