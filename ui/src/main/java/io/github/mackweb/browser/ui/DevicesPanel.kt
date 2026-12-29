package io.github.mackweb.browser.ui

import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout

/** The other devices' open tabs and, where they share it, their history. */
class DevicesPanel(private val env: PanelEnv, private val sync: () -> DeviceSync, private val openSettings: () -> Unit) : SidebarPanel {
    override val id = "devices"; override val label get() = env.context.getString(R.string.devices_word); override val icon = "device"; override val searchHint: String? get() = env.context.getString(R.string.search_devices)
    private val k = PanelKit(env)
    private val kit get() = env.theme.kit
    private fun dp(v: Int) = k.dp(v)
    /** The devices whose history is opened out. */
    private val showing = HashSet<String>()

    override fun render(body: LinearLayout, query: String) {
        val s = sync()
        if (!s.enabled) {
            k.emptyState(body, "device", env.context.getString(R.string.your_other_devices), if (s.available) env.context.getString(R.string.setup_sync_hint) else env.context.getString(R.string.sign_in_sync_hint))
            body.addView(kit.smallButton(env.context.getString(R.string.open_settings), primary = true) { env.sidebar().hide(); openSettings() }, LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return
        }
        s.onOpen() // at most once a minute; it draws the panel again when done
        val top = LinearLayout(env.context)
        top.addView(kit.text(s.status(), 12f, kit.mute), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        top.addView(kit.smallButton(env.context.getString(R.string.refresh)) { s.syncNow { ok, m -> if (!ok) env.toast(env.context.accountMessage(m)) } }, LinearLayout.LayoutParams(WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        body.addView(top)
        val devices = s.others ?: return
        if (devices.isEmpty()) { k.emptyState(body, "device", env.context.getString(R.string.no_other_device), env.context.getString(R.string.setup_on_other)); return }
        for (d in devices) {
            body.addView(kit.section(d.name))
            val tabs = d.tabs.filter { k.matches(query, it.title, it.url) }
            if (tabs.isEmpty()) body.addView(kit.text(if (query.isEmpty()) env.context.getString(R.string.no_open_tabs) else env.context.getString(R.string.no_matching_tabs), 12.5f, kit.mute).apply { setPaddingRelative(dp(4), 0, 0, dp(6)) })
            else k.listCard(body, tabs) { k.pageRow(it.title, it.url, null, null) }
            val row = LinearLayout(env.context).apply { setPadding(0, dp(6), 0, 0) }
            fun add(label: String, danger: Boolean = false, action: () -> Unit) =
                row.addView(kit.smallButton(label, danger = danger) { action() }, LinearLayout.LayoutParams(WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
            val history = d.history
            if (history != null) add(if (d.id in showing) env.context.getString(R.string.hide_history) else env.context.getString(R.string.history)) { if (!showing.remove(d.id)) showing += d.id; env.sidebar().render() }
            add(env.context.getString(R.string.remove), danger = true) { s.confirmRemove(d) }
            body.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            if (history != null && (d.id in showing || query.isNotEmpty())) {
                val pages = history.asSequence().filter { k.matches(query, it.title, it.url) }.take(SHOWN).toList()
                if (pages.isNotEmpty()) k.listCard(body, pages) { k.pageRow(it.title, it.url, null, null) }
            }
        }
    }

    private companion object { const val SHOWN = 100 }
}
