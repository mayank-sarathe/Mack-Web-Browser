package io.github.mackweb.browser.ui

import android.os.Handler
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import io.github.mackweb.browser.engine.EngineTab
import java.io.File
import java.io.FileOutputStream

/**
 * Saves a `blob:` URL by asking the page itself to read it (only the page can: the blob lives in its process and origin), a slice at a time.
 * Nothing is exposed to the page: no JavaScript interface exists. The page keeps the blob and a one-chunk buffer under a random key, we poll
 * for each chunk with evaluate(), decode it and append it to [part]. Memory stays at one chunk (1 MiB) however large the file is, up to [MAX_BYTES].
 */
class BlobFetcher(private val tab: EngineTab, private val url: String, private val part: File, private val ui: Handler,
                  private val onProgress: (done: Long, total: Long) -> Unit, private val onDone: (mime: String?) -> Unit, private val onError: (String) -> Unit) {
    private val key = "k" + java.lang.Long.toHexString(java.util.Random().nextLong())
    private var total = 0L; private var done = 0L; private var mime: String? = null
    private var finished = false; private var waited = 0
    private lateinit var out: FileOutputStream

    private fun state() = "(window.__mdxB||{})['$key']"

    /** The file is still being read out of [page], which therefore must not sleep. */
    fun reading(page: EngineTab) = !finished && tab === page

    fun start() {
        part.parentFile?.mkdirs(); part.delete(); out = FileOutputStream(part)
        tab.evaluate("""(function(){var w=window.__mdxB=window.__mdxB||{};var S=w['$key']={r:0};
            fetch(${JSONObject.quote(url)}).then(function(r){if(!r.ok)throw new Error('HTTP '+r.status);return r.blob()})
            .then(function(b){S.b=b;S.size=b.size;S.type=b.type;S.r=1}).catch(function(e){S.e=String(e);S.r=-1});return 1})()""") { poll(0) }
    }

    /** Cancel: the page stops being read and nothing is reported. */
    fun abort() {
        if (finished) return; finished = true; runCatching { out.close() }; part.delete(); cleanup()
    }

    private fun fail(msg: String) {
        if (finished) return; finished = true; runCatching { out.close() }; part.delete(); cleanup(); onError(msg)
    }

    private fun cleanup() { runCatching { tab.evaluate("(function(){delete (window.__mdxB||{})['$key']})()") { } } }

    /** Waits for the page: [want] is 1 while the blob is being fetched, 2 while a chunk is being read. */
    private fun poll(want: Int) {
        if (finished) return
        if (waited++ > 2000) return fail("The page took too long to hand over the file")
        tab.evaluate("(function(){var S=${state()};return S?[S.r,S.size||0,S.type||'',S.e||'']:null})()") { r ->
            val a = try { if (r == null || r == "null") null else JSONArray(r) } catch (_: Exception) { null }
            if (a == null) return@evaluate fail("The page closed the file before it was saved")
            val code = a.optInt(0)
            when {
                code < 0 -> fail(a.optString(3).ifBlank { "The page could not read the file" })
                code == 0 -> ui.postDelayed({ poll(want) }, 25)
                want == 0 && code == 1 -> {
                    total = a.optLong(1); mime = a.optString(2).ifBlank { null }
                    if (total > MAX_BYTES) fail("Files over ${MAX_BYTES / (1024 * 1024)} MB cannot be saved from a page")
                    else { waited = 0; next() }
                }
                want == 2 && code == 2 -> take()
                else -> ui.postDelayed({ poll(want) }, 25)
            }
        }
    }

    private fun next() {
        if (done >= total) { finished = true; runCatching { out.close() }; cleanup(); return onDone(mime) }
        val end = minOf(total, done + CHUNK)
        tab.evaluate("""(function(){var S=${state()};if(!S)return 0;S.r=0;S.d=null;
            S.b.slice($done,$end).arrayBuffer().then(function(buf){var u=new Uint8Array(buf),s='';
            for(var j=0;j<u.length;j+=8192)s+=String.fromCharCode.apply(null,u.subarray(j,j+8192));S.d=btoa(s);S.r=2})
            .catch(function(e){S.e=String(e);S.r=-1});return 1})()""") { poll(2) }
    }

    private fun take() {
        tab.evaluate("(function(){var S=${state()};return S?S.d:null})()") { r ->
            val b64 = try { (JSONTokener(r ?: "null").nextValue() as? String) } catch (_: Exception) { null }
            if (b64 == null) return@evaluate fail("The page returned no data")
            try {
                val bytes = Base64.decode(b64, Base64.DEFAULT); out.write(bytes); done += bytes.size
                if (bytes.isEmpty() && done < total) return@evaluate fail("The page returned an empty slice")
                waited = 0; onProgress(done, total); next()
            } catch (e: Exception) { fail("Could not write the file") }
        }
    }

    companion object { const val CHUNK = 1L shl 20; const val MAX_BYTES = 512L * 1024 * 1024 }
}
