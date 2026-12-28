package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.BookmarkFolder
import io.github.mackweb.browser.engine.BookmarkFolders
import io.github.mackweb.browser.engine.UrlPolicy
import org.json.JSONArray
import org.json.JSONObject

/** The part of the bookmark store the Material You page may touch. */
interface BookmarkBackend {
    fun list(): List<BrowserStore.Entry>
    fun has(url: String): Boolean
    fun add(title: String, url: String)
    fun remove(url: String)
    fun rename(url: String, title: String)
    /** A new address for a bookmark, in the same folder. False when it cannot be done. */
    fun changeUrl(url: String, newUrl: String, title: String): Boolean = false
    fun folders(): List<BookmarkFolder> = emptyList()
    /** [folder] is a folder id, empty for the top level. */
    fun move(url: String, folder: String) {}
}

class StoreBookmarkBackend(private val store: () -> BrowserStore) : BookmarkBackend {
    override fun list() = store().bookmarks()
    override fun has(url: String) = store().isBookmarked(url)
    override fun add(title: String, url: String) { if (!has(url)) store().toggleBookmark(title, url) }
    override fun remove(url: String) = store().removeBookmark(url)
    override fun rename(url: String, title: String) = store().renameBookmark(url, title)
    override fun changeUrl(url: String, newUrl: String, title: String) = store().changeBookmark(url, newUrl, title)
    override fun folders() = store().folders()
    override fun move(url: String, folder: String) = store().moveBookmark(url, folder)
}

/**
 * The `chrome.bookmarks` calls the Material You page makes, answered from the active profile's real bookmarks. The tree is a root with one
 * "Bookmarks" folder that holds the user's folders and top-level bookmarks. The page can add and move bookmarks; folders are made, renamed
 * and deleted on Mack's Bookmarks page, and those calls answer with an error the page already handles.
 * A bookmark's id is `b:` plus its address, a folder's is `f:` plus its folder id.
 */
class ChromeBookmarksApi(private val backend: BookmarkBackend) {
    class Failure(message: String) : Exception(message)

    private fun node(e: BrowserStore.Entry, folders: List<BookmarkFolder> = backend.folders()) = JSONObject().put("id", ID + e.url)
        .put("parentId", parentId(BookmarkFolders.resolve(folders, e.folder))).put("title", e.title).put("url", e.url).put("dateAdded", e.time)
    private fun parentId(folder: String) = if (folder.isEmpty()) FOLDER else FOLDER_ID + folder
    private fun folderOf(parentId: String) = if (parentId.startsWith(FOLDER_ID)) parentId.removePrefix(FOLDER_ID) else ""
    private fun urlOf(id: String) = if (id.startsWith(ID)) id.removePrefix(ID) else throw Failure("No such bookmark")

    /** The Start Page uses a stored address as a link, so only web addresses may be saved from it (never `javascript:` and the like). */
    private fun requireWeb(url: String) {
        if (UrlPolicy.webHostOf(url) == null || !UrlPolicy.isNavigable(url)) throw Failure("Only web addresses can be bookmarked")
    }

    fun tree(): JSONArray {
        val folders = backend.folders()
        val marks = backend.list().groupBy { BookmarkFolders.resolve(folders, it.folder) }
        fun kids(folder: String): JSONArray = JSONArray().also { a ->
            BookmarkFolders.children(folders, folder).forEach { f ->
                a.put(JSONObject().put("id", FOLDER_ID + f.id).put("parentId", parentId(folder)).put("title", f.name).put("index", a.length()).put("dateAdded", f.time).put("children", kids(f.id)))
            }
            marks[folder].orEmpty().forEach { a.put(node(it, folders).put("index", a.length())) }
        }
        val folder = JSONObject().put("id", FOLDER).put("parentId", ROOT).put("title", "Bookmarks").put("index", 0).put("dateAdded", 0).put("children", kids(""))
        return JSONArray().put(JSONObject().put("id", ROOT).put("title", "").put("children", JSONArray().put(folder)))
    }

    /** Runs one call. Returns its result, or throws [Failure] with the text the page shows. */
    fun call(op: String, args: JSONArray): Any = when (op) {
        "getTree" -> tree()
        "getRecent" -> JSONArray().also { a -> val f = backend.folders(); backend.list().sortedByDescending { it.time }.take(args.optInt(0, 10).coerceIn(1, 100)).forEach { a.put(node(it, f)) } }
        "get" -> JSONArray().put(node(backend.list().firstOrNull { it.url == urlOf(args.optString(0)) } ?: throw Failure("No such bookmark")))
        "create" -> {
            val d = args.optJSONObject(0) ?: throw Failure("Bad request")
            val url = d.optString("url").takeIf { it.isNotBlank() } ?: throw Failure("Folders are not supported")
            requireWeb(url)
            backend.add(d.optString("title").ifBlank { url }, url)
            folderOf(d.optString("parentId")).takeIf { it.isNotEmpty() }?.let { backend.move(url, it) }
            node(backend.list().first { it.url == url })
        }
        "remove" -> { backend.remove(urlOf(args.optString(0))); JSONObject() }
        "update" -> {
            val url = urlOf(args.optString(0)); val ch = args.optJSONObject(1) ?: JSONObject()
            val to = ch.optString("url").takeIf { it.isNotBlank() && it != url }
            val old = backend.list().firstOrNull { it.url == url } ?: throw Failure("No such bookmark")
            if (to != null) {
                requireWeb(to)
                if (backend.has(to)) throw Failure("That address is already bookmarked")
                if (!backend.changeUrl(url, to, ch.optString("title").ifBlank { old.title })) throw Failure("The address could not be changed")
            } else if (ch.has("title")) backend.rename(url, ch.optString("title"))
            node(backend.list().first { it.url == (to ?: url) })
        }
        "move" -> {
            val url = urlOf(args.optString(0)) // only bookmarks move from the page
            args.optJSONObject(1)?.takeIf { it.has("parentId") }?.let { backend.move(url, folderOf(it.optString("parentId"))) }
            JSONObject()
        }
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

    companion object { const val ROOT = "0"; const val FOLDER = "1"; const val ID = "b:"; const val FOLDER_ID = "f:" }
}
