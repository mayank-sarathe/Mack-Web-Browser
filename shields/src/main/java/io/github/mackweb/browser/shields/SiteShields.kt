package io.github.mackweb.browser.shields

import android.content.Context
import io.github.mackweb.browser.engine.CookieBanners
import io.github.mackweb.browser.engine.RequestFilter
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Per-site modes, kept in app-private preferences. Private tabs read it but the UI does not write for them. */
class SiteShields(private val context: Context) {
    private var prefs = context.getSharedPreferences("shields", Context.MODE_PRIVATE)
    private val modes = ConcurrentHashMap<String, ShieldsMode>()

    private var def: ShieldsMode = ShieldsMode.STANDARD
    private val cookieSites = ConcurrentHashMap<String, Boolean>()
    @Volatile private var cookieGlobal: Boolean? = null

    /** Called after any mode change or profile load (the filter turns Maximum's engine on or off from it). */
    @Volatile var onChanged: (() -> Unit)? = null

    /** True when the default or any per-site mode is Maximum. */
    fun usesMaximum(): Boolean = def == ShieldsMode.MAXIMUM || modes.values.any { it == ShieldsMode.MAXIMUM }

    /** Switches to another profile's modes. [suffix] is "" for the default profile, "_<id>" for others. */
    fun load(suffix: String) {
        prefs = context.getSharedPreferences("shields$suffix", Context.MODE_PRIVATE)
        modes.clear()
        try { JSONObject(prefs.getString("sites", "{}")).let { j -> j.keys().forEach { k -> modes[k] = ShieldsMode.parse(j.getString(k)) } } } catch (_: Exception) {}
        def = ShieldsMode.parse(prefs.getString("default", null))
        cookieSites.clear()
        try { JSONObject(prefs.getString("cookie_sites", "{}")).let { j -> j.keys().forEach { k -> cookieSites[k] = j.getBoolean(k) } } } catch (_: Exception) {}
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

    fun modeFor(host: String): ShieldsMode = modes[host.lowercase()] ?: defaultMode

    /** Forget everything in the currently loaded profile scope (used for the guest session). */
    fun clearAll() { modes.clear(); def = ShieldsMode.STANDARD; cookieSites.clear(); cookieGlobal = null; prefs.edit().clear().apply() }

    /** Drops the per-site modes and cookie-banner switches of the hosts [gone] answers true for. */
    fun forget(gone: (String) -> Boolean) {
        modes.keys.filter(gone).toList().forEach { setMode(it, defaultMode) }
        val switched = cookieSites.keys.filter(gone)
        if (switched.isEmpty()) return
        switched.forEach { cookieSites.remove(it) }
        val j = JSONObject(); cookieSites.forEach { (k, v) -> j.put(k, v) }
        prefs.edit().putString("cookie_sites", j.toString()).apply()
    }

    fun setMode(host: String, mode: ShieldsMode) {
        val h = host.lowercase()
        if (mode == defaultMode) modes.remove(h) else modes[h] = mode
        val j = JSONObject(); modes.forEach { (k, v) -> j.put(k, v.name) }
        prefs.edit().putString("sites", j.toString()).apply()
        onChanged?.invoke()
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
    fun hidesCookieBanners(host: String, mode: ShieldsMode = modeFor(host), protectedHost: Boolean = false): Boolean =
        CookieBanners.hides(mode != ShieldsMode.OFF, mode.strictLike, cookieGlobal, cookieSites[host.lowercase()], protectedHost)

    /** The per-site switch. */
    fun setCookieBanners(host: String, hide: Boolean) {
        val h = host.lowercase()
        val own = CookieBanners.override(hide, cookieGlobal ?: modeFor(h).strictLike)
        if (own == null) cookieSites.remove(h) else cookieSites[h] = own
        val j = JSONObject(); cookieSites.forEach { (k, v) -> j.put(k, v) }
        prefs.edit().putString("cookie_sites", j.toString()).apply()
        onChanged?.invoke()
    }

    /** True when the cookie lists are worth downloading and compiling for this profile. */
    fun usesCookieBanners(): Boolean = CookieBanners.wanted(def.strictLike, cookieGlobal, cookieSites.values, modes.values.any { it.strictLike })
}
