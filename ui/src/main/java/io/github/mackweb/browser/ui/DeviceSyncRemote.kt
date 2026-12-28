package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.DevicePayload
import io.github.mackweb.browser.engine.DeviceSyncCrypto
import io.github.mackweb.browser.engine.DeviceSyncRules
import io.github.mackweb.browser.engine.OpenPage
import io.github.mackweb.browser.engine.SentTab
import io.github.mackweb.browser.engine.SyncPage
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64

internal data class DriveFile(val id: String, val name: String)

/** The Drive app folder, as tab sync needs it. [list] is oldest first. */
internal interface DeviceRemote {
    fun list(token: String): List<DriveFile>
    fun read(token: String, id: String): String
    fun write(token: String, name: String, data: String)
    fun delete(token: String, id: String)
}

/** The key file and the device files as JSON. A device file is one encrypted blob: Drive sees its name, size and time, nothing else. */
internal object DeviceCodec {
    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)
    private fun bytes(s: String) = Base64.getDecoder().decode(s)

    fun encodeKey(k: DeviceSyncCrypto.KeyFile): String =
        JSONObject().put("v", 1).put("kdf", "pbkdf2-sha256").put("it", k.iterations).put("salt", b64(k.salt)).put("check", b64(k.check)).toString()

    fun decodeKey(text: String): DeviceSyncCrypto.KeyFile? = try {
        val o = JSONObject(text)
        if (o.getInt("v") != 1) null else DeviceSyncCrypto.KeyFile(bytes(o.getString("salt")), o.getInt("it"), bytes(o.getString("check")))
    } catch (_: Exception) { null }

    private fun pages(list: List<SyncPage>) = JSONArray().also { a -> list.forEach { a.put(JSONObject().put("t", it.title).put("u", it.url).put("w", it.time)) } }
    private fun JSONArray?.objects() = (0 until (this?.length() ?: 0)).mapNotNull { this!!.optJSONObject(it) }
    private fun pages(a: JSONArray?) = a.objects().map { SyncPage(it.optString("t"), it.optString("u"), it.optLong("w")) }

    fun outbox(list: List<SentTab>): JSONArray = JSONArray().also { a -> list.forEach { a.put(JSONObject().put("i", it.id).put("to", it.to).put("t", it.title).put("u", it.url).put("w", it.time)) } }
    fun outbox(a: JSONArray?): List<SentTab> = a.objects().map { SentTab(it.optString("i"), it.optString("to"), it.optString("t"), it.optString("u"), it.optLong("w")) }.filter { it.id.isNotEmpty() }

    fun plain(p: DevicePayload): String = JSONObject().put("id", p.id).put("name", p.name).put("time", p.time)
        .put("tabs", pages(p.tabs)).put("outbox", outbox(p.outbox)).also { o -> p.history?.let { o.put("history", pages(it)) } }.toString()

    /** Every address is checked again on the way in: only web addresses can ever be shown or opened. */
    fun parse(text: String): DevicePayload? = try {
        val o = JSONObject(text)
        DevicePayload(
            o.getString("id"), DeviceSyncRules.cleanName(o.optString("name"), "Device"), o.optLong("time"),
            DeviceSyncRules.tabs(pages(o.optJSONArray("tabs")).map { OpenPage(it.title, it.url, false) }),
            outbox(o.optJSONArray("outbox")).take(DeviceSyncRules.MAX_OUTBOX),
            o.optJSONArray("history")?.let { DeviceSyncRules.history(pages(it)) },
        )
    } catch (_: Exception) { null }

    fun seal(p: DevicePayload, key: ByteArray): String =
        JSONObject().put("v", 1).put("data", b64(DeviceSyncCrypto.seal(key, DeviceSyncRules.fileName(p.id), plain(p).toByteArray()))).toString()

    /** Null for a file made with another key, changed, or passed off under another device's name. */
    fun open(text: String, name: String, key: ByteArray): DevicePayload? = try {
        DeviceSyncCrypto.open(key, name, bytes(JSONObject(text).getString("data")))?.let { parse(String(it)) }?.takeIf { it.id == DeviceSyncRules.deviceIdOf(name) }
    } catch (_: Exception) { null }

    /** What the file says, without the time it was written: an unchanged one is not uploaded again. */
    fun digest(p: DevicePayload): String = b64(MessageDigest.getInstance("SHA-256").digest(plain(p.copy(time = 0)).toByteArray()))
}

/** The Drive side of tab sync, with no Android in it. */
internal object DeviceRounds {
    /** An unchanged file is still written this often, so the others can tell the device is in use. */
    const val REFRESH_MS = 24L * 60 * 60 * 1000

    sealed interface Result {
        /** The synced data was deleted, or set up again with a new passphrase, by another device. Nothing was written. */
        object Gone : Result
        class Done(val others: List<DevicePayload>, val digest: String, val uploaded: Boolean) : Result
    }

    fun keyFile(remote: DeviceRemote, token: String, files: List<DriveFile> = remote.list(token)): DeviceSyncCrypto.KeyFile? {
        val f = files.firstOrNull { it.name == DeviceSyncRules.KEY_FILE } ?: return null
        return DeviceCodec.decodeKey(remote.read(token, f.id)) ?: throw java.io.IOException("unreadable key file")
    }

    /** Writes the key file for a new passphrase. False when another device did so at the same moment: the passphrase must be entered again. */
    fun create(remote: DeviceRemote, token: String, key: DeviceSyncCrypto.KeyFile): Boolean {
        remote.write(token, DeviceSyncRules.KEY_FILE, DeviceCodec.encodeKey(key))
        return keyFile(remote, token)?.salt?.contentEquals(key.salt) == true
    }

    /** One sync: reads the other devices' files, then writes this device's own if it changed. */
    fun sync(remote: DeviceRemote, token: String, salt: ByteArray, key: ByteArray, mine: DevicePayload, lastDigest: String, lastUpload: Long, now: Long): Result {
        val files = remote.list(token)
        if (keyFile(remote, token, files)?.salt?.contentEquals(salt) != true) return Result.Gone
        val devices = files.filter { DeviceSyncRules.deviceIdOf(it.name) != null }.associateBy { it.name } // newest of a name wins
        val own = DeviceSyncRules.fileName(mine.id)
        val others = devices.values.filter { it.name != own }.mapNotNull { f ->
            runCatching { DeviceCodec.open(remote.read(token, f.id), f.name, key) }.getOrNull()
        }.sortedByDescending { it.time }
        val digest = DeviceCodec.digest(mine)
        val write = own !in devices || digest != lastDigest || now - lastUpload >= REFRESH_MS
        if (write) remote.write(token, own, DeviceCodec.seal(mine, key))
        return Result.Done(others, digest, write)
    }

    /**
     * Writes an already sealed device file without reading the others: a retry from the background. False when the synced data was
     * deleted, or set up again, by another device; nothing is written then.
     */
    fun push(remote: DeviceRemote, token: String, salt: ByteArray, deviceId: String, sealed: String): Boolean {
        if (keyFile(remote, token)?.salt?.contentEquals(salt) != true) return false
        remote.write(token, DeviceSyncRules.fileName(deviceId), sealed)
        return true
    }

    fun removeDevice(remote: DeviceRemote, token: String, deviceId: String) =
        remote.list(token).filter { it.name == DeviceSyncRules.fileName(deviceId) }.forEach { remote.delete(token, it.id) }

    /** The key file first, so a device that syncs meanwhile finds nothing to add to. */
    fun deleteAll(remote: DeviceRemote, token: String) = remote.list(token)
        .filter { it.name == DeviceSyncRules.KEY_FILE || DeviceSyncRules.deviceIdOf(it.name) != null }
        .sortedBy { if (it.name == DeviceSyncRules.KEY_FILE) 0 else 1 }.forEach { remote.delete(token, it.id) }
}
