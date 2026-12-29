package io.github.mackweb.browser.ui

import android.app.Dialog
import android.content.Context
import android.text.InputType
import android.widget.LinearLayout
import android.widget.ScrollView
import io.github.mackweb.browser.engine.BrowserEngine
import io.github.mackweb.browser.engine.NetRoute
import io.github.mackweb.browser.engine.ProxySettings

/** The saved proxy, for the whole app: every profile, private tabs and Mack's own requests. */
object ProxyStore {
    private fun prefs(context: Context) = context.getSharedPreferences("proxy", Context.MODE_PRIVATE)

    fun on(context: Context) = prefs(context).getBoolean("on", false)

    private fun typed(context: Context): Triple<ProxySettings.Type, String, String> = prefs(context).let { p ->
        Triple(
            ProxySettings.Type.entries.firstOrNull { it.name == p.getString("type", null) } ?: ProxySettings.Type.HTTP,
            p.getString("address", "").orEmpty(), p.getString("bypass", "").orEmpty())
    }

    /** Null when nothing usable is saved: with the switch on, that lets nothing out. */
    fun saved(context: Context): ProxySettings? = typed(context).let { (type, address, bypass) -> ProxySettings.parse(type, address, bypass).settings }

    /** At process start, before anything connects: routes Mack's own requests. The WebView's override is the caller's. */
    fun start(context: Context): Pair<Boolean, ProxySettings?> {
        val on = on(context)
        val proxy = if (on) saved(context) else null
        NetRoute.use(on, proxy)
        return on to proxy
    }

    private fun apply(context: Context, engine: BrowserEngine) {
        val (on, proxy) = start(context)
        engine.setProxy(on, proxy)
    }

    fun summary(context: Context): String {
        if (!on(context)) return "Off. Connect directly."
        val p = saved(context) ?: return "The saved proxy cannot be read, so nothing loads. Open this to fix it."
        return "${p.type.label} ${p.address}"
    }

    /** The card behind Settings, Proxy. [changed] redraws the row. */
    fun show(context: Context, kit: Kit, engine: BrowserEngine, changed: () -> Unit) {
        val on = on(context)
        if (!engine.canUseProxy && !on) {
            StyledDialog.show(context, kit, "Proxy", "This Android System WebView cannot use a proxy. Update it, then try again.", positive = "OK", negative = null) {}
            return
        }
        val (savedType, address, bypass) = typed(context)
        var type = savedType
        var dialog: Dialog? = null
        val (addressRow, addressField) = kit.field("Address", address, "host:port, for example 192.168.1.10:8080")
        val (bypassRow, bypassField) = kit.field("Connect directly to (optional)", bypass, "router.lan, *.example.com")
        listOf(addressField, bypassField).forEach { it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
        val error = kit.text("", 12.5f, kit.danger)
        val form = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(kit.segmented(ProxySettings.Type.entries.map { it.label }, type.ordinal) { type = ProxySettings.Type.entries[it] })
            addView(addressRow.apply { setPadding(0, kit.dp(12), 0, kit.dp(10)) })
            addView(bypassRow)
            addView(error)
            addView(kit.text(NOTE, 12.5f, kit.mute).apply { setPadding(0, kit.dp(6), 0, kit.dp(6)) })
            if (on) addView(kit.smallButton("Turn the proxy off", danger = true) {
                prefs(context).edit().putBoolean("on", false).apply()
                apply(context, engine); dialog?.dismiss(); changed()
            }.apply { minHeight = kit.dp(48); layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, kit.dp(48)) })
        }
        dialog = StyledDialog.show(context, kit, "Proxy", content = ScrollView(context).apply { addView(form) }, positive = "Use proxy", autoClose = false) {
            val parsed = ProxySettings.parse(type, addressField.text.toString(), bypassField.text.toString())
            val proxy = parsed.settings
            when {
                proxy == null -> error.text = parsed.error?.let { context.said(it) }
                !engine.canUseProxy -> error.text = "This Android System WebView cannot use a proxy."
                else -> {
                    // Written at once: a process that dies right after must not come back without the proxy.
                    prefs(context).edit().putBoolean("on", true).putString("type", proxy.type.name)
                        .putString("address", proxy.address).putString("bypass", proxy.bypass.joinToString(", ")).commit()
                    apply(context, engine); dialog?.dismiss(); changed()
                }
            }
        }
    }

    private const val NOTE = "Used by every profile and by private tabs. If it cannot be reached, pages do not load; Mack does not fall back to a direct connection.\n\n" +
        "This is not a VPN. Other apps are not affected. Calls and screen sharing in a page (WebRTC) can still show your real address. " +
        "Google sign-in, voice search and Safe Browsing go through Android, outside the proxy. Proxies that need a password are not supported.\n\n" +
        "While it is on, userscripts cannot make their own requests or be installed. With an HTTPS proxy only web pages work: downloads, " +
        "updates, filter lists, usage counts, icons, search suggestions, translation models and sync are stopped. Reload pages that were already open."
}
