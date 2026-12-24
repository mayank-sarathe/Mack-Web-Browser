package io.github.mackweb.browser.ui

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import io.github.mackweb.browser.engine.DevLogic

/** The gear drawer: shortcuts, location override, throttling, device presets, ignore list, workspaces, experiments. */
class SettingsDrawer(private val c: DevCtx, private val host: DevHost) {
    private val kit get() = c.kit

    fun build(): View {
        val l = c.vlist()
        fun card(vararg rows: View) = kit.card().also { card -> rows.forEachIndexed { i, r -> if (i > 0) card.addView(kit.hairline(12)); card.addView(r) } }.also { l.addView(it, c.full().apply { setMargins(kit.dp(12), 0, kit.dp(12), 0) }) }

        l.addView(c.h("Shortcuts"))
        card(*listOf("Ctrl+Shift+I" to "Open or close developer tools", "Ctrl+Shift+C" to "Select an element on the page", "Ctrl+Shift+M" to "Device mode (responsive viewport)", "Ctrl+Enter" to "Run the Console input",
            "↑ / ↓" to "Console history", "Shift+Esc" to "Task manager", "Esc" to "Close developer tools").map { (k, v) -> c.kv(k, v) }.toTypedArray())

        l.addView(c.h("Location / sensors override"))
        val g = c.geo
        val latF = c.input("Latitude", g?.first?.toString().orEmpty()); val lngF = c.input("Longitude", g?.second?.toString().orEmpty()); val accF = c.input("Accuracy (m)", g?.third?.toString() ?: "10")
        val cities = listOf("Delhi" to (28.6139 to 77.2090), "London" to (51.5074 to -0.1278), "New York" to (40.7128 to -74.0060), "Tokyo" to (35.6762 to 139.6503), "Sydney" to (-33.8688 to 151.2093))
        l.addView(c.chips(cities.map { it.first }, -1) { i -> val p = cities[i].second; latF.setText(p.first.toString()); lngF.setText(p.second.toString()) })
        val fields = LinearLayout(c.context).apply { setPadding(kit.dp(12), 0, kit.dp(12), 0); addView(latF, c.weight()); addView(c.gap(6)); addView(lngF, c.weight()); addView(c.gap(6)); addView(accF, c.weight(.7f)) }
        l.addView(fields, c.full())
        val geoStatus = kit.text("", 12f)
        fun showGeoStatus() { val on = c.geo != null; geoStatus.text = if (on) "Override active: pages see this position" else "Off: pages see the real device location"; geoStatus.setTextColor(if (on) c.WARN else kit.mute) }
        showGeoStatus()
        l.addView(c.bar(kit.smallButton("Apply override", primary = true) {
            val la = latF.text.toString().toDoubleOrNull(); val lo = lngF.text.toString().toDoubleOrNull()
            if (la == null || lo == null || kotlin.math.abs(la) > 90 || kotlin.math.abs(lo) > 180) android.widget.Toast.makeText(c.context, "Enter a valid latitude and longitude", android.widget.Toast.LENGTH_SHORT).show()
            else { c.geo = Triple(la, lo, accF.text.toString().toDoubleOrNull() ?: 10.0); c.tab?.reload(); showGeoStatus(); host.docked(-1, -1) }
        }, c.gap(8), kit.smallButton("Clear") { c.geo = null; latF.setText(""); lngF.setText(""); c.tab?.reload(); showGeoStatus(); host.docked(-1, -1) }, c.gap(8), geoStatus))

        l.addView(c.h("Network throttling"))
        l.addView(c.chips(DevLogic.THROTTLES.map { it.label }, c.throttle) { c.throttle = it; host.docked(-1, -1) })
        l.addView(kit.text("Applies to fetch and XHR made by the page (delay and bandwidth). Offline makes them fail.", 11f, kit.faint).apply { setPadding(kit.dp(12), 0, kit.dp(12), 0) })

        l.addView(c.h("Devices"))
        val devBox = c.vlist(); l.addView(devBox, c.full())
        fun devs() { devBox.removeAllViews()
            val list = c.devices
            if (list.isEmpty()) devBox.addView(kit.text("No custom presets. Built-ins: Phone, Pixel, Tablet, MackDex, Desktop, Full HD.", 12f, kit.faint).apply { setPadding(kit.dp(12), 0, kit.dp(12), kit.dp(4)) })
            list.forEachIndexed { i, d -> devBox.addView(kit.row(kit.icon("device", kit.mute, 20), d.first, "${d.second} × ${d.third}", kit.smallButton("Remove", danger = true) { c.devices = c.devices.toMutableList().also { it.removeAt(i) }; devs() }).apply { minimumHeight = kit.dp(44) }) }
            val nf = c.input("Name"); val wf = c.input("Width"); val hf = c.input("Height")
            devBox.addView(LinearLayout(c.context).apply { setPadding(kit.dp(12), kit.dp(4), kit.dp(12), kit.dp(4)); gravity = Gravity.CENTER_VERTICAL; addView(nf, c.weight(1.4f)); addView(c.gap(6)); addView(wf, c.weight(.8f)); addView(c.gap(6)); addView(hf, c.weight(.8f)); addView(c.gap(6))
                addView(kit.smallButton("Add", primary = true) { val w = wf.text.toString().toIntOrNull(); val h = hf.text.toString().toIntOrNull(); if (nf.text.isNotBlank() && w != null && h != null && w in 200..4000 && h in 200..4000) { c.devices = c.devices + Triple(nf.text.toString().trim(), w, h); devs() } }) })
        }
        devs()

        l.addView(c.h("Ignore list"))
        val ig = c.input("One regular expression per line, e.g. analytics\\.js", c.ignore.joinToString("\n"), 5)
        l.addView(ig, c.full().apply { setMargins(kit.dp(12), 0, kit.dp(12), 0) })
        l.addView(c.bar(kit.smallButton("Save", primary = true) { c.ignore = ig.text.toString().split('\n') }, c.gap(8), kit.text("Matching Console lines and Network URLs are hidden.", 11.5f, kit.mute)))

        l.addView(c.h("Workspaces"))
        l.addView(kit.text("Mapping a local folder to the page (so edits save to disk) needs file-system access that Android's WebView does not offer. Use Remote DevTools from a computer for that.", 12f, kit.mute).apply { setPadding(kit.dp(12), 0, kit.dp(12), kit.dp(6)) })

        l.addView(c.h("Experiments"))
        card(kit.toggleRow("Verbose agent telemetry", "Logs agent installs into the Console", c.verbose, { c.verbose = it }), kit.toggleRow("Compact rows", "Tighter spacing in lists and panels", c.compact, { c.compact = it }))
        l.addView(View(c.context), LinearLayout.LayoutParams(1, kit.dp(24)))
        return c.scroll(l)
    }
}
