package io.github.mackweb.browser.userscripts

import io.github.mackweb.browser.engine.PageScripts
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Runs the stored scripts in the engine's tabs and answers their `GM_*` calls. Every call is checked again here: the token says which
 * script asks, and that script must still be on, allowed in this kind of tab, and approved for what it asks.
 */
class ScriptHost(
    private val data: ScriptData,
    private val fetcher: ScriptNet.Fetcher = ScriptNet.Fetcher(),
    private val pool: Executor = Executors.newCachedThreadPool { r -> Thread(r, "mack-userscript").apply { isDaemon = true } },
    private val clock: () -> Long = System::currentTimeMillis,
) : PageScripts {
    override fun forTab(privateTab: Boolean, actions: PageScripts.Actions): PageScripts.Tab = Tab(privateTab, actions)

    private inner class Tab(private val privateTab: Boolean, private val actions: PageScripts.Actions) : PageScripts.Tab {
        private inner class Job { val cancel = ScriptNet.Cancel(); @Volatile var answer: String? = null }

        /** token -> the script and the code it was built from: a changed script's old pages lose their powers. */
        private val tokens = HashMap<String, Pair<Long, Int>>()
        /** What a private tab's scripts store: memory only, gone with the tab. */
        private val privateValues = HashMap<Pair<Long, String>, String>()
        private val jobs = LinkedHashMap<String, Job>()
        private val started = ArrayDeque<Long>()
        private val opened = ArrayDeque<Long>()
        private var nextJob = 0
        private val random = SecureRandom()

        private fun code(s: Userscript) = (listOf(s.source) + s.requires.map { it.sha256 } + s.grants + s.connects).hashCode()

        @Synchronized override fun sources(bridge: String): List<String> = data.all().filter { it.enabled && (!privateTab || it.privateTabs) }.map { s ->
            val key = s.id to code(s)
            val token = tokens.entries.firstOrNull { it.value == key }?.key
                ?: ByteArray(24).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }.also { tokens[it] = key }
            GmWrapper.build(s, bridge, token)
        }

        @Synchronized override fun call(token: String, op: String, a: String, b: String): String {
            val (id, built) = tokens[token] ?: return ""
            val s = data.all().firstOrNull { it.id == id } ?: return ""
            if (!s.enabled || (privateTab && !s.privateTabs) || code(s) != built) return ""
            fun granted(name: String) = name in s.grants
            return when (op) {
                "runs" -> if (s.runsOn(a, privateTab)) "1" else ""
                "get" -> if (granted("GM_getValue")) value(id, a).orEmpty() else ""
                "set" -> { if (granted("GM_setValue")) setValue(id, a, b); "" }
                "delete" -> { if (granted("GM_deleteValue") || granted("GM_setValue")) setValue(id, a, null); "" }
                "keys" -> if (granted("GM_listValues")) JSONArray(if (privateTab) privateValues.keys.filter { it.first == id }.map { it.second } else data.keys(id)).toString() else ""
                // The clipboard is shared with every app, so nothing from a private tab goes there.
                "clip" -> { if (granted("GM_setClipboard") && !privateTab && a.length <= MAX_CLIP) actions.copy(s.name, a); "" }
                "open" -> { if (granted("GM_openInTab") && webAddress(a) && allow(opened, 3, 10_000)) actions.openTab(a, b == "1"); "" }
                "xhr" -> if (granted(ScriptRules.XHR)) start(s, a) else finished(error("GM_xmlhttpRequest was not granted"))
                "poll" -> { val job = jobs[a] ?: return error("No such request"); job.answer?.also { jobs.remove(a) }.orEmpty() }
                "abort" -> { jobs.remove(a)?.cancel?.cancel(); "" }
                else -> ""
            }
        }

        private fun value(id: Long, key: String) = if (privateTab) privateValues[id to key] else data.value(id, key)

        private fun setValue(id: Long, key: String, json: String?) {
            if (json != null && (json.length > UserscriptStore.MAX_VALUE_BYTES || key.length > 1024)) return
            if (!privateTab) { data.setValue(id, key, json); return }
            if (json == null) { privateValues.remove(id to key); return }
            if (privateValues.entries.sumOf { it.value.length } + json.length <= UserscriptStore.MAX_VALUE_BYTES) privateValues[id to key] = json
        }

        private fun webAddress(u: String) = u.length <= 8192 && (u.startsWith("https://", true) || u.startsWith("http://", true))

        /** At most [max] in any [window] milliseconds. */
        private fun allow(times: ArrayDeque<Long>, max: Int, window: Long): Boolean {
            val now = clock()
            while (times.isNotEmpty() && now - times.first() >= window) times.removeFirst()
            if (times.size >= max) return false
            times.addLast(now); return true
        }

        private fun error(message: String) = JSONObject().put("kind", "error").put("readyState", 4).put("status", 0).put("error", message).toString()

        private fun finished(answer: String): String {
            val id = (++nextJob).toString()
            // Answers nobody fetched (the page was left) must not pile up.
            while (jobs.size >= MAX_JOBS) jobs.keys.first().let { jobs.remove(it)?.cancel?.cancel() }
            jobs[id] = Job().also { it.answer = answer }
            return id
        }

        private fun start(s: Userscript, json: String): String {
            val q = try {
                val o = JSONObject(json)
                val headers = LinkedHashMap<String, String>()
                o.optJSONObject("headers")?.let { h -> h.keys().forEach { headers[it] = h.getString(it) } }
                val body = if (o.has("data")) o.getString("data") else null
                if (body != null && body.length > MAX_BODY) return finished(error("The data is too large"))
                val timeout = o.optInt("timeout", 0).let { if (it <= 0) 20_000 else it.coerceAtMost(60_000) }
                ScriptNet.Request(o.getString("url"), o.optString("method", "GET"), headers, body, timeout)
            } catch (_: Exception) { return finished(error("Bad request")) }
            if (!ScriptNet.connectAllowed(q.url, s.connects)) return finished(error("This server is not one the script was approved for"))
            if (jobs.values.count { it.answer == null } >= MAX_RUNNING || !allow(started, MAX_PER_MINUTE, 60_000)) return finished(error("Too many requests"))
            val id = finished("")
            val job = jobs.getValue(id).also { it.answer = null }
            pool.execute {
                job.answer = try {
                    val r = fetcher.fetch(q, MAX_RESPONSE, job.cancel) { ScriptNet.connectAllowed(it, s.connects) }
                    JSONObject().put("kind", "load").put("readyState", 4).put("status", r.status).put("statusText", r.statusText).put("finalUrl", r.finalUrl)
                        .put("responseHeaders", r.headers).put("responseText", String(r.bytes, Charsets.UTF_8)).put("response", JSONObject.NULL).toString()
                } catch (_: java.net.SocketTimeoutException) {
                    JSONObject().put("kind", "timeout").put("readyState", 4).put("status", 0).toString()
                } catch (e: IOException) {
                    error(if (e is ScriptNet.Refused) e.message.orEmpty() else "Network error")
                } catch (_: RuntimeException) {
                    error("Network error")
                }
            }
            return id
        }

        @Synchronized override fun close() {
            jobs.values.forEach { it.cancel.cancel() }
            jobs.clear(); tokens.clear(); privateValues.clear()
        }
    }

    private companion object {
        const val MAX_CLIP = 1024 * 1024
        const val MAX_BODY = 1024 * 1024
        const val MAX_RESPONSE = 2 * 1024 * 1024
        const val MAX_RUNNING = 6
        const val MAX_PER_MINUTE = 60
        const val MAX_JOBS = 32
    }
}
