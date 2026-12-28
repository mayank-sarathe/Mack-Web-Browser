package io.github.mackweb.browser.engine

import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Tabs on the user's other devices: the rules, with no Android in them. Every device writes one file of its own in the user's Drive
 * app folder, so two devices never write the same file. A tab is sent by putting it in the sender's own file, addressed to the other
 * device, which picks it up when it next reads that file. Private tabs, passwords and cookies are never part of any of it.
 */
data class SyncPage(val title: String, val url: String, val time: Long = 0L)

/** An open tab as the browser sees it, before anything is decided about sharing it. */
data class OpenPage(val title: String, val url: String, val private: Boolean)

/** A tab sent to the device [to]. */
data class SentTab(val id: String, val to: String, val title: String, val url: String, val time: Long)

/** What one device's file holds. [history] is null unless that device switched history sync on. */
data class DevicePayload(
    val id: String, val name: String, val time: Long, val tabs: List<SyncPage>,
    val outbox: List<SentTab> = emptyList(), val history: List<SyncPage>? = null,
)

/** What was deleted from the history of this device, so that an upload still waiting can follow. */
sealed interface HistoryRemoval {
    /** One entry, taken out by hand. */
    class Visit(val url: String, val time: Long) : HistoryRemoval
    /** Every address [covers] answers true for ("Forget this site"). */
    class Addresses(val covers: (String) -> Boolean) : HistoryRemoval
    /** What was visited in the [windowMs] before [now]. */
    class Since(val windowMs: Long, val now: Long) : HistoryRemoval
    /** All of history. */
    object All : HistoryRemoval

    /** Whether open tabs in the waiting upload are concerned too: clearing by time closes no tab. */
    val reachesTabs: Boolean get() = this is Visit || this is Addresses
}

object DeviceSyncRules {
    const val MAX_TABS = 100
    const val MAX_HISTORY = 500
    const val MAX_OUTBOX = 50
    const val MAX_URL = 2048
    const val MAX_TITLE = 200
    const val MAX_NAME = 40
    /** How long a sent tab waits for its device. */
    const val KEEP_MS = 7L * 24 * 60 * 60 * 1000

    const val KEY_FILE = "mack-key.json"
    private val DEVICE_FILE = Regex("mack-dev-([0-9a-f]{16})\\.json")
    fun fileName(deviceId: String) = "mack-dev-$deviceId.json"
    /** The device a file belongs to, or null for any other file. */
    fun deviceIdOf(file: String): String? = DEVICE_FILE.matchEntire(file)?.groupValues?.get(1)

    fun randomId(random: SecureRandom = SecureRandom()): String = ByteArray(8).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }

    fun cleanName(name: String, fallback: String) = name.filterNot { it.isISOControl() }.trim().take(MAX_NAME).ifEmpty { fallback.take(MAX_NAME) }

    /**
     * [url] as it may travel between devices, or null when it may not: web addresses only (never `mack://`, `file:` or `javascript:`),
     * and without any user name or password written into the address.
     */
    fun cleanUrl(url: String): String? {
        val scheme = url.substringBefore("://", "").lowercase()
        if (scheme != "http" && scheme != "https") return null
        val rest = url.substring(scheme.length + 3)
        val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' || it == '\\' }.let { if (it < 0) rest.length else it }
        val host = rest.substring(0, end).substringAfterLast('@')
        if (host.isEmpty()) return null
        val out = "$scheme://$host${rest.substring(end)}"
        return out.takeIf { it.length <= MAX_URL && it.none { c -> c.isISOControl() } }
    }

    private fun page(title: String, url: String, time: Long): SyncPage? = cleanUrl(url)?.let { SyncPage(title.take(MAX_TITLE), it, time) }

    /** The open tabs this device shares: never a private one. */
    fun tabs(open: List<OpenPage>): List<SyncPage> = open.filter { !it.private }.mapNotNull { page(it.title, it.url, 0L) }.take(MAX_TABS)

    /** The newest [MAX_HISTORY] entries of a history list that is newest first. */
    fun history(entries: List<SyncPage>): List<SyncPage> = entries.asSequence().mapNotNull { page(it.title, it.url, it.time) }.take(MAX_HISTORY).toList()

    private fun alive(time: Long, now: Long) = now - time <= KEEP_MS

    /**
     * The waiting upload [p] without what [removal] deleted: [p] itself when nothing of it is concerned. Null when sending it is
     * not safe and it must be dropped instead: the deletion would leave its history empty, and an empty list uploaded in the
     * background wipes what Drive holds. The next sync of the running app, built from the history as it is then, puts Drive right.
     * [HistoryRemoval.All] is the one case that is meant to empty it.
     */
    fun without(p: DevicePayload, removal: HistoryRemoval): DevicePayload? {
        val url = (removal as? HistoryRemoval.Visit)?.let { cleanUrl(it.url) }
        fun goneTab(t: SyncPage) = when (removal) {
            is HistoryRemoval.Visit -> t.url == url
            is HistoryRemoval.Addresses -> removal.covers(t.url)
            else -> false
        }
        fun goneVisit(h: SyncPage) = when (removal) {
            is HistoryRemoval.Visit -> h.url == url && h.time == removal.time
            is HistoryRemoval.Addresses -> removal.covers(h.url)
            is HistoryRemoval.Since -> HistoryLogic.inRange(h.time, removal.now, removal.windowMs)
            HistoryRemoval.All -> true
        }
        val tabs = p.tabs.filterNot(::goneTab)
        val history = p.history?.filterNot(::goneVisit)
        if (removal !== HistoryRemoval.All && history != null && history.isEmpty() && !p.history.isNullOrEmpty()) return null
        return if (tabs.size == p.tabs.size && history?.size == p.history?.size) p else p.copy(tabs = tabs, history = history)
    }

    fun outbox(all: List<SentTab>, now: Long): List<SentTab> = all.filter { alive(it.time, now) }.takeLast(MAX_OUTBOX)

    /** The outbox with a tab for [to] added, or null when the address may not be sent. */
    fun send(box: List<SentTab>, to: String, title: String, url: String, now: Long, id: String = randomId()): List<SentTab>? {
        val clean = cleanUrl(url) ?: return null
        return outbox(box + SentTab(id, to, title.take(MAX_TITLE), clean, now), now)
    }

    /** The tabs the other devices sent to [me] that have not been opened here, oldest first. [seen] maps an opened tab's id to its time. */
    fun incoming(others: List<DevicePayload>, me: String, seen: Map<String, Long>, now: Long): List<Pair<DevicePayload, SentTab>> =
        others.filter { it.id != me }.flatMap { d -> d.outbox.map { d to it } }
            .filter { (_, s) -> s.to == me && s.id !in seen && alive(s.time, now) && cleanUrl(s.url) != null }
            .distinctBy { it.second.id }.sortedBy { it.second.time }

    /** Ids are remembered exactly as long as the entry they belong to could still be delivered. */
    fun pruneSeen(seen: Map<String, Long>, now: Long): Map<String, Long> = seen.filterValues { alive(it, now) }
}

/**
 * The encryption of the device files: AES-256-GCM under a key made from the user's passphrase with PBKDF2 ([PasscodeHash]'s). The key
 * file in Drive holds only the salt, the round count and a sealed constant that tells a right passphrase from a wrong one. The file's
 * name is authenticated with its content, so one device's file cannot be passed off as another's.
 */
object DeviceSyncCrypto {
    const val MIN_PASSPHRASE = 8
    private const val IV_BYTES = 12
    private const val CHECK = "mack-sync-key-check"

    class KeyFile(val salt: ByteArray, val iterations: Int, val check: ByteArray)

    fun create(passphrase: CharArray, iterations: Int = PasscodeHash.ITERATIONS, random: SecureRandom = SecureRandom()): Pair<KeyFile, ByteArray> {
        val salt = ByteArray(PasscodeHash.SALT_BYTES).also { random.nextBytes(it) }
        val key = PasscodeHash.derive(passphrase, salt, iterations)
        return KeyFile(salt, iterations, seal(key, DeviceSyncRules.KEY_FILE, CHECK.toByteArray(), random)) to key
    }

    /** The key, or null for a wrong passphrase. A round count outside the limits is refused: a tampered file must not weaken or stall it. */
    fun unlock(passphrase: CharArray, file: KeyFile): ByteArray? {
        if (file.iterations !in PasscodeHash.MIN_ITERATIONS..PasscodeHash.MAX_ITERATIONS || file.salt.size < 8) return null
        val key = PasscodeHash.derive(passphrase, file.salt, file.iterations)
        return key.takeIf { open(it, DeviceSyncRules.KEY_FILE, file.check)?.contentEquals(CHECK.toByteArray()) == true }
    }

    /** `[IV][ciphertext and tag]`. */
    fun seal(key: ByteArray, name: String, plain: ByteArray, random: SecureRandom = SecureRandom()): ByteArray {
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)); updateAAD(name.toByteArray()) }
        return iv + c.doFinal(plain)
    }

    /** Null when [sealed] was changed, cut short, made with another key, or belongs to another file name. */
    fun open(key: ByteArray, name: String, sealed: ByteArray): ByteArray? {
        if (sealed.size <= IV_BYTES + 16) return null
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, sealed, 0, IV_BYTES)); updateAAD(name.toByteArray()) }
        return try { c.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES) } catch (_: AEADBadTagException) { null }
    }
}
