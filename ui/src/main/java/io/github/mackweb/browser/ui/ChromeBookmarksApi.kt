package io.github.mackweb.browser.ui

import org.json.JSONArray
import org.json.JSONObject

/** The part of the bookmark store the Material You page may touch. */
interface BookmarkBackend {
    fun list(): List<BrowserStore.Entry>
    fun has(url: String): Boolean
    fun add(title: String, url: String)
    fun remove(url: String)
    fun rename(url: String, title: String)
}

class StoreBookmarkBackend(private val store: () -> BrowserStore) : BookmarkBackend {
    override fun list() = store().bookmarks()
    override fun has(url: String) = store().isBookmarked(url)
    override fun add(title: String, url: String) { if (!has(url)) store().toggleBookmark(title, url) }
    override fun remove(url: String) = store().removeBookmark(url)
    override fun rename(url: String, title: String) = store().renameBookmark(url, title)
}

/**
 * The `chrome.bookmarks` calls the Material You page makes, answered from the active profile's real bookmarks. MackDex keeps one flat list,
 * so the tree is a root with one "Bookmarks" folder; folder calls (`removeTree`, folder `create`, `move`) answer with an error the page already handles.
 * A bookmark's id is `b:` plus its address.
 */
class ChromeBookmarksApi(private val backend: BookmarkBackend) {
    class Failure(message: String) : Exception(message)

    private fun node(e: BrowserStore.Entry) = JSONObject().put("id", ID + e.url).put("parentId", FOLDER).put("title", e.title).put("url", e.url).put("dateAdded", e.time)
    private fun urlOf(id: String) = if (id.startsWith(ID)) id.removePrefix(ID) else throw Failure("No such bookmark")

    fun tree(): JSONArray {
        val kids = JSONArray().also { a -> backend.list().forEachIndexed { i, e -> a.put(node(e).put("index", i)) } }
        val folder = JSONObject().put("id", FOLDER).put("parentId", ROOT).put("title", "Bookmarks").put("index", 0).put("dateAdded", 0).put("children", kids)
        return JSONArray().put(JSONObject().put("id", ROOT).put("title", "").put("children", JSONArray().put(folder)))
    }

    /** Runs one call. Returns its result, or throws [Failure] with the text the page shows. */
    fun call(op: String, args: JSONArray): Any = when (op) {
        "getTree" -> tree()
        "getRecent" -> JSONArray().also { a -> backend.list().sortedByDescending { it.time }.take(args.optInt(0, 10).coerceIn(1, 100)).forEach { a.put(node(it)) } }
        "get" -> JSONArray().put(node(backend.list().firstOrNull { it.url == urlOf(args.optString(0)) } ?: throw Failure("No such bookmark")))
        "create" -> {
            val d = args.optJSONObject(0) ?: throw Failure("Bad request")
            val url = d.optString("url").takeIf { it.isNotBlank() } ?: throw Failure("Folders are not supported")
            backend.add(d.optString("title").ifBlank { url }, url)
            node(backend.list().first { it.url == url })
        }
        "remove" -> { backend.remove(urlOf(args.optString(0))); JSONObject() }
        "update" -> {
            val url = urlOf(args.optString(0)); val ch = args.optJSONObject(1) ?: JSONObject()
            if (ch.has("title")) backend.rename(url, ch.optString("title"))
            if (ch.optString("url").let { it.isNotBlank() && it != url }) {
                val title = ch.optString("title").ifBlank { backend.list().firstOrNull { it.url == url }?.title ?: url }
                backend.remove(url); backend.add(title, ch.getString("url"))
            }
            node(backend.list().first { it.url == (ch.optString("url").ifBlank { url }) })
        }
        "move" -> JSONObject() // one flat folder: nothing to move between
        else -> throw Failure("Not supported here: $op")
    }

    /** One request from the page as `{"id":n,"op":"...","args":[...]}`; the reply is `{"type":"bm","id":n,"ok":bool,"result":...,"error":"..."}`. */
    fun handle(json: String): String {
        val req = try { JSONObject(json) } catch (_: Exception) { return JSONObject().put("type", "bm").put("ok", false).put("error", "Bad request").toString() }
        val out = JSONObject().put("type", "bm").put("id", req.optInt("id"))
        try { out.put("ok", true).put("result", call(req.optString("op"), req.optJSONArray("args") ?: JSONArray())) }
        catch (f: Failure) { out.put("ok", false).put("error", f.message) }
        catch (e: Exception) { out.put("ok", false).put("error", e.message ?: "Failed") }
        return out.toString()
    }

    companion object { const val ROOT = "0"; const val FOLDER = "1"; const val ID = "b:" }
}
