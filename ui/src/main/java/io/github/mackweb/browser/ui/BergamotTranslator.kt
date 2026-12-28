package io.github.mackweb.browser.ui

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import io.github.mackweb.browser.engine.TranslateModels
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Mozilla's Bergamot translator (WebAssembly, assets/translate) in a WebView of its own that is never shown. That page is given
 * its own files and the downloaded models and nothing else: every request is answered here, so none reaches the network, and it
 * has no JavaScript interface; it is spoken to over a message port. No web page can reach it.
 *
 * The WebView exists while a translation is running and is destroyed with the last one, which frees the models. Everything here
 * runs on the main thread.
 */
internal class BergamotTranslator(context: Context, private val catalogue: TranslateModels.Catalogue, private val store: TranslationModelStore) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    private var web: WebView? = null
    private var port: WebMessagePort? = null
    private val outbox = ArrayList<String>()
    private val loaded = HashSet<String>()
    private val pending = HashMap<Int, (String?) -> Unit>()
    private val runs = HashSet<Run>()
    private var ids = 0
    /** The engine has said nothing for too long while something is waited for. */
    private val silent = Runnable { fail() }

    /** One translation of one page through [plan]; [close] it when the page is done. */
    inner class Run(private val plan: List<TranslateModels.Model>) {
        private var closed = false
        internal var failed = false

        /** [done] gets null when this text could not be translated. It is never called before this returns. */
        fun translate(text: String, done: (String?) -> Unit) {
            if (closed) return
            if (failed) { main.post { if (!closed) done(null) }; return }
            engine()
            for (model in plan) if (loaded.add(model.key)) send(loadMessage(model))
            val id = ++ids
            pending[id] = { if (!closed) done(it) }
            watch()
            send(JSONObject().put("type", "translate").put("id", id).put("keys", JSONArray(plan.map { it.key })).put("text", text))
        }

        fun close() {
            if (closed) return
            closed = true
            runs.remove(this)
            if (runs.isEmpty()) destroy()
        }
    }

    fun open(plan: List<TranslateModels.Model>) = Run(plan).also { runs.add(it) }

    private fun loadMessage(model: TranslateModels.Model): JSONObject {
        val files = JSONObject()
        model.files.forEach { files.put(it.type, "/models/${model.folder}/${it.name}") }
        return JSONObject().put("type", "load").put("key", model.key).put("from", model.from).put("to", model.to).put("files", files)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun engine() {
        if (web != null) return
        val loader = WebViewAssetLoader.Builder().addPathHandler("/") { path -> serve("${TranslateModels.ORIGIN}/$path") }.build()
        web = WebView(app).apply {
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setGeolocationEnabled(false)
            settings.safeBrowsingEnabled = false // nothing it loads comes from the network
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
                    loader.shouldInterceptRequest(request.url) ?: refused()

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

                override fun onPageFinished(view: WebView, url: String) { if (view === web && port == null) connect(view) }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    if (view === web) fail()
                    return true
                }
            }
            loadUrl("${TranslateModels.ORIGIN}/translate/translator.html")
        }
        watch()
    }

    private fun refused() = WebResourceResponse("text/plain", null, 404, "Not found", emptyMap(), "".byteInputStream())

    /** Called by the WebView on a thread of its own. */
    private fun serve(url: String): WebResourceResponse = when (val served = TranslateModels.served(url, catalogue)) {
        is TranslateModels.Served.Asset -> {
            val type = when (served.name.substringAfterLast('.')) { "html" -> "text/html"; "js" -> "text/javascript"; else -> "application/wasm" }
            WebResourceResponse(type, "utf-8", app.assets.open("translate/${served.name}"))
        }
        is TranslateModels.Served.Downloaded -> store.file(served.folder, served.name).takeIf { it.isFile }
            ?.let { WebResourceResponse("application/octet-stream", null, it.inputStream()) } ?: refused()
        null -> refused()
    }

    private fun connect(view: WebView) {
        val (ours, theirs) = view.createWebMessageChannel()
        ours.setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
            override fun onMessage(from: WebMessagePort, message: WebMessage) { if (from === port) received(message.data) }
        })
        port = ours
        view.postWebMessage(WebMessage("port", arrayOf(theirs)), Uri.parse(TranslateModels.ORIGIN))
        outbox.forEach { ours.postMessage(WebMessage(it)) }
        outbox.clear()
    }

    private fun send(message: JSONObject) {
        val text = message.toString()
        port?.postMessage(WebMessage(text)) ?: run { outbox.add(text) }
    }

    private fun received(data: String?) {
        val message = try { JSONObject(data ?: return) } catch (_: JSONException) { return }
        when (message.optString("type")) {
            "result" -> {
                val done = pending.remove(message.optInt("id"))
                watch()
                done?.invoke(if (message.isNull("text")) null else message.optString("text"))
            }
            "failed" -> fail()
            else -> watch() // "ready", "loaded"
        }
    }

    private fun watch() {
        main.removeCallbacks(silent)
        if (pending.isNotEmpty()) main.postDelayed(silent, SILENCE_MS)
    }

    /** The engine cannot go on: every page being translated gets nulls from here. A new translation starts a new engine. */
    private fun fail() {
        runs.forEach { it.failed = true }
        val waiting = pending.values.toList()
        destroy()
        waiting.forEach { done -> main.post { done(null) } }
    }

    private fun destroy() {
        main.removeCallbacks(silent)
        pending.clear()
        outbox.clear()
        loaded.clear()
        port?.close()
        port = null
        val view = web ?: return
        web = null
        main.post { view.destroy() } // not from inside one of its own callbacks
    }

    private companion object {
        const val SILENCE_MS = 90_000L
    }
}
