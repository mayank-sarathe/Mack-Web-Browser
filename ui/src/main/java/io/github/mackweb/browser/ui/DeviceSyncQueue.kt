package io.github.mackweb.browser.ui

import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.mackweb.browser.engine.DevicePayload
import io.github.mackweb.browser.engine.DeviceSyncRules
import io.github.mackweb.browser.engine.HistoryRemoval
import io.github.mackweb.browser.engine.SyncRetryPolicy
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.Executors

/** One thread for every window and for [DeviceSyncJob]: a delete can never be overtaken by the upload before it. */
internal val tabSyncIo = Executors.newSingleThreadExecutor { Thread(it, "mack-tab-sync").apply { isDaemon = true } }

/**
 * This device's file as it still has to reach Drive: [data] is sealed with the sync key, exactly as it will be uploaded, so what
 * waits on the device is no more readable than what is in Drive. [seq] counts the payloads queued for the profile.
 */
internal data class PendingUpload(
    val profile: String, val email: String, val device: String, val salt: String, val data: String, val digest: String,
    val time: Long, val history: Boolean, val queuedAt: Long, val tries: Int = 0, val seq: Long = 0,
)

/** The one waiting upload of each profile, kept with tab sync's own settings (so turning sync off removes it with them). */
internal class DeviceSyncQueue(private val state: SharedPreferences) {

    fun profiles(): List<String> = state.all.keys.filter { it.endsWith(PENDING) }.map { it.removeSuffix(PENDING) }
    val isEmpty get() = profiles().isEmpty()
    /** How far the queue of [profile] has got. A payload built now holds everything queued up to here. */
    fun mark(profile: String): Long = state.getLong("$profile.seq", 0L)

    /** Replaces what waited for this profile: only the newest list of tabs matters. */
    fun put(profile: String, email: String, salt: String, mine: DevicePayload, key: ByteArray, now: Long) = synchronized(LOCK) {
        val seq = mark(profile) + 1
        state.edit { putLong("$profile.seq", seq) }
        write(PendingUpload(profile, email, mine.id, salt, DeviceCodec.seal(mine, key), DeviceCodec.digest(mine), mine.time, mine.history != null, now, 0, seq))
    }

    fun get(profile: String): PendingUpload? = try {
        state.getString(profile + PENDING, null)?.let { text ->
            val o = JSONObject(text)
            PendingUpload(profile, o.getString("email"), o.getString("device"), o.getString("salt"), o.getString("data"), o.getString("digest"),
                o.getLong("time"), o.getBoolean("history"), o.getLong("queued"), o.getInt("tries"), o.getLong("seq"))
        }
    } catch (_: Exception) { null }

    private fun write(p: PendingUpload) = state.edit {
        putString(p.profile + PENDING, JSONObject().put("email", p.email).put("device", p.device).put("salt", p.salt).put("data", p.data)
            .put("digest", p.digest).put("time", p.time).put("history", p.history).put("queued", p.queuedAt).put("tries", p.tries).put("seq", p.seq).toString())
    }

    fun countTry(p: PendingUpload): PendingUpload = synchronized(LOCK) {
        val now = get(p.profile)?.takeIf { it.seq == p.seq } ?: return p
        now.copy(tries = now.tries + 1).also(::write)
    }

    fun drop(profile: String) = synchronized(LOCK) { state.edit { remove(profile + PENDING) } }

    /** Drops the waiting upload unless it was queued after [upTo]: a newer one still has to go. */
    fun settled(profile: String, upTo: Long) = synchronized(LOCK) {
        if ((get(profile)?.seq ?: return@synchronized) <= upTo) state.edit { remove(profile + PENDING) }
    }

    /** [p] reached Drive: an unchanged list is not sent again. Nothing is written back for a sync that was turned off meanwhile. */
    fun uploaded(p: PendingUpload, now: Long) = synchronized(LOCK) {
        if (!state.contains("${p.profile}.key")) return@synchronized
        state.edit { putString("${p.profile}.digest", p.digest); putLong("${p.profile}.uploaded", p.time); putLong("${p.profile}.last", now) }
        settled(p.profile, p.seq)
    }

    /** Still set up as when [p] was queued: same account, same passphrase. */
    fun stillSetUp(p: PendingUpload) = state.getString("${p.profile}.email", null) == p.email &&
        state.getString("${p.profile}.salt", null) == p.salt && state.contains("${p.profile}.key")

    /**
     * History was deleted: the upload waiting for [profile] follows ([DeviceSyncRules.without]). One that cannot be read or
     * rewritten, or must not be sent as it would be left, is dropped whole.
     */
    fun follow(profile: String, removal: HistoryRemoval, keyOf: (String) -> ByteArray?) = synchronized(LOCK) {
        if (!state.contains(profile + PENDING)) return@synchronized
        val p = get(profile)
        if (p != null && !p.history && !removal.reachesTabs) return@synchronized
        val key = p?.let { keyOf(profile) }
        val mine = key?.let { DeviceCodec.open(p.data, DeviceSyncRules.fileName(p.device), it) }
        val clean = mine?.let { DeviceSyncRules.without(it, removal) }
        if (p == null || key == null || clean == null) { drop(profile); return@synchronized }
        if (clean !== mine) write(p.copy(data = DeviceCodec.seal(clean, key), digest = DeviceCodec.digest(clean), history = !clean.history.isNullOrEmpty()))
    }

    /** Everything this device keeps for [profile], the waiting upload included. */
    fun forget(profile: String) = synchronized(LOCK) { state.edit { state.all.keys.filter { it.startsWith("$profile.") }.forEach { remove(it) } } }

    companion object {
        const val PREFS = "device_sync"
        private const val PENDING = ".pending"
        /** One for every instance: the app and the job work on the same file. */
        private val LOCK = Any()
    }
}

/** The background tries of what [DeviceSyncQueue] holds, with no Android in them. */
internal class PendingUploads(
    private val queue: DeviceSyncQueue, private val remote: DeviceRemote, private val clock: () -> Long,
    /** The profile is still signed in with the account the upload was made for. */
    private val stillSignedIn: (profile: String, email: String) -> Boolean,
) {
    /** What to try now; each counts as one try. What is too old, used up or no longer wanted is thrown away. */
    fun due(): List<PendingUpload> = queue.profiles().mapNotNull { profile ->
        val p = queue.get(profile)
        if (p == null || !SyncRetryPolicy.mayTry(p.queuedAt, p.tries, clock()) || !queue.stillSetUp(p) || !stillSignedIn(profile, p.email)) {
            queue.drop(profile); null
        } else queue.countTry(p)
    }

    /** Uploads, on the sync thread. The queue is read again here: the app may have synced, replaced or dropped it meanwhile. */
    fun send(profile: String, token: String) {
        val p = queue.get(profile)?.takeIf { queue.stillSetUp(it) } ?: return
        val outcome = try {
            if (DeviceRounds.push(remote, token, Base64.getDecoder().decode(p.salt), p.device, p.data)) SyncRetryPolicy.Outcome.SENT else SyncRetryPolicy.Outcome.GONE
        } catch (e: Exception) { outcomeOf(e) }
        settle(p, outcome)
    }

    fun settle(p: PendingUpload, outcome: SyncRetryPolicy.Outcome) = when (outcome) {
        SyncRetryPolicy.Outcome.SENT -> queue.uploaded(p, clock())
        SyncRetryPolicy.Outcome.TEMPORARY -> if (!SyncRetryPolicy.mayTry(p.queuedAt, p.tries, clock())) queue.settled(p.profile, p.seq) else Unit
        SyncRetryPolicy.Outcome.REFUSED, SyncRetryPolicy.Outcome.GONE -> queue.settled(p.profile, p.seq)
    }

    companion object {
        fun outcomeOf(e: Throwable): SyncRetryPolicy.Outcome = if (e is SyncException) SyncRetryPolicy.ofHttp(e.code) else SyncRetryPolicy.Outcome.TEMPORARY
    }
}
