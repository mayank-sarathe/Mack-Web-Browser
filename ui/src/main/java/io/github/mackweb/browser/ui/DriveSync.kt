package io.github.mackweb.browser.ui

import android.accounts.Account
import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import io.github.mackweb.browser.engine.BookmarkFolder
import io.github.mackweb.browser.engine.BookmarkSync
import io.github.mackweb.browser.engine.SyncBookmark
import io.github.mackweb.browser.engine.SyncSet
import io.github.mackweb.browser.engine.SyncRetryPolicy
import io.github.mackweb.browser.engine.SyncState
import io.github.mackweb.browser.engine.SyncTomb
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Reads and writes the sync files. Split out so the HTTP and the Google consent flow can change independently. */
internal interface SyncRemote {
    /** The state stored in [file] for the account, or [SyncState.EMPTY] when nothing has been uploaded yet. */
    fun download(token: String, file: String): SyncState
    fun upload(token: String, file: String, data: String)
}

/**
 * The sync files in the app's private Drive folder (`appDataFolder`, scope drive.appdata). Only this app can see it; it does not appear in
 * the user's Drive and cannot touch any other Drive file. Nothing goes to any server of ours.
 */
internal class DriveAppDataRemote : SyncRemote, DeviceRemote {
    private fun open(url: String, token: String, method: String = "GET"): HttpURLConnection =
        io.github.mackweb.browser.engine.NetRoute.open(URL(url)).apply {
            requestMethod = if (method == "PATCH") "POST" else method
            if (method == "PATCH") setRequestProperty("X-HTTP-Method-Override", "PATCH")
            setRequestProperty("Authorization", "Bearer $token"); connectTimeout = 10_000; readTimeout = 15_000
        }

    private fun HttpURLConnection.body(): String {
        if (responseCode !in 200..299) throw SyncException(responseCode, errorStream?.bufferedReader()?.use { it.readText() }.orEmpty())
        return inputStream.bufferedReader().use { it.readText() }
    }

    private fun findId(token: String, file: String): String? {
        val q = URLEncoder.encode("name='$file'", "UTF-8")
        val c = open("$API/files?spaces=appDataFolder&q=$q&fields=files(id)&pageSize=1", token)
        return JSONObject(c.body()).optJSONArray("files")?.optJSONObject(0)?.optString("id")?.ifBlank { null }
    }

    override fun download(token: String, file: String): SyncState {
        val id = findId(token, file) ?: return SyncState.EMPTY
        return SyncCodec.decode(open("$API/files/$id?alt=media", token).body())
    }

    override fun upload(token: String, file: String, data: String) {
        val id = findId(token, file)
        if (id != null) {
            val c = open("$UPLOAD/files/$id?uploadType=media", token, "PATCH").apply { doOutput = true; setRequestProperty("Content-Type", "application/json") }
            c.outputStream.use { it.write(data.toByteArray()) }; c.body(); return
        }
        val meta = JSONObject().put("name", file).put("parents", JSONArray().put("appDataFolder")).toString()
        val payload = "--$BOUNDARY\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n--$BOUNDARY\r\nContent-Type: application/json\r\n\r\n$data\r\n--$BOUNDARY--"
        val c = open("$UPLOAD/files?uploadType=multipart", token, "POST").apply { doOutput = true; setRequestProperty("Content-Type", "multipart/related; boundary=$BOUNDARY") }
        c.outputStream.use { it.write(payload.toByteArray()) }; c.body()
    }

    override fun list(token: String): List<DriveFile> {
        val out = ArrayList<DriveFile>(); var page = ""
        do {
            val o = JSONObject(open("$API/files?spaces=appDataFolder&orderBy=createdTime&pageSize=100&fields=nextPageToken,files(id,name)$page", token).body())
            val files = o.optJSONArray("files")
            for (i in 0 until (files?.length() ?: 0)) files!!.getJSONObject(i).let { out += DriveFile(it.optString("id"), it.optString("name")) }
            page = o.optString("nextPageToken").let { if (it.isEmpty()) "" else "&pageToken=" + URLEncoder.encode(it, "UTF-8") }
        } while (page.isNotEmpty() && out.size < 1000)
        return out
    }

    override fun read(token: String, id: String): String = open("$API/files/$id?alt=media", token).body()

    override fun write(token: String, name: String, data: String) = upload(token, name, data)

    override fun delete(token: String, id: String) { open("$API/files/$id", token, "DELETE").body() }

    private companion object {
        const val API = "https://www.googleapis.com/drive/v3"
        const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
        const val BOUNDARY = "mackdexsyncboundary"
    }
}

/**
 * One sync over the two files. `mackdex-sync-v1.json` is the flat list every version reads and writes; `mack-sync-v2.json` adds the folders.
 * A 2.0.10 device rewrites the first with only the fields it knows, which is why folders live in a second file.
 */
internal fun syncFiles(remote: SyncRemote, token: String, local: SyncState): SyncState {
    val plan = BookmarkSync.plan(local, remote.download(token, SyncCodec.FILE_V1), remote.download(token, SyncCodec.FILE_V2))
    plan.v2?.let { remote.upload(token, SyncCodec.FILE_V2, SyncCodec.encode(it)) }
    plan.v1?.let { remote.upload(token, SyncCodec.FILE_V1, SyncCodec.encode(it, 1)) }
    return plan.merged
}

internal class SyncException(val code: Int, detail: String) : Exception("HTTP $code $detail".take(200))

/** The sync files' JSON. Unknown or broken input decodes to nothing rather than crashing. */
internal object SyncCodec {
    const val FILE_V1 = "mackdex-sync-v1.json"
    const val FILE_V2 = "mack-sync-v2.json"

    private fun JSONArray.items(set: List<SyncBookmark>) = also { a -> set.forEach {
        a.put(JSONObject().put("t", it.title).put("u", it.url).put("w", it.time).also { o -> if (it.folder.isNotEmpty()) o.put("f", it.folder); if (it.moved > 0) o.put("m", it.moved) })
    } }
    private fun JSONArray.tombs(set: List<SyncTomb>) = also { a -> set.forEach { a.put(JSONObject().put("u", it.url).put("w", it.time)) } }
    private fun JSONArray.folders(set: List<BookmarkFolder>) = also { a -> set.forEach { a.put(JSONObject().put("i", it.id).put("n", it.name).put("p", it.parent).put("w", it.time)) } }

    /** [version] 1 is the flat file: give it a [BookmarkSync.flat] state, which has no folders to write. */
    fun encode(s: SyncState, version: Int = 2): String = JSONObject().put("v", version)
        .put("bookmarks", JSONArray().items(s.bookmarks)).put("tombs", JSONArray().tombs(s.tombs))
        .put("shortcuts", JSONArray().items(s.shortcuts.items)).put("shortcutTombs", JSONArray().tombs(s.shortcuts.tombs))
        .also { if (version >= 2) it.put("folders", JSONArray().folders(s.folders)).put("folderTombs", JSONArray().tombs(s.folderTombs)) }.toString()

    private fun readItems(a: JSONArray?) = (0 until (a?.length() ?: 0)).mapNotNull { i -> a!!.optJSONObject(i)?.let { x ->
        x.optString("u").takeIf { it.startsWith("http") || it.startsWith("mackdex:") || it.startsWith("mack:") }?.let { u -> SyncBookmark(x.optString("t", u), u, x.optLong("w"), x.optString("f"), x.optLong("m")) } } }
    private fun readTombs(a: JSONArray?) = (0 until (a?.length() ?: 0)).mapNotNull { i -> a!!.optJSONObject(i)?.let { x ->
        x.optString("u").takeIf { it.isNotBlank() }?.let { u -> SyncTomb(u, x.optLong("w")) } } }
    private fun readFolders(a: JSONArray?) = (0 until (a?.length() ?: 0)).mapNotNull { i -> a!!.optJSONObject(i)?.let { x ->
        x.optString("i").takeIf { it.isNotBlank() }?.let { id -> BookmarkFolder(id, x.optString("n"), x.optString("p"), x.optLong("w")) } } }

    fun decode(text: String): SyncState = try {
        val o = JSONObject(text)
        SyncState(readItems(o.optJSONArray("bookmarks")), readTombs(o.optJSONArray("tombs")),
            SyncSet(readItems(o.optJSONArray("shortcuts")), readTombs(o.optJSONArray("shortcutTombs"))),
            readFolders(o.optJSONArray("folders")), readTombs(o.optJSONArray("folderTombs")))
    } catch (_: Exception) { SyncState.EMPTY }
}

/**
 * Syncs the active profile's bookmarks and New Tab shortcuts with its own Google Drive private folder. [sync] asks Google for the drive.appdata permission
 * (Android shows its consent sheet the first time), downloads the other devices' state, merges it with [BookmarkSync] and uploads the result.
 */
class DriveSync(private val activity: () -> Activity?) {
    private val main = Handler(Looper.getMainLooper())
    private val remote: SyncRemote = DriveAppDataRemote()

    /** True while a sync is under way: a second one is not started on top of it. */
    var inFlight = false
        private set

    /**
     * [done] runs on the main thread: (success, message). With [interactive] false nothing of Google's is ever shown: if its
     * permission question would be needed, the sync ends with [NEEDS_CONSENT] instead.
     */
    fun sync(email: String, local: () -> SyncState, apply: (SyncState) -> Unit, interactive: Boolean = true, done: (Boolean, String) -> Unit) {
        if (inFlight) return done(false, "A sync is already running")
        val act = (activity() as? ComponentActivity)?.takeUnless { it.isFinishing || it.isDestroyed } ?: return done(false, "No window to ask Google for permission in")
        inFlight = true
        val done = { ok: Boolean, msg: String -> inFlight = false; done(ok, msg) }
        authorize(act, email, interactive) { token, err ->
            if (token == null) { done(false, err); return@authorize }
            val mine = local()
            Thread {
                val result = try {
                    Result.success(syncFiles(remote, token, mine))
                } catch (e: Exception) { Result.failure(e) }
                main.post {
                    result.onSuccess { merged ->
                        val now = BookmarkSync.merge(local(), merged) // anything edited while the network was busy is kept
                        apply(now); done(true, "Synced ${now.bookmarks.size} bookmarks with Google Drive")
                    }.onFailure { done(false, explain(it)) }
                }
            }.start()
        }
    }

    internal fun explain(e: Throwable): String = when {
        e is SyncException && e.code == 401 -> "Google rejected the sign-in. Sign in again and retry"
        e is SyncException && e.code == 403 -> "Google Drive refused access (is the Drive API enabled for this app's Google project?)"
        e is SyncException -> "Google Drive error ${e.code}"
        else -> "Could not reach Google Drive"
    }

    internal fun authorize(act: ComponentActivity, email: String, interactive: Boolean, got: (String?, String) -> Unit) {
        val request = request(email)
        val client = Identity.getAuthorizationClient(act)
        client.authorize(request).addOnSuccessListener { r ->
            val pending = r.pendingIntent
            if (!r.hasResolution() || pending == null) { got(r.accessToken, if (r.accessToken == null) "Google gave no access token" else ""); return@addOnSuccessListener }
            if (!interactive) { got(null, NEEDS_CONSENT); return@addOnSuccessListener }
            val key = "drive-appdata-" + System.nanoTime()
            lateinit var launcher: androidx.activity.result.ActivityResultLauncher<IntentSenderRequest>
            launcher = act.activityResultRegistry.register(key, ActivityResultContracts.StartIntentSenderForResult()) { res ->
                launcher.unregister()
                val token = try { client.getAuthorizationResultFromIntent(res.data).accessToken } catch (e: Exception) { android.util.Log.i(TAG, "consent result: ${code(e)}"); null }
                got(token, if (token == null) "Permission was not granted" else "")
            }
            io.github.mackweb.browser.engine.PrivateLock.away.started(android.os.SystemClock.elapsedRealtime(), answers = false) // Google's permission screen is Mack's own doing
            try { launcher.launch(IntentSenderRequest.Builder(pending.intentSender).build()) }
            catch (e: Exception) { launcher.unregister(); android.util.Log.i(TAG, "consent could not open: ${e.javaClass.simpleName}"); got(null, "Google's permission screen could not open. Try again.") }
        }.addOnFailureListener { e -> android.util.Log.i(TAG, "authorize failed: ${code(e)}"); got(null, "Google could not authorise Drive access on this device") }
    }

    /** Google's status code for the log (10 means the Cloud project does not know this package and signing key). No personal data. */
    private fun code(e: Exception) = (e as? com.google.android.gms.common.api.ApiException)?.let { "ApiException ${it.statusCode}" } ?: e.javaClass.simpleName

    companion object {
        /** The answer of a quiet sync that would have needed Google's permission question. */
        const val NEEDS_CONSENT = "Google needs your permission for Drive. Tap Sync."
        private const val SCOPE = "https://www.googleapis.com/auth/drive.appdata"; private const val TAG = "GoogleAuth"

        private fun request(email: String) = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).setAccount(Account(email, "com.google")).build()

        /**
         * A token with no window and nothing shown, for work in the background. [got] runs on the main thread with a token, or with
         * why there is none: [SyncRetryPolicy.Outcome.REFUSED] when only the user can put it right.
         */
        internal fun authorizeQuietly(context: Context, email: String, got: (String?, SyncRetryPolicy.Outcome?) -> Unit) {
            Identity.getAuthorizationClient(context).authorize(request(email)).addOnSuccessListener { r ->
                val token = r.accessToken.takeUnless { r.hasResolution() }
                got(token, if (token == null) SyncRetryPolicy.Outcome.REFUSED else null)
            }.addOnFailureListener { e ->
                val status = (e as? com.google.android.gms.common.api.ApiException)?.statusCode
                android.util.Log.i(TAG, "quiet authorize failed: ${status ?: e.javaClass.simpleName}")
                got(null, status?.let(SyncRetryPolicy::ofGoogleStatus) ?: SyncRetryPolicy.Outcome.TEMPORARY)
            }
        }
    }
}
