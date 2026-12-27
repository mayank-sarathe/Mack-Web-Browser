package io.github.mackweb.browser.ui

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Log
import io.github.mackweb.browser.engine.PasscodeHash
import io.github.mackweb.browser.engine.PrivateLock
import io.github.mackweb.browser.engine.PrivateSession
import io.github.mackweb.browser.engine.Profiles
import io.github.mackweb.browser.engine.SavedPrivateSession
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * The saved private tabs on the device: one AES-256-GCM file under a key that never leaves the Android Keystore, in the app's
 * no-backup directory. The rules and the format are [PrivateSession]'s.
 */
class PrivateSessionStore(context: Context, suffix: String) {
    private val file = AtomicFile(file(context, suffix))
    /** What the file holds, so an unchanged list is not encrypted and written again. */
    private var written: ByteArray? = null

    fun exists() = file.baseFile.exists()

    fun load(): PrivateSession.Load = PrivateSession.load({ file.readFully() }, { key(create = false) })
        .also { if (it !is PrivateSession.Load.Loaded) Log.w(TAG, "could not read the saved private tabs: ${it.javaClass.simpleName}") }

    fun write(session: SavedPrivateSession) {
        val plain = PrivateSession.encode(session)
        if (written?.contentEquals(plain) == true && exists()) return
        try {
            val sealed = PrivateSession.seal(plain, key(create = true)!!)
            val out = file.startWrite()
            try { out.write(sealed); file.finishWrite(out); written = plain } catch (e: Exception) { file.failWrite(out); throw e }
        } catch (e: Exception) {
            // The last good file stays; the next save tries again.
            written = null
            Log.w(TAG, "could not save the private tabs: ${e.javaClass.simpleName}")
        }
    }

    fun delete() { written = null; file.delete() }

    /** Null only when there is no key at all. A key that exists but cannot be had just now throws, and is never replaced. */
    private fun key(create: Boolean): SecretKey? {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        if (store.containsAlias(ALIAS)) return checkNotNull(store.getKey(ALIAS, null) as? SecretKey)
        if (!create) return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }

    companion object {
        private const val TAG = "MackPrivate"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val ALIAS = "mack_private_session"
        /** One file per Mack profile, named by its [ProfileRepository.suffix]. */
        private fun file(context: Context, suffix: String) = File(context.noBackupFilesDir, "private_tabs$suffix.bin")

        /** The suffixes of the profiles that have a saved list. */
        fun saved(context: Context): List<String> = context.noBackupFilesDir.list().orEmpty()
            .mapNotNull { Regex("private_tabs(_.+)?\\.bin(?:\\.new|\\.bak)?").matchEntire(it)?.groupValues?.get(1) }.distinct()

        fun privateProfile(suffix: String) = Profiles.privateFor(if (suffix.isEmpty()) Profiles.DEFAULT else "p_${suffix.drop(1)}")

        /** Asked before the engine exists: which private WebView profiles to keep at this start. Without separate profiles there are none. */
        fun keepsData(context: Context): Set<String> {
            val prefs = context.getSharedPreferences("browser", Context.MODE_PRIVATE)
            val lockOn = PasscodeHash.isValid(prefs.getString(PrefKeys.PRIVATE_LOCK_HASH, null))
            val onClose = PrivateLock.OnClose.of(prefs.getString(PrefKeys.PRIVATE_LOCK_ON_CLOSE, null))
            val kept = saved(context).filter { PrivateSession.keepsData(lockOn, multiProfile = true, savedExists = true, onClose = onClose) }
            // Tabs carried over a rebuilt activity, in the same run of the app, keep their data whatever the choice on close.
            return (kept + PrivateTabLock.carried()).map(::privateProfile).toSet()
        }
    }
}
