package io.github.mackweb.browser

import android.app.Application
import io.github.mackweb.browser.engine.webview.ProxyApplier
import io.github.mackweb.browser.ui.CrashReports
import io.github.mackweb.browser.ui.ProxyStore

/** Only what must be in place before any screen or service: the crash log and the proxy. */
class MackApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // The isolated process (PDF drawing) has no access to the app's files, so it records nothing.
        if (!android.os.Process.isIsolated()) CrashReports.install(this, BuildConfig.VERSION_NAME)
        if (!android.os.Process.isIsolated()) restoreProxy()
    }

    /** Before the first load and before any background job connects. Without a proxy the WebView is not touched here. */
    private fun restoreProxy() {
        val (on, proxy) = ProxyStore.start(this)
        if (on) ProxyApplier.apply(on, proxy)
    }
}
