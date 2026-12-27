package io.github.mackweb.browser.shields

import android.content.Context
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
    fun clearAll() { modes.clear(); def = ShieldsMode.STANDARD; prefs.edit().clear().apply() }

    /** Drops the per-site modes of the hosts [gone] answers true for. */
    fun forget(gone: (String) -> Boolean) { modes.keys.filter(gone).toList().forEach { setMode(it, defaultMode) } }

    fun setMode(host: String, mode: ShieldsMode) {
        val h = host.lowercase()
        if (mode == defaultMode) modes.remove(h) else modes[h] = mode
        val j = JSONObject(); modes.forEach { (k, v) -> j.put(k, v.name) }
        prefs.edit().putString("sites", j.toString()).apply()
        onChanged?.invoke()
    }
}
