package io.github.mackweb.browser.ui

import android.content.Context
import android.graphics.Color
import io.github.mackweb.browser.engine.Profiles
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom

/** The one Google account a profile can have. [sub] is Google's stable user id; it is empty only for accounts migrated from older builds. */
data class GoogleAccount(val sub: String, val email: String, val displayName: String, val photoUrl: String?)

data class UserProfile(val id: String, val name: String, val color: Int, val account: GoogleAccount? = null)

sealed interface BindResult {
    data object Bound : BindResult
    data object UnknownProfile : BindResult
    /** Another profile already uses this Google account. */
    data class Duplicate(val ownerName: String) : BindResult
}

/** Where the profile list lives. [write] must be all-or-nothing: a crash mid-write may never leave a half-written or empty list. */
interface ProfileStorage {
    fun read(): String?
    fun write(text: String)
}

/** `profiles.json` written to a temp file, flushed to disk, then renamed over the old one; the previous good copy is kept as `.bak`. */
class FileProfileStorage(private val file: File) : ProfileStorage {
    private val bak = File(file.path + ".bak")
    private val tmp = File(file.path + ".tmp")
    override fun read(): String? = listOf(file, bak).firstNotNullOfOrNull { f -> try { f.takeIf { it.isFile && it.length() > 0 }?.readText()?.takeIf { t -> JSONObject(t); true } } catch (_: Exception) { null } }
    override fun write(text: String) {
        FileOutputStream(tmp).use { it.write(text.toByteArray(Charsets.UTF_8)); it.fd.sync() }
        if (file.isFile) file.copyTo(bak, overwrite = true)
        if (!tmp.renameTo(file)) { file.delete(); check(tmp.renameTo(file)) { "could not replace ${file.name}" } }
    }
}

/** Old SharedPreferences data (`profiles` / `list` and `active`), read once to migrate. */
class LegacyProfiles(val listJson: String?, val active: String?)

/**
 * The single source of truth for profiles. Each profile is an isolated androidx.webkit engine profile (own cookies, storage, cache)
 * plus its own bookmarks, history, tabs and, optionally, one Google account. A Google account belongs to at most one profile.
 * Every change is written atomically ([ProfileStorage]); an account is only ever removed by [clearAccount], which logs why (never the address).
 */
class ProfileRepository(
    private val storage: ProfileStorage, private val avatarDir: File, legacy: LegacyProfiles? = null, private val log: (String) -> Unit = {},
) {
    var avatarChanged: (() -> Unit)? = null
    private val list = ArrayList<UserProfile>()

    var activeId: String = DEFAULT
        private set

    init {
        var active: String? = null
        val text = storage.read()
        if (text != null) {
            try {
                val o = JSONObject(text); active = o.optString("active").ifEmpty { null }
                val a = o.getJSONArray("profiles")
                for (i in 0 until a.length()) a.getJSONObject(i).let { p -> list += UserProfile(p.getString("id"), p.getString("n"), p.getInt("c"), p.optJSONObject("a")?.let(::account)) }
            } catch (e: Exception) { list.clear(); log("profiles.json unreadable (${e.javaClass.simpleName})") }
        } else if (legacy != null) {
            active = legacy.active
            try {
                val a = JSONArray(legacy.listJson ?: "[]")
                for (i in 0 until a.length()) a.getJSONObject(i).let { o ->
                    // Only Google accounts carry over; other providers are no longer part of profiles.
                    val acct = o.optJSONObject("a")?.takeIf { it.optString("p") == "Google" }?.let { GoogleAccount("", it.getString("e"), it.getString("n"), null) }
                    list += UserProfile(o.getString("id"), o.getString("n"), o.getInt("c"), acct)
                }
            } catch (_: Exception) { list.clear() }
            if (list.isNotEmpty()) log("migrated ${list.size} profiles from old storage")
        }
        if (list.none { it.id == DEFAULT }) list.add(0, UserProfile(DEFAULT, "Personal", COLORS[0]))
        activeId = active?.takeIf { id -> id != GUEST && list.any { it.id == id } } ?: DEFAULT
        if (text == null) save()
    }

    private fun account(o: JSONObject) = GoogleAccount(o.optString("s"), o.getString("e"), o.optString("n"), o.optString("p").ifEmpty { null })

    val isGuest get() = activeId == GUEST
    fun all(): List<UserProfile> = list.toList()
    fun get(id: String): UserProfile? = list.firstOrNull { it.id == id }
    val active: UserProfile get() = if (isGuest) UserProfile(GUEST, "Guest", Color.parseColor("#FF6B7280")) else list.first { it.id == activeId }

    fun avatarFile(id: String) = File(avatarDir, "avatar_$id.img")

    /** Name of the engine profile that backs [id]. */
    fun engineProfile(id: String = activeId) = when (id) { DEFAULT -> Profiles.DEFAULT; GUEST -> Profiles.PRIVATE; else -> "p_$id" }

    /** SharedPreferences name for per-profile data (bookmarks, history, session). Default keeps its original names. */
    fun suffix(id: String = activeId) = if (id == DEFAULT) "" else "_$id"

    /** The profile that was active when the Guest session began, so leaving Guest returns to it. Not saved: a restart ends Guest anyway. */
    var previousProfileId: String? = null
        private set

    fun activate(id: String) {
        if (id == GUEST && activeId != GUEST) previousProfileId = activeId
        activeId = id; if (id != GUEST) save()
    }

    /** Where leaving Guest goes: the profile Guest started from, or the first profile if that one was deleted meanwhile. */
    fun leaveGuestTarget(): String = previousProfileId?.takeIf { get(it) != null } ?: list.first().id

    fun add(name: String): UserProfile {
        val bytes = ByteArray(4).also { SecureRandom().nextBytes(it) }
        val id = bytes.joinToString("") { "%02x".format(it) }
        val p = UserProfile(id, cleanName(name).ifEmpty { "Profile ${list.size + 1}" }, COLORS[list.size % COLORS.size])
        list += p; save(); return p
    }

    /** False (nothing changed) when [name] is empty or the profile is unknown. */
    fun rename(id: String, name: String): Boolean {
        val n = cleanName(name); val i = indexOf(id)
        if (n.isEmpty() || i < 0) return false
        list[i] = list[i].copy(name = n); save(); return true
    }

    fun setColor(id: String, color: Int) { val i = indexOf(id); if (i >= 0) { list[i] = list[i].copy(color = color); save() } }

    /** The profile (other than [except]) already signed in as [email], or null. */
    fun profileForEmail(email: String, except: String? = null): UserProfile? =
        if (email.isBlank()) null else list.firstOrNull { it.id != except && it.account?.email.equals(email, true) }

    fun bindAccount(id: String, a: GoogleAccount): BindResult {
        val i = indexOf(id); if (i < 0) return BindResult.UnknownProfile
        profileForEmail(a.email, id)?.let { return BindResult.Duplicate(it.name) }
        val cur = list[i]
        list[i] = cur.copy(account = a, name = if (cur.account == null && cur.name.startsWith("Profile ") && a.displayName.isNotBlank()) cleanName(a.displayName) else cur.name)
        save(); return BindResult.Bound
    }

    /** Keeps the account but updates its photo link. */
    fun setPhotoUrl(id: String, url: String?) { val i = indexOf(id); val a = list.getOrNull(i)?.account ?: return; list[i] = list[i].copy(account = a.copy(photoUrl = url)); save() }

    /** The only way an account leaves a profile. [reason] goes to the log; the address never does. */
    fun clearAccount(id: String, reason: String) {
        val i = indexOf(id); if (i < 0 || list[i].account == null) return
        log("account cleared on profile ${id.take(4)}: $reason")
        list[i] = list[i].copy(account = null); avatarFile(id).delete(); save(); avatarChanged?.invoke()
    }

    /** False when [id] is the default profile or the last one. */
    fun canRemove(id: String) = id != DEFAULT && list.size > 1 && indexOf(id) >= 0

    fun remove(id: String): Boolean {
        if (!canRemove(id)) return false
        list.removeAll { it.id == id }; avatarFile(id).delete(); save(); return true
    }

    private fun indexOf(id: String) = list.indexOfFirst { it.id == id }
    private fun cleanName(n: String) = n.trim().take(24)

    private fun save() {
        val a = JSONArray()
        list.forEach { p ->
            a.put(JSONObject().put("id", p.id).put("n", p.name).put("c", p.color).also { o ->
                p.account?.let { ac -> o.put("a", JSONObject().put("s", ac.sub).put("e", ac.email).put("n", ac.displayName).also { j -> ac.photoUrl?.let { j.put("p", it) } }) }
            })
        }
        try { storage.write(JSONObject().put("v", 2).put("active", activeId.takeUnless { it == GUEST } ?: DEFAULT).put("profiles", a).toString()) }
        catch (e: Exception) { log("saving profiles failed (${e.javaClass.simpleName})") }
    }

    companion object {
        const val DEFAULT = "default"
        const val GUEST = "guest"
        val COLORS = listOf(0xFF2F6BFF.toInt(), 0xFF8B5CF6.toInt(), 0xFFE0561F.toInt(), 0xFF0E9AA7.toInt(), 0xFFC2417A.toInt(), 0xFF5B8A1D.toInt())

        /** The app's repository: `filesDir/profiles.json`, migrating the old `profiles` preferences the first time. */
        fun of(context: Context): ProfileRepository {
            val old = context.getSharedPreferences("profiles", Context.MODE_PRIVATE)
            return ProfileRepository(FileProfileStorage(File(context.filesDir, "profiles.json")), context.filesDir,
                LegacyProfiles(old.getString("list", null), old.getString("active", null))) { android.util.Log.i("Profiles", it) }
        }
    }
}
