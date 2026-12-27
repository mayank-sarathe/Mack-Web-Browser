package io.github.mackweb.browser.engine

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One private tab as it is kept while "Lock private tabs" is on. [position] is its place among all open tabs. */
data class SavedPrivateTab(
    val url: String, val title: String, val position: Int = 0, val pinned: Boolean = false, val muted: Boolean = false,
    val workspace: String? = null, val groupName: String? = null, val groupColor: Int = 0,
)

/** The private tabs of one Mack profile ([owner]); [front] is the index of the one most recently used. */
data class SavedPrivateSession(val owner: String, val front: Int, val tabs: List<SavedPrivateTab>)

/**
 * The private session that outlives the app while the lock is on: when it is saved, kept or deleted, and its stored form. No Android here.
 * Only the list of tabs is encrypted; the sign-ins stay in the WebView's private profile, which is not.
 */
object PrivateSession {
    enum class Action { SAVE, DELETE }

    /**
     * What to do with the saved list now. Nothing is ever saved without the lock, for a Guest, or without separate WebView profiles
     * (private cookies would then be the normal ones).
     */
    fun action(lockOn: Boolean, guest: Boolean, multiProfile: Boolean, privateTabs: Int, onClose: PrivateLock.OnClose): Action =
        if (lockOn && onClose.savesTabs && !guest && multiProfile && privateTabs > 0) Action.SAVE else Action.DELETE

    /** At start, before any page: true keeps the private WebView profile (its cookies and storage), false deletes it. */
    fun keepsData(lockOn: Boolean, multiProfile: Boolean, savedExists: Boolean, onClose: PrivateLock.OnClose): Boolean =
        lockOn && onClose.keepsSignIns && multiProfile && savedExists

    /** A saved session is brought back only for the profile that made it. Anything else is deleted with its data. */
    fun restores(lockOn: Boolean, guest: Boolean, multiProfile: Boolean, owner: String, activeProfile: String, onClose: PrivateLock.OnClose): Boolean =
        lockOn && onClose.savesTabs && !guest && multiProfile && owner == activeProfile

    /** The normal tab to show when the lock closes: the most recently used one still open. Null: open a new Start Page. */
    fun <T> tabAfterLock(recentFirst: List<T>, normal: List<T>): T? = recentFirst.firstOrNull { it in normal } ?: normal.lastOrNull()

    /** The pinned block first, after putting each tab of [back] (id to its old place among all tabs) back into [open]. */
    fun restoreOrder(open: List<Int>, back: List<Pair<Int, Int>>, pinned: Set<Int>): List<Int> {
        val all = open.toMutableList()
        back.sortedBy { it.second }.forEach { (id, position) -> all.add(position.coerceIn(0, all.size), id) }
        return all.filter { it in pinned } + all.filter { it !in pinned }
    }

    /** What reading the saved list gave. Only [Corrupt] may be deleted: [Unavailable] can work on a later try. */
    sealed interface Load {
        data class Loaded(val session: SavedPrivateSession) : Load
        /** The key is gone, or the file is not what it wrote: no later try can read it. */
        object Corrupt : Load
        /** The file or the key store could not be reached just now. */
        object Unavailable : Load
    }

    /** [read] gives the file's bytes; [key] gives the key, or null when there is no such key any more. Either may throw. */
    fun load(read: () -> ByteArray, key: () -> SecretKey?): Load = try {
        val sealed = read()
        val k = key()
        if (k == null) Load.Corrupt else decrypt(sealed, k)?.let { decode(it) }?.let { Load.Loaded(it) } ?: Load.Corrupt
    } catch (_: Exception) { Load.Unavailable }

    // ---- serialisation ----

    private const val FORMAT = 1
    private const val MAX_TABS = 500

    private fun DataOutputStream.text(s: String) { val b = s.toByteArray(Charsets.UTF_8); writeInt(b.size); write(b) }
    private fun DataInputStream.text(): String {
        val n = readInt()
        require(n in 0..available())
        return String(ByteArray(n).also { readFully(it) }, Charsets.UTF_8)
    }
    private fun DataOutputStream.optional(s: String?) { writeBoolean(s != null); if (s != null) text(s) }
    private fun DataInputStream.optional(): String? = if (readBoolean()) text() else null

    fun encode(s: SavedPrivateSession): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { o ->
            o.writeByte(FORMAT); o.text(s.owner); o.writeInt(s.front); o.writeInt(s.tabs.size)
            for (t in s.tabs) {
                o.text(t.url); o.text(t.title); o.writeInt(t.position); o.writeBoolean(t.pinned); o.writeBoolean(t.muted)
                o.optional(t.workspace); o.optional(t.groupName); o.writeInt(t.groupColor)
            }
        }
        return bytes.toByteArray()
    }

    /** Null for anything this code did not write. */
    fun decode(b: ByteArray): SavedPrivateSession? = try {
        DataInputStream(ByteArrayInputStream(b)).use { i ->
            require(i.readByte().toInt() == FORMAT)
            val owner = i.text()
            val front = i.readInt()
            val n = i.readInt()
            require(n in 0..MAX_TABS)
            val tabs = List(n) { SavedPrivateTab(i.text(), i.text(), i.readInt(), i.readBoolean(), i.readBoolean(), i.optional(), i.optional(), i.readInt()) }
            require(i.available() == 0)
            SavedPrivateSession(owner, front, tabs)
        }
    } catch (_: Exception) { null }

    // ---- encryption: AES-256-GCM, a fresh IV each time. The key is the caller's (the Android Keystore on a device). ----

    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128

    /** `[IV length][IV][ciphertext and tag]`. The cipher picks the IV, as the Android Keystore requires. */
    fun seal(plain: ByteArray, key: SecretKey): ByteArray {
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key) }
        val out = c.doFinal(plain)
        return byteArrayOf(c.iv.size.toByte()) + c.iv + out
    }

    /** Null when [sealed] was changed, cut short, or made with another key. */
    fun open(sealed: ByteArray, key: SecretKey): ByteArray? = try { decrypt(sealed, key) } catch (_: Exception) { null }

    /** As [open], but a failure of the cipher or key store itself is thrown, not taken for bad data. */
    private fun decrypt(sealed: ByteArray, key: SecretKey): ByteArray? {
        val n = sealed.getOrNull(0)?.toInt() ?: return null
        if (n !in 12..16 || sealed.size <= 1 + n) return null
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 1, n)) }
        return try { c.doFinal(sealed, 1 + n, sealed.size - 1 - n) } catch (_: AEADBadTagException) { null }
    }
}
