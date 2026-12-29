package io.github.mackweb.browser.engine.webview

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import io.github.mackweb.browser.engine.ProxyGate
import io.github.mackweb.browser.engine.ProxySettings
import java.io.ByteArrayInputStream
import java.util.concurrent.Executor

/** The one [ProxyGate] of the process, on androidx's `ProxyController`. The override covers every profile. */
object ProxyApplier {
    private val now = Executor { it.run() }

    private val platform = object : ProxyGate.Platform {
        override val supported: Boolean get() = try { WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE) } catch (_: Throwable) { false }
        override fun set(proxy: ProxySettings, done: () -> Unit) {
            // No direct fallback in the list: when the proxy cannot be reached the load fails.
            val config = ProxyConfig.Builder().addProxyRule(proxy.rule)
            proxy.bypass.forEach { config.addBypassRule(it) }
            ProxyController.getInstance().setProxyOverride(config.build(), now) { done() }
        }
        override fun direct(done: () -> Unit) = ProxyController.getInstance().setProxyOverride(ProxyConfig.Builder().addDirect().build(), now) { done() }
        override fun clear(done: () -> Unit) = ProxyController.getInstance().clearProxyOverride(now) { done() }
    }

    private val gate = ProxyGate(platform)

    val supported: Boolean get() = platform.supported
    val ready: Boolean get() = gate.ready

    /** Main thread, and at the start before the first load. */
    fun apply(on: Boolean, proxy: ProxySettings?) = gate.apply(on, proxy)

    fun flush(then: () -> Unit) = gate.flush(then)

    /** What to answer instead of letting [request] out, or null to go on. Call it off the main thread only: it may wait. */
    fun refusal(request: WebResourceRequest, context: android.content.Context): WebResourceResponse? {
        if (request.url.scheme?.lowercase() !in setOf("http", "https") || gate.mayConnect()) return null
        val page = if (!request.isForMainFrame) "" else
            "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width'><body style='font-family:sans-serif;padding:24px'>" +
                "<h2>${android.text.TextUtils.htmlEncode(context.getString(R.string.web_proxy_unusable_title))}</h2>" +
                "<p>${android.text.TextUtils.htmlEncode(context.getString(R.string.web_proxy_unusable))}</p>"
        return WebResourceResponse("text/html", "utf-8", 403, "Proxy unavailable", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(page.toByteArray()))
    }
}
