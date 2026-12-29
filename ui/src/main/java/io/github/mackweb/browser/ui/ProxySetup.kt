package io.github.mackweb.browser.ui

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.text.InputType
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import io.github.mackweb.browser.engine.BrowserEngine
import io.github.mackweb.browser.engine.NetRoute
import io.github.mackweb.browser.engine.Orbot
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

    /** Saves [proxy] as the one in use and puts it in force. */
    private fun use(context: Context, engine: BrowserEngine, proxy: ProxySettings) {
        // Written at once: a process that dies right after must not come back without the proxy.
        prefs(context).edit().putBoolean("on", true).putString("type", proxy.type.name)
            .putString("address", proxy.address).putString("bypass", proxy.bypass.joinToString(", ")).commit()
        apply(context, engine)
    }

    /**
     * Without Orbot, says so and offers its official page: Mack downloads and installs nothing. With it, the proxy is saved first,
     * so that nothing goes out directly while Orbot is still off, and then Orbot is opened.
     */
    private fun useOrbot(context: Context, kit: Kit, engine: BrowserEngine, openPage: (String) -> Unit, done: () -> Unit) {
        val orbot = context.packageManager.getLaunchIntentForPackage(Orbot.PACKAGE)
        if (orbot == null) {
            StyledDialog.show(context, kit, context.getString(R.string.proxy_orbot_missing_title), context.getString(R.string.proxy_orbot_missing),
                positive = context.getString(R.string.proxy_orbot_page)) { done(); openPage(Orbot.PAGE) }
            return
        }
        use(context, engine, Orbot.PROXY)
        done()
        Toast.makeText(context, context.getString(R.string.proxy_orbot_start), Toast.LENGTH_LONG).show()
        runCatching { context.startActivity(orbot.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun apply(context: Context, engine: BrowserEngine) {
        val (on, proxy) = start(context)
        engine.setProxy(on, proxy)
    }

    fun summary(context: Context): String {
        if (!on(context)) return context.getString(R.string.proxy_off_direct)
        val p = saved(context) ?: return context.getString(R.string.proxy_unreadable)
        return "${p.type.label} ${p.address}"
    }

    /** The card behind Settings, Proxy. [openPage] opens an address in a tab, [changed] redraws the row. */
    fun show(context: Context, kit: Kit, engine: BrowserEngine, openPage: (String) -> Unit, changed: () -> Unit) {
        val on = on(context)
        if (!engine.canUseProxy && !on) {
            StyledDialog.show(context, kit, context.getString(R.string.proxy_word), context.getString(R.string.proxy_webview_old), positive = context.getString(android.R.string.ok), negative = null) {}
            return
        }
        val (savedType, address, bypass) = typed(context)
        var type = savedType
        var dialog: Dialog? = null
        val (addressRow, addressField) = kit.field(context.getString(R.string.proxy_address), address, context.getString(R.string.proxy_address_hint))
        val (bypassRow, bypassField) = kit.field(context.getString(R.string.proxy_bypass), bypass, "router.lan, *.example.com")
        listOf(addressField, bypassField).forEach { it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
        val error = kit.text("", 12.5f, kit.danger)
        val form = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(kit.smallButton(context.getString(R.string.proxy_orbot_use), primary = true) {
                if (!engine.canUseProxy) error.text = context.getString(R.string.proxy_webview_none)
                else useOrbot(context, kit, engine, openPage) { dialog?.dismiss(); changed() }
            }.apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, kit.dp(48)) })
            addView(kit.text(context.getString(R.string.proxy_orbot_note), 12.5f, kit.mute).apply { setPadding(0, kit.dp(4), 0, kit.dp(14)) })
            addView(kit.segmented(ProxySettings.Type.entries.map { it.label }, type.ordinal) { type = ProxySettings.Type.entries[it] })
            addView(addressRow.apply { setPadding(0, kit.dp(12), 0, kit.dp(10)) })
            addView(bypassRow)
            addView(error)
            addView(kit.text(context.getString(R.string.proxy_note), 12.5f, kit.mute).apply { setPadding(0, kit.dp(6), 0, kit.dp(6)) })
            if (on) addView(kit.smallButton(context.getString(R.string.proxy_turn_off), danger = true) {
                prefs(context).edit().putBoolean("on", false).apply()
                apply(context, engine); dialog?.dismiss(); changed()
            }.apply { minHeight = kit.dp(48); layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, kit.dp(48)) })
        }
        dialog = StyledDialog.show(context, kit, context.getString(R.string.proxy_word), content = ScrollView(context).apply { addView(form) }, positive = context.getString(R.string.proxy_use), autoClose = false) {
            val parsed = ProxySettings.parse(type, addressField.text.toString(), bypassField.text.toString())
            val proxy = parsed.settings
            when {
                proxy == null -> error.text = parsed.error?.let { context.said(it) }
                !engine.canUseProxy -> error.text = context.getString(R.string.proxy_webview_none)
                else -> {
                    use(context, engine, proxy); dialog?.dismiss(); changed()
                }
            }
        }
    }
}
