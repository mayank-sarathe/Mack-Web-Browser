package io.github.mackdex.browser.ui

import android.content.Context
import android.graphics.Color
import io.github.mackdex.browser.engine.Profiles
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

data class Account(val provider: String, val name: String, val email: String)

data class UserProfile(val id: String, val name: String, val color: Int, val account: Account? = null)

/**
 * Local profiles. Each one is an isolated `androidx.webkit` profile (own cookies, storage, cache) plus its own bookmarks,
 * history, downloads list and open tabs. Nothing is synced anywhere. Guest is an in-memory session on the private engine profile.
 */
class ProfileBook(private val context: Context) {
    var avatarChanged: (() -> Unit)? = null
    fun avatarFile(id: String) = java.io.File(context.filesDir, "avatar_$id.img")
    fun setAccount(id: String, a: Account?) {
        val i = list.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return
        list[i] = list[i].copy(account = a, name = if (a != null && list[i].account == null && list[i].name.startsWith("Profile ")) a.name.take(24) else list[i].name); save()
    }
    /** The profile (other than [except]) already signed in as [email] with [provider], or null. One account belongs to one profile. */
    fun profileForAccount(provider: String, email: String, except: String? = null): UserProfile? =
        if (email.isBlank()) null else list.firstOrNull { it.id != except && it.account?.let { a -> a.provider == provider && a.email.equals(email, true) } == true }

    private val prefs = context.getSharedPreferences("profiles", Context.MODE_PRIVATE)
    private val list = ArrayList<UserProfile>()

    init {
        try {
            val a = JSONArray(prefs.getString("list", "[]"))
            for (i in 0 until a.length()) a.getJSONObject(i).let { o -> list += UserProfile(o.getString("id"), o.getString("n"), o.getInt("c"), o.optJSONObject("a")?.let { Account(it.getString("p"), it.getString("n"), it.getString("e")) }) }
        } catch (_: Exception) { list.clear() }
        if (list.none { it.id == DEFAULT }) list.add(0, UserProfile(DEFAULT, "Personal", COLORS[0]))
    }

    var activeId: String = prefs.getString("active", DEFAULT).orEmpty().let { id -> if (id == GUEST || list.none { it.id == id }) DEFAULT else id }
        private set

    val isGuest get() = activeId == GUEST
    fun all(): List<UserProfile> = list.toList()
    val active: UserProfile get() = if (isGuest) UserProfile(GUEST, "Guest", Color.parseColor("#FF6B7280")) else list.first { it.id == activeId }

    /** Name of the engine profile that backs [id]. */
    fun engineProfile(id: String = activeId) = when (id) { DEFAULT -> Profiles.DEFAULT; GUEST -> Profiles.PRIVATE; else -> "p_$id" }

    fun activate(id: String) { activeId = id; if (id != GUEST) prefs.edit().putString("active", id).apply() }

    fun add(name: String): UserProfile {
        val bytes = ByteArray(4).also { SecureRandom().nextBytes(it) }
        val id = bytes.joinToString("") { "%02x".format(it) }
        val p = UserProfile(id, name.trim().ifEmpty { "Profile ${list.size + 1}" }.take(24), COLORS[list.size % COLORS.size])
        list += p; save(); return p
    }

    fun rename(id: String, name: String) {
        val i = list.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return
        list[i] = list[i].copy(name = name.trim().ifEmpty { list[i].name }.take(24)); save()
    }

    fun setColor(id: String, color: Int) {
        val i = list.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return
        list[i] = list[i].copy(color = color); save()
    }

    fun remove(id: String) { if (id != DEFAULT) { list.removeAll { it.id == id }; avatarFile(id).delete(); save() } }

    /** SharedPreferences name for per-profile data (bookmarks, history, session). Default keeps its original names. */
    fun suffix(id: String = activeId) = if (id == DEFAULT) "" else "_$id"

    private fun save() {
        val a = JSONArray(); list.forEach { a.put(JSONObject().put("id", it.id).put("n", it.name).put("c", it.color).also { o -> it.account?.let { ac -> o.put("a", JSONObject().put("p", ac.provider).put("n", ac.name).put("e", ac.email)) } }) }
        prefs.edit().putString("list", a.toString()).apply()
    }

    companion object {
        const val DEFAULT = "default"
        const val GUEST = "guest"
        val COLORS = listOf(0xFF2F6BFF.toInt(), 0xFF8B5CF6.toInt(), 0xFFE0561F.toInt(), 0xFF0E9AA7.toInt(), 0xFFC2417A.toInt(), 0xFF5B8A1D.toInt())
    }
}
