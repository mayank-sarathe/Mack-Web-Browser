package io.github.mackweb.browser.shields

import android.content.Context
import io.github.mackweb.browser.engine.CookieBanners
import io.github.mackweb.browser.engine.Fingerprint
import io.github.mackweb.browser.engine.HostChoices
import io.github.mackweb.browser.engine.RequestFilter
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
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
    private val fpSites = ConcurrentHashMap<String, Boolean>()
    private val fpPrivateSites = ConcurrentHashMap<String, Boolean>() // private tabs: memory only
    private val fpKeys = ConcurrentHashMap<String, IntArray>() // this run's noise secret, per profile and for private tabs
    private val cookieAllowedSites = HostChoices<Boolean>() // "Allow third-party cookies" on this site
    @Volatile private var fpGlobal = false
    private var suffix = ""
    private val fpRevision = AtomicInteger()
    private val fpScripts = ConcurrentHashMap<Boolean, Pair<Int, String>>()

    /** Called after any mode change or profile load (the filter turns Maximum's engine on or off from it). */
    @Volatile var onChanged: (() -> Unit)? = null

    /** True when the default or any per-site mode is Maximum. */
    fun usesMaximum(): Boolean = def == ShieldsMode.MAXIMUM || modes.values().any { it == ShieldsMode.MAXIMUM }

    /** Switches to another profile's modes. [suffix] is "" for the default profile, "_<id>" for others. */
    fun load(suffix: String) {
        prefs = context.getSharedPreferences("shields$suffix", Context.MODE_PRIVATE)
        this.suffix = suffix
        modes.clear()
        try { JSONObject(prefs.getString("sites", "{}")).let { j -> j.keys().forEach { k -> modes.saved[k] = ShieldsMode.parse(j.getString(k)) } } } catch (_: Exception) {}
        def = ShieldsMode.parse(prefs.getString("default", null))
        cookieSites.clear()
        try { JSONObject(prefs.getString("cookie_sites", "{}")).let { j -> j.keys().forEach { k -> cookieSites.saved[k] = j.getBoolean(k) } } } catch (_: Exception) {}
        cookieGlobal = if (prefs.contains("cookie_global")) prefs.getBoolean("cookie_global", false) else null
        fpSites.clear(); fpPrivateSites.clear()
        try { JSONObject(prefs.getString("fp_sites", "{}")).let { j -> j.keys().forEach { k -> fpSites[k] = j.getBoolean(k) } } } catch (_: Exception) {}
        fpGlobal = prefs.getBoolean("fp_global", false)
        cookieAllowedSites.clear()
        try { JSONObject(prefs.getString("tp_sites", "{}")).let { j -> j.keys().forEach { k -> cookieAllowedSites.saved[k] = j.getBoolean(k) } } } catch (_: Exception) {}
        fpRevision.incrementAndGet()
        onChanged?.invoke()
    }

    var defaultMode: ShieldsMode
        get() = def
        set(v) { def = v; fpRevision.incrementAndGet(); prefs.edit().putString("default", v.name).apply(); onChanged?.invoke() }

    /** Let sign-in scripts and OAuth pages through even in Strict mode (see [SsoAllowlist]). On by default. */
    var ssoProtection: Boolean
        get() = prefs.getBoolean("sso_protection", true)
        set(v) { prefs.edit().putBoolean("sso_protection", v).apply() }

    /** "Block third-party cookies", in normal and private tabs. On by default. */
    var blockThirdPartyCookies: Boolean
        get() = prefs.getBoolean("block_3p", true)
        set(v) { prefs.edit().putBoolean("block_3p", v).apply() }

    fun thirdPartyAllowed(host: String, private: Boolean = false): Boolean = cookieAllowedSites.get(host.lowercase(), private) == true

    /** The per-site "Allow". From a private tab it is kept in memory only. */
    fun setThirdPartyAllowed(host: String, allow: Boolean, private: Boolean = false) {
        cookieAllowedSites.set(host.lowercase(), allow, false, private)
        if (!private) saveCookieAllowed()
    }

    private fun saveCookieAllowed() {
        val j = JSONObject(); cookieAllowedSites.saved.forEach { (k, v) -> j.put(k, v) }
        prefs.edit().putString("tp_sites", j.toString()).apply()
    }

    /** Allow third-party cookies on sign-in and meeting origins even while they are blocked. On by default. */
    var ssoCookies: Boolean
        get() = prefs.getBoolean("sso_cookies", true)
        set(v) { prefs.edit().putBoolean("sso_cookies", v).apply() }

    init { load("") }

    fun modeFor(host: String, private: Boolean = false): ShieldsMode = modes.get(host.lowercase(), private) ?: defaultMode

    /** Forget everything in the currently loaded profile scope (used for the guest session). */
    fun clearAll() { modes.clear(); def = ShieldsMode.STANDARD; cookieSites.clear(); cookieGlobal = null; fpSites.clear(); fpPrivateSites.clear(); fpGlobal = false; cookieAllowedSites.clear(); fpKeys.remove(suffix); fpRevision.incrementAndGet(); prefs.edit().clear().apply() }

    /** Drops the per-site modes, cookie-banner and fingerprinting switches of the hosts [gone] answers true for. */
    fun forget(gone: (String) -> Boolean) {
        val moded = modes.hosts().filter(gone)
        if (moded.isNotEmpty()) { moded.forEach { modes.remove(it) }; saveModes(); onChanged?.invoke() }
        fpPrivateSites.keys.removeAll { gone(it) }
        if (fpSites.keys.removeAll { gone(it) }) saveFingerprintSites()
        fpRevision.incrementAndGet()
        val allowed = cookieAllowedSites.hosts().filter(gone)
        if (allowed.isNotEmpty()) { allowed.forEach { cookieAllowedSites.remove(it) }; saveCookieAllowed() }
        val switched = cookieSites.hosts().filter(gone)
        if (switched.isEmpty()) return
        switched.forEach { cookieSites.remove(it) }
        val j = JSONObject(); cookieSites.saved.forEach { (k, v) -> j.put(k, v) }
        prefs.edit().putString("cookie_sites", j.toString()).apply()
    }

    fun setMode(host: String, mode: ShieldsMode, private: Boolean = false) {
        modes.set(host.lowercase(), mode, defaultMode, private)
        if (!private) saveModes()
        fpRevision.incrementAndGet()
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

    /** The global "Fingerprinting protection" switch of the profile, off until switched on. */
    var fingerprint: Boolean
        get() = fpGlobal
        set(v) { fpGlobal = v; fpRevision.incrementAndGet(); prefs.edit().putBoolean("fp_global", v).apply() }

    private fun fingerprintSwitch(host: String, isPrivate: Boolean): Boolean? = (if (isPrivate) fpPrivateSites[host] else null) ?: fpSites[host]

    /** Whether the page of [host] gets fingerprinting protection while Shields are at [mode]. */
    fun protectsFingerprint(host: String, isPrivate: Boolean, mode: ShieldsMode = modeFor(host, isPrivate)): Boolean =
        Fingerprint.protects(mode != ShieldsMode.OFF, fpGlobal, fingerprintSwitch(host.lowercase(), isPrivate), Fingerprint.exempt(host))

    /** The per-site switch. From a private tab it is kept in memory only. */
    fun setFingerprint(host: String, on: Boolean, isPrivate: Boolean) {
        val h = host.lowercase()
        if (isPrivate) fpPrivateSites[h] = on
        else { if (on == fpGlobal) fpSites.remove(h) else fpSites[h] = on; saveFingerprintSites() }
        fpRevision.incrementAndGet()
    }

    private fun saveFingerprintSites() {
        val j = JSONObject(); fpSites.forEach { (k, v) -> j.put(k, v) }
        prefs.edit().putString("fp_sites", j.toString()).apply()
    }

    /** The document-start script for normal or private tabs, "" when nothing is protected. Built again only after a change. */
    fun fingerprintScript(isPrivate: Boolean): String {
        val revision = fpRevision.get()
        fpScripts[isPrivate]?.let { if (it.first == revision) return it.second }
        val switches = HashMap<String, Boolean>(fpSites).apply { if (isPrivate) putAll(fpPrivateSites) }
        val rules = Fingerprint.rules(def != ShieldsMode.OFF, fpGlobal, modes.all(isPrivate).mapValues { it.value != ShieldsMode.OFF }, switches)
        val key = fpKeys.getOrPut(if (isPrivate) PRIVATE_KEY else suffix) { java.security.SecureRandom().let { r -> IntArray(5) { r.nextInt() } } }
        return Fingerprint.script(rules, key).also { fpScripts[isPrivate] = revision to it }
    }

    /** Private data was deleted: the private tabs' switches and noise secret go with it. */
    fun endPrivateSession() { fpPrivateSites.clear(); fpKeys.remove(PRIVATE_KEY); fpRevision.incrementAndGet() }

    /** True when the cookie lists are worth downloading and compiling for this profile. */
    fun usesCookieBanners(): Boolean = CookieBanners.wanted(def.strictLike, cookieGlobal, cookieSites.values(), modes.values().any { it.strictLike })

    private companion object { const val PRIVATE_KEY = " private" } // no profile suffix holds a space
}
