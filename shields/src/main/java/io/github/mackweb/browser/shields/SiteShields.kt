package io.github.mackweb.browser.shields

import android.content.Context
import io.github.mackweb.browser.engine.CookieBanners
import io.github.mackweb.browser.engine.HostChoices
import io.github.mackweb.browser.engine.RequestFilter
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger

/**
 * Per-site modes and cookie-banner switches, kept in app-private preferences. Private tabs start from them, and what a private tab
 * changes (`private = true`) stays in memory: until Mack closes or the profile changes.
 */
class SiteShields(private val context: Context) {
    private var prefs = context.getSharedPreferences("shields", Context.MODE_PRIVATE)
    private val modes = HostChoices<ShieldsMode>()

    private var def: ShieldsMode = ShieldsMode.STANDARD
    private val cookieSites = HostChoices<Boolean>()
    @Volatile private var cookieGlobal: Boolean? = null

    /** Called after any mode change or profile load (the filter turns Maximum's engine on or off from it). */
    @Volatile var onChanged: (() -> Unit)? = null

    /** True when the default or any per-site mode is Maximum. */
    fun usesMaximum(): Boolean = def == ShieldsMode.MAXIMUM || modes.values().any { it == ShieldsMode.MAXIMUM }

    /** Switches to another profile's modes. [suffix] is "" for the default profile, "_<id>" for others. */
    fun load(suffix: String) {
        prefs = context.getSharedPreferences("shields$suffix", Context.MODE_PRIVATE)
        modes.clear()
        try { JSONObject(prefs.getString("sites", "{}")).let { j -> j.keys().forEach { k -> modes.saved[k] = ShieldsMode.parse(j.getString(k)) } } } catch (_: Exception) {}
        def = ShieldsMode.parse(prefs.getString("default", null))
        cookieSites.clear()
        try { JSONObject(prefs.getString("cookie_sites", "{}")).let { j -> j.keys().forEach { k -> cookieSites.saved[k] = j.getBoolean(k) } } } catch (_: Exception) {}
        cookieGlobal = if (prefs.contains("cookie_global")) prefs.getBoolean("cookie_global", false) else null
        onChanged?.invoke()
    }

    var defaultMode: ShieldsMode
        get() = def
        set(v) { def = v; prefs.edit().putString("default", v.name).apply(); onChanged?.invoke() }

    /** Let sign-in scripts and OAuth pages through even in Strict mode (see [SsoAllowlist]). On by default. */
    var ssoProtection: Boolean
        get() = prefs.getBoolean("sso_protection", true)
        set(v) { prefs.edit().putBoolean("sso_protection", v).apply() }

    /** Allow third-party cookies on sign-in and meeting origins in Strict mode. On by default. */
    var ssoCookies: Boolean
        get() = prefs.getBoolean("sso_cookies", true)
        set(v) { prefs.edit().putBoolean("sso_cookies", v).apply() }

    init { load("") }

    fun modeFor(host: String, private: Boolean = false): ShieldsMode = modes.get(host.lowercase(), private) ?: defaultMode

    /** Forget everything in the currently loaded profile scope (used for the guest session). */
    fun clearAll() { modes.clear(); def = ShieldsMode.STANDARD; cookieSites.clear(); cookieGlobal = null; prefs.edit().clear().apply() }

    /** Drops the per-site modes and cookie-banner switches of the hosts [gone] answers true for. */
    fun forget(gone: (String) -> Boolean) {
        val moded = modes.hosts().filter(gone)
        if (moded.isNotEmpty()) { moded.forEach { modes.remove(it) }; saveModes(); onChanged?.invoke() }
        val switched = cookieSites.hosts().filter(gone)
        if (switched.isEmpty()) return
        switched.forEach { cookieSites.remove(it) }
        val j = JSONObject(); cookieSites.saved.forEach { (k, v) -> j.put(k, v) }
        prefs.edit().putString("cookie_sites", j.toString()).apply()
    }

    fun setMode(host: String, mode: ShieldsMode, private: Boolean = false) {
        modes.set(host.lowercase(), mode, defaultMode, private)
        if (!private) saveModes()
        onChanged?.invoke()
    }

    private fun saveModes() {
        val j = JSONObject(); modes.saved.forEach { (k, v) -> j.put(k, v.name) }
        prefs.edit().putString("sites", j.toString()).apply()
    }

    /** The global cookie-banner switch as shown in Settings: the stored choice, else what the default level gives. */
    var cookieBanners: Boolean
        get() = cookieGlobal ?: defaultMode.strictLike
        set(v) {
            cookieGlobal = CookieBanners.override(v, defaultMode.strictLike)
            cookieGlobal.let { g -> prefs.edit().also { if (g == null) it.remove("cookie_global") else it.putBoolean("cookie_global", g) }.apply() }
            onChanged?.invoke()
        }

    /** Whether cookie banners are hidden on [host] while Shields are at [mode]. [protectedHost]: sign-in, payment or meeting page. */
    fun hidesCookieBanners(host: String, mode: ShieldsMode? = null, protectedHost: Boolean = false, private: Boolean = false): Boolean {
        val m = mode ?: modeFor(host, private)
        return CookieBanners.hides(m != ShieldsMode.OFF, m.strictLike, cookieGlobal, cookieSites.get(host.lowercase(), private), protectedHost)
    }

    /** The per-site switch. */
    fun setCookieBanners(host: String, hide: Boolean, private: Boolean = false) {
        val h = host.lowercase()
        cookieSites.set(h, hide, cookieGlobal ?: modeFor(h, private).strictLike, private)
        if (!private) {
            val j = JSONObject(); cookieSites.saved.forEach { (k, v) -> j.put(k, v) }
            prefs.edit().putString("cookie_sites", j.toString()).apply()
        }
        onChanged?.invoke()
    }

    /** True when the cookie lists are worth downloading and compiling for this profile. */
    fun usesCookieBanners(): Boolean = CookieBanners.wanted(def.strictLike, cookieGlobal, cookieSites.values(), modes.values().any { it.strictLike })
}
