package io.github.mackdex.browser.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import io.github.mackdex.browser.engine.EngineTab

/** Responsive viewport: shows the page at a chosen CSS size, scaled to fit, with rotate, DPR and user-agent presets. */
class DeviceMode(private val context: Context, private var kit: Kit, private val ctx: () -> DevCtx, private val tab: () -> EngineTab?, private val changed: () -> Unit) {
    class Preset(val name: String, val w: Int, val h: Int, val dpr: Float, val mobile: Boolean)
    private val builtIn = listOf(Preset("Phone 390×844", 390, 844, 3f, true), Preset("Pixel 412×915", 412, 915, 2.6f, true), Preset("Tablet 768×1024", 768, 1024, 2f, true),
        Preset("MackDex 1280×800", 1280, 800, 2f, false), Preset("Desktop 1440×900", 1440, 900, 1f, false), Preset("Full HD 1920×1080", 1920, 1080, 1f, false))
    var isOn = false
        private set
    var w = 390; var h = 844; private set
    private var dpr = 3f
    private var mobileUa = true
    private var rotated = false
    val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE; setPadding(dp(8), dp(4), dp(8), dp(4)) }

    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()
    val effW get() = if (rotated) h else w
    val effH get() = if (rotated) w else h

    fun restyle(k: Kit) { kit = k; if (isOn) build() }

    fun toggle() { if (isOn) off() else { isOn = true; bar.visibility = View.VISIBLE; apply(); build() } }

    fun off() {
        if (!isOn) return
        isOn = false; bar.visibility = View.GONE
        tab()?.setUserAgentOverride(null); tab()?.evaluate("window.__mdx&&__mdx.dpr(null)") {}
        changed()
    }

    private fun apply() {
        tab()?.setUserAgentOverride(if (mobileUa) MOBILE_UA else DESKTOP_UA)
        tab()?.evaluate("window.__mdx&&__mdx.dpr($dpr)") {}
        changed(); tab()?.reload()
    }

    private fun build() {
        bar.removeAllViews(); bar.setBackgroundColor(kit.surfaceCanvas)
        val presets = builtIn.map { it.name to Preset(it.name, it.w, it.h, it.dpr, it.mobile) } + ctx().devices.map { it.first to Preset(it.first, it.second, it.third, 2f, it.second < 700) }
        lateinit var menu: TextView
        menu = kit.smallButton("${effW} × ${effH} ▾") { val v = menu
            val pop = android.widget.PopupMenu(context, v)
            presets.forEachIndexed { i, p -> pop.menu.add(0, i, i, p.first) }
            pop.menu.add(0, 99, 99, "Custom…")
            pop.setOnMenuItemClickListener { mi -> if (mi.itemId == 99) custom() else presets[mi.itemId].second.let { p -> w = p.w; h = p.h; dpr = p.dpr; mobileUa = p.mobile; rotated = false; apply(); build() }; true }
            pop.show()
        }
        bar.addView(menu); bar.addView(View(context), LinearLayout.LayoutParams(dp(6), 1))
        bar.addView(kit.smallButton("⟳ Rotate") { rotated = !rotated; changed(); build() }); bar.addView(View(context), LinearLayout.LayoutParams(dp(6), 1))
        lateinit var dprBtn: TextView
        dprBtn = kit.smallButton("DPR ${if (dpr == dpr.toInt().toFloat()) dpr.toInt().toString() else dpr.toString()}×") { val v = dprBtn
            val pop = android.widget.PopupMenu(context, v); listOf(1f, 1.5f, 2f, 2.6f, 3f).forEach { pop.menu.add(it.toString() + "×") }
            pop.setOnMenuItemClickListener { mi -> dpr = mi.title.toString().removeSuffix("×").toFloat(); tab()?.evaluate("window.__mdx&&__mdx.dpr($dpr)") {}; build(); true }; pop.show()
        }
        bar.addView(dprBtn); bar.addView(View(context), LinearLayout.LayoutParams(dp(6), 1))
        bar.addView(kit.smallButton(if (mobileUa) "UA: Mobile ▾" else "UA: Desktop ▾") { mobileUa = !mobileUa; apply(); build() })
        bar.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        bar.addView(kit.text("fit to screen", 11.5f, kit.mute)); bar.addView(View(context), LinearLayout.LayoutParams(dp(10), 1))
        bar.addView(kit.smallButton("✕ Close") { off() })
    }

    private fun custom() {
        val (wf, wi) = kit.field("Width (CSS px)", effW.toString(), "390"); val (hf, hi) = kit.field("Height (CSS px)", effH.toString(), "844")
        kit.sheet("Custom size", LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(wf); addView(hf) }, "Apply") {
            val nw = wi.text.toString().toIntOrNull(); val nh = hi.text.toString().toIntOrNull()
            if (nw == null || nh == null || nw !in 200..4000 || nh !in 200..4000) false else { w = nw; h = nh; rotated = false; mobileUa = nw < 700; changed(); build(); true }
        }.show()
    }

    companion object {
        const val MOBILE_UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"
        const val DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
    }
}
